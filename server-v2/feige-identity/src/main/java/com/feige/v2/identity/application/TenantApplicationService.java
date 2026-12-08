package com.feige.v2.identity.application;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.Credential;
import com.feige.v2.identity.domain.DeviceSession;
import com.feige.v2.identity.domain.DomainGuard;
import com.feige.v2.identity.domain.HighRiskAction;
import com.feige.v2.identity.domain.IssuedTokens;
import com.feige.v2.identity.domain.MembershipStatus;
import com.feige.v2.identity.domain.School;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.identity.domain.AuthorizedViewScope;
import com.feige.v2.identity.port.AccountRepository;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.identity.port.CredentialRepository;
import com.feige.v2.identity.port.DeviceSessionRepository;
import com.feige.v2.identity.port.SchoolRepository;
import com.feige.v2.identity.port.TenantMembershipRepository;
import com.feige.v2.identity.port.TokenVerifier;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 租户上下文组装：V2 里唯一能产出 {@link ActiveTenant} 的地方。
 *
 * <p>核心不变量（每一条都有对应用例把住）：
 * <ul>
 *   <li>安全租户只能来自服务端签发的 access 令牌声明；请求体里的 {@code schoolId} 不参与判定；</li>
 *   <li>角色取当前关系表的事实而非令牌 claim，权限降级即时生效；</li>
 *   <li>跨校读取必须落在显式 {@link AuthorizedViewScope} 内，平台管理员使用哨兵 {@link ActiveTenant#PLATFORM_SCOPE}；</li>
 *   <li>切校必须先有 {@link TenantMembership} 授权，否则 {@code TENANT_SWITCH_NOT_ALLOWED}；
 *       切入时递增 {@code tenantVersion}，该学校更早签发的令牌随之失效。</li>
 * </ul>
 */
public class TenantApplicationService {

    private final TokenVerifier tokenVerifier;
    private final AccountRepository accounts;
    private final CredentialRepository credentials;
    private final DeviceSessionRepository sessions;
    private final TenantMembershipRepository memberships;
    private final SchoolRepository schools;
    private final AuditTrailPort audit;
    private final AdminMfaService adminMfa;
    private final SessionTokenIssuer tokenIssuer;
    private final DomainEventFactory ids;
    private final TimeProvider time;

    public TenantApplicationService(TokenVerifier tokenVerifier,
                                    AccountRepository accounts,
                                    CredentialRepository credentials,
                                    DeviceSessionRepository sessions,
                                    TenantMembershipRepository memberships,
                                    SchoolRepository schools,
                                    AuditTrailPort audit,
                                    AdminMfaService adminMfa,
                                    SessionTokenIssuer tokenIssuer,
                                    DomainEventFactory ids,
                                    TimeProvider time) {
        this.tokenVerifier = Objects.requireNonNull(tokenVerifier, "tokenVerifier");
        this.accounts = Objects.requireNonNull(accounts, "accounts");
        this.credentials = Objects.requireNonNull(credentials, "credentials");
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.memberships = Objects.requireNonNull(memberships, "memberships");
        this.schools = Objects.requireNonNull(schools, "schools");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.adminMfa = Objects.requireNonNull(adminMfa, "adminMfa");
        this.tokenIssuer = Objects.requireNonNull(tokenIssuer, "tokenIssuer");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.time = Objects.requireNonNull(time, "time");
    }

    /**
     * 由 access 令牌组装安全租户。
     *
     * @param accessTokenValue 不含 "Bearer " 前缀的令牌；空值表示缺少上下文
     */
    public AuthenticatedRequest authenticate(String accessTokenValue) {
        Instant now = time.now();
        if (accessTokenValue == null || accessTokenValue.isBlank()) {
            throw ErrorCode.TENANT_CONTEXT_MISSING.of("请求未携带服务端签发的访问令牌");
        }
        TokenClaims claims = tokenVerifier.verify(accessTokenValue)
                .orElseThrow(() -> ErrorCode.AUTH_TOKEN_REVOKED.of("访问令牌无法验签，请按未登录处理"));
        if (claims.expiredAt(now)) {
            throw ErrorCode.AUTH_TOKEN_EXPIRED.of("访问令牌已过期，请刷新或重新登录");
        }
        if (tokenVerifier.isRevoked(claims.tokenId(), now)) {
            throw ErrorCode.AUTH_TOKEN_REVOKED.of("访问令牌已被撤销（登出或封禁）");
        }
        Account account = accounts.findById(claims.accountId())
                .orElseThrow(() -> ErrorCode.AUTH_TOKEN_REVOKED.of("令牌指向的账号已不存在"));
        account.requireActive();
        Credential credential = credentials.findByAccountId(account.accountId())
                .orElseThrow(() -> ErrorCode.AUTH_TOKEN_REVOKED.of("账号缺少登录凭据"));
        if (!credential.passwordVersionMatches(claims.passwordVersion())) {
            // 密码已旋转：旧令牌必须失效，且不依赖撤销清单是否及时同步。
            throw ErrorCode.AUTH_TOKEN_REVOKED.of("凭据版本已变更，请重新登录");
        }
        DeviceSession session = sessions.findBySessionId(claims.sessionId())
                .orElseThrow(() -> ErrorCode.AUTH_TOKEN_REVOKED.of("设备会话已不存在"));
        if (!session.belongsTo(account.accountId()) || !session.isActive(now)) {
            throw ErrorCode.AUTH_TOKEN_REVOKED.of("设备会话已撤销或已过期");
        }
        // 同校多角色（uk_membership 含 role）时按 MembershipSelection 的确定性次序取生效关系，
        // 与登录解析 home 租户、refresh 轮换同一套规则——各选各的会让 token claim 对不上行。
        // 两个错误分支各自保留既有语义：完全无关系=令牌已失效（AUTH_TOKEN_REVOKED），
        // 关系还在但已停用=明确告知"已停用"（TENANT_SWITCH_NOT_ALLOWED），供客户端区分处置。
        List<TenantMembership> candidates =
                memberships.findAllByAccountAndTenant(account.accountId(), claims.tenantId());
        TenantMembership membership = MembershipSelection.select(candidates)
                .orElseThrow(() -> candidates.isEmpty()
                        ? ErrorCode.AUTH_TOKEN_REVOKED.of("令牌指向的学校关系已不存在")
                        : ErrorCode.TENANT_SWITCH_NOT_ALLOWED.of("账号与学校 " + claims.tenantId() + " 的关系已停用"));
        if (!membership.versionMatches(claims.tenantVersion())) {
            throw ErrorCode.AUTH_TOKEN_REVOKED.of("租户版本已变更，请在该学校重新登录");
        }
        School school = requireSchool(claims.tenantId());
        ActiveTenant tenant = assemble(account, membership, memberships.listByAccount(account.accountId()),
                school.schoolId());
        return new AuthenticatedRequest(tenant, claims);
    }

    /** 游客态租户：只有学校事实可以给匿名读者，永远不带 viewScope 与角色。 */
    public ActiveTenant anonymousVisitor(long tenantId) {
        School school = requireSchool(tenantId);
        return new ActiveTenant(null, school.schoolId(), null, ActorRole.ANONYMOUS, 0L, Set.of());
    }

    /** 无在线会话的延迟命令只代表当前仍有该校成员关系的原作者。 */
    public ActiveTenant currentMemberForWrite(PublicId accountId, long schoolId) {
        var account = accounts.findById(accountId)
                .orElseThrow(() -> ErrorCode.ACCOUNT_DISABLED.of("作者账号已不可用"));
        account.requireActive();
        requireSchool(schoolId).requireAcceptsWrites();
        var membership = MembershipSelection.select(memberships.findAllByAccountAndTenant(accountId, schoolId))
                .orElseThrow(() -> ErrorCode.TENANT_SWITCH_NOT_ALLOWED.of("作者在本校的成员关系已停用"));
        return new ActiveTenant(accountId, schoolId, account.tenantId(), membership.role(),
                membership.tenantVersion(), Set.of());
    }

    public ActiveTenant requireAdmin(ActiveTenant actor) {
        if (!actor.isAdmin()) {
            throw ErrorCode.ACCESS_DENIED.of("该操作仅管理员可用");
        }
        return actor;
    }

    /**
     * 跨校读取的唯一入口：请求 DTO 里的学校必须逐个落在显式授权范围内。
     *
     * @return 解析后的学校集合（含当前安全租户）
     */
    public Set<Long> requireViewScope(ActiveTenant actor, RequestContext ctx, CrossSchoolQuery query) {
        Set<Long> resolved = AuthorizedViewScope.fromActiveTenant(actor).resolve(query.schoolIds());
        audit.allow(actor, "tenant.viewScope", "cross_school_query", idList(resolved),
                query.purpose(), time.now(), ctx.traceId());
        return resolved;
    }

    /** 写路径护栏：目标记录必须属于当前安全租户。 */
    public void requireSameTenant(ActiveTenant actor, long targetTenantId) {
        actor.requireSameTenant(targetTenantId);
    }

    public TenantSwitchResult switchTenant(AuthenticatedRequest request, RequestContext ctx,
                                           SwitchTenantCommand cmd) {
        Objects.requireNonNull(request, "request");
        Instant now = time.now();
        ActiveTenant current = request.tenant();
        TokenClaims claims = request.claims();
        DomainGuard.requireState(cmd.targetSchoolId() > 0, ErrorCode.VALIDATION_FAILED, "目标学校 ID");
        if (cmd.targetSchoolId() == current.tenantId()) {
            throw ErrorCode.CONFLICT.of("已在目标学校 " + cmd.targetSchoolId() + " 内");
        }
        Account account = accounts.findById(current.actorId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("账号不存在"));
        Credential credential = credentials.findByAccountId(account.accountId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("账号缺少登录凭据"));
        // 校区绑定策略（V69）：LOCKED 的学校禁止非管理角色切出——一个学校的学生不应来回看别的学校。
        // 管理角色（校级及以上）不受限：运营本身必须能跨校工作。拒绝先落 DENIED 审计。
        School homeSchool = requireSchool(current.tenantId());
        if (homeSchool.memberSwitchLocked() && !current.isAdmin()) {
            audit.deny(current, "tenant.switch", "school", String.valueOf(cmd.targetSchoolId()),
                    "学校已锁定会员切校（member_switch_policy=LOCKED）", now, ctx.traceId());
            throw ErrorCode.TENANT_SWITCH_NOT_ALLOWED.of(
                    "已绑定 " + homeSchool.name() + "，校区绑定后不可切换；如有疑问请联系学校管理员");
        }
        // 切入哪条关系必须与 authenticate/refresh 的选择规则一致，否则切入后令牌 claim
        // 的 tenantVersion 对不上另一条关系行，下一次校验即被误判为"版本已变更"。
        TenantMembership target = MembershipSelection.select(
                memberships.findAllByAccountAndTenant(account.accountId(), cmd.targetSchoolId())).orElse(null);
        if (target == null || !target.canSwitchInto()) {
            // 拒绝而不是忽略：切校是显式动作，静默落到别的学校会让客户端以为看到了目标学校的数据。
            audit.deny(current, "tenant.switch", "school", String.valueOf(cmd.targetSchoolId()),
                    cmd.reason() == null ? "无账号-学校关系授权" : cmd.reason(), now, ctx.traceId());
            throw ErrorCode.TENANT_SWITCH_NOT_ALLOWED.of("账号未被授权切换到学校 " + cmd.targetSchoolId());
        }
        School school = requireSchool(cmd.targetSchoolId());
        if (!school.active()) {
            audit.deny(current, "tenant.switch", "school", String.valueOf(cmd.targetSchoolId()),
                    "目标学校已停用", now, ctx.traceId());
            throw ErrorCode.TENANT_DISABLED.of("学校 " + school.name() + " 已停用");
        }
        DeviceSession session = sessions.findBySessionId(claims.sessionId())
                .orElseThrow(() -> ErrorCode.AUTH_TOKEN_REVOKED.of("设备会话已不存在"));
        if (!session.belongsTo(account.accountId()) || !session.isActive(now)) {
            throw ErrorCode.AUTH_TOKEN_REVOKED.of("设备会话已撤销或已过期");
        }
        TenantMembership bumped = memberships.update(target.enteredAt(now), target.version());
        IssuedTokens tokens = tokenIssuer.rotateForTenant(session, account, credential, bumped,
                bumped.tenantVersion());
        // 旧租户令牌立刻进撤销清单：切校后仍拿着旧 access 令牌请求"当前学校"是最常见的越权读路径。
        tokenIssuer.denyAccessToken(claims.tokenId(), claims.expiresAt());
        ActiveTenant switched = assemble(account, bumped, memberships.listByAccount(account.accountId()),
                school.schoolId());
        audit.allow(switched, "tenant.switch", "school", String.valueOf(cmd.targetSchoolId()),
                cmd.reason() == null ? "用户主动切校" : cmd.reason(), now, ctx.traceId());
        return new TenantSwitchResult(switched, tokens, current.tenantId(), bumped.tenantVersion());
    }

    /**
     * 授予账号-学校关系。
     *
     * <p>校级管理员只能在本校授予 {@link ActorRole#STUDENT}；任何管理角色都必须由平台管理员签发，
     * 否则一个被拿下的校级账号就能自我提权到 MODERATOR/SCHOOL_ADMIN。
     *
     * <p><b>这三道权限门禁每一次拒绝都先落一行 DENIED 审计再抛错</b>（台账 §53）：试图提权被挡下，
     * 是审计里最需要留痕的那一类事实——只回一个 403 的话，运营在 {@code /admin/audit-logs} 里
     * 看不见"有人在试"，一次成功的尝试和一百次被挡下的尝试就完全同形。同类门禁
     * （{@link #revokeSelected} 的跨校分支、{@code IdentityApplicationService#requireManagedTarget}）
     * 本来就是这么写的，这里此前是唯一漏的那条。
     */
    public TenantMembership grantMembership(ActiveTenant actor, RequestContext ctx, GrantMembershipCommand cmd) {
        Instant now = time.now();
        requireAdmin(actor);
        adminMfa.requireSecondFactor(actor, ctx, HighRiskAction.ROLE_GRANT, cmd.otpCode());
        requireGrantAllowed(actor, ctx, cmd, now, actor.isPlatformAdmin() || cmd.schoolId() == actor.tenantId(),
                ErrorCode.TENANT_MISMATCH, "只能为当前学校授予关系");
        requireGrantAllowed(actor, ctx, cmd, now, actor.isPlatformAdmin() || cmd.role() == ActorRole.STUDENT,
                ErrorCode.ACCESS_DENIED, "校级管理员只能授予 STUDENT 角色，管理角色须由平台管理员签发");
        requireSchool(cmd.schoolId()).requireAcceptsWrites();
        requireGrantAllowed(actor, ctx, cmd, now, !cmd.role().platformWide() || actor.isPlatformAdmin(),
                ErrorCode.ACCESS_DENIED, "平台级角色只能由平台管理员签发");
        TenantMembership granted = TenantMembership.grant(ids.nextId(), cmd.accountId(), cmd.schoolId(),
                cmd.role(), actor.actorId(), now);
        TenantMembership saved = memberships.insert(granted);
        audit.allow(actor, "tenant.membership.grant", "tenant_membership", saved.membershipId().value(),
                cmd.reason() + " -> " + cmd.role(), now, ctx.traceId());
        return saved;
    }

    /**
     * 停用账号-学校关系。
     *
     * <p>撤销后该学校的 token 与 viewScope 同时失去依据（见 {@link #authenticate} 与
     * {@link TenantMembership#contributesToViewScope()}），因此不需要额外的"批量拉黑令牌"步骤：
     * 关系表就是事实源。
     */
    public TenantMembership revokeMembership(ActiveTenant actor, RequestContext ctx, RevokeMembershipCommand cmd) {
        return revokeSelected(actor, ctx, cmd.schoolId(), cmd.reason(), cmd.otpCode(),
                () -> MembershipSelection.select(
                        memberships.findAllByAccountAndTenant(cmd.accountId(), cmd.schoolId())),
                "账号 " + cmd.accountId() + " 与学校 " + cmd.schoolId() + " 无关系记录");
    }

    /**
     * 只回收<b>指定角色</b>那一条账号-学校关系（契约 {@code REVOKE_MODERATOR} 走这条）。
     *
     * <p>为什么不能拿 {@link #revokeMembership} 凑数：那条的目标是 {@code (account, school)} 里
     * "生效的那一条"，而 {@link MembershipSelection} 的确定性次序把 STUDENT 排在管理角色之前——
     * 用它做"回收版主"的结果是先把人家的<b>学生</b>关系删掉：版主身份还在，校园身份没了。
     * 那是比目标更大的破坏面，所以这里按角色精确定位，找不到那条就 404，不动别的行。
     */
    public TenantMembership revokeRole(ActiveTenant actor, RequestContext ctx, RevokeRoleCommand cmd) {
        Objects.requireNonNull(cmd.role(), "role");
        return revokeSelected(actor, ctx, cmd.schoolId(), cmd.reason(), cmd.otpCode(),
                () -> memberships.findAllByAccountAndTenant(cmd.accountId(), cmd.schoolId()).stream()
                        .filter(membership -> membership.role() == cmd.role()
                                && membership.status().grantsAccess())
                        .min(Comparator.comparing(TenantMembership::membershipId, PublicId::compare)),
                "账号 " + cmd.accountId() + " 在学校 " + cmd.schoolId() + " 没有生效中的 " + cmd.role() + " 关系");
    }

    /** 四条门禁（管理员 / MFA / 同校 / 不自剪）与落库动作只有一份，目标由 locator 决定。 */
    private TenantMembership revokeSelected(ActiveTenant actor, RequestContext ctx,
                                            long schoolId, String reason, String otpCode,
                                            Supplier<Optional<TenantMembership>> locator,
                                            String missingMessage) {
        Instant now = time.now();
        requireAdmin(actor);
        adminMfa.requireSecondFactor(actor, ctx, HighRiskAction.ROLE_GRANT, otpCode);
        if (!actor.isPlatformAdmin() && schoolId != actor.tenantId()) {
            audit.deny(actor, "tenant.membership.revoke", "school", String.valueOf(schoolId),
                    "跨校回收关系需平台管理员", now, ctx.traceId());
            throw ErrorCode.TENANT_MISMATCH.of("只能回收当前学校的账号-学校关系");
        }
        TenantMembership target = locator.get().orElseThrow(
                () -> ErrorCode.RESOURCE_NOT_FOUND.of(missingMessage));
        if (target.accountId().equals(actor.actorId()) && !actor.isPlatformAdmin()) {
            audit.deny(actor, "tenant.membership.revoke", "tenant_membership", target.membershipId().value(),
                    "回收自己的关系需平台管理员确认（目标角色 " + target.role() + "）", now, ctx.traceId());
            throw ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of("回收自己的关系需平台管理员确认");
        }
        TenantMembership revoked = memberships.update(
                target.changeStatus(MembershipStatus.REVOKED, actor.actorId(), reason, now), target.version());
        audit.allow(actor, "tenant.membership.revoke", "tenant_membership", revoked.membershipId().value(),
                reason + " -> " + revoked.role(), now, ctx.traceId());
        return revoked;
    }

    /**
     * 授予关系的一道权限门禁：放行就什么也不做，挡下就<b>先落一行 DENIED 审计</b>再抛契约码。
     * 审计理由与信封理由取同一句 {@code why}，两边不会各说各话。
     */
    private void requireGrantAllowed(ActiveTenant actor, RequestContext ctx, GrantMembershipCommand cmd,
                                     Instant now, boolean allowed, ErrorCode code, String why) {
        if (allowed) {
            return;
        }
        audit.deny(actor, "tenant.membership.grant", "account", cmd.accountId().value(),
                why + "（目标角色 " + cmd.role() + " @ 学校 " + cmd.schoolId() + "）", now, ctx.traceId());
        throw code.of(why);
    }

    private School requireSchool(long schoolId) {
        return schools.findBySchoolId(schoolId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("学校 " + schoolId + " 不存在"));
    }

    private ActiveTenant assemble(Account account, TenantMembership effective, List<TenantMembership> all,
                                  long tenantId) {
        Set<Long> viewScope = new LinkedHashSet<>();
        for (TenantMembership membership : all) {
            if (membership.platformWide()) {
                viewScope.add(ActiveTenant.PLATFORM_SCOPE);
            } else if (membership.contributesToViewScope()) {
                viewScope.add(membership.schoolId());
            }
        }
        return new ActiveTenant(account.accountId(), tenantId, account.tenantId(), effective.role(),
                effective.tenantVersion(), viewScope);
    }

    private static String idList(Set<Long> ids) {
        return ids.stream().map(String::valueOf).sorted().reduce((a, b) -> a + ',' + b).orElse("");
    }

    /** 令牌声明与组装出的安全租户成对返回：web 只允许把 {@code tenant} 往下传。 */
    public record AuthenticatedRequest(ActiveTenant tenant, TokenClaims claims) {

        public AuthenticatedRequest {
            Objects.requireNonNull(tenant, "tenant");
            Objects.requireNonNull(claims, "claims");
        }

        public RequestContext toContext(String traceId) {
            return RequestContext.authenticated(traceId, claims.tokenId(), claims.sessionId(), claims.expiresAt());
        }
    }

    public record SwitchTenantCommand(long targetSchoolId, String reason) {
    }

    public record GrantMembershipCommand(PublicId accountId,
                                        long schoolId,
                                        ActorRole role,
                                        String reason,
                                        String otpCode) {

        public GrantMembershipCommand {
            Objects.requireNonNull(accountId, "accountId");
            Objects.requireNonNull(role, "role");
            DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, "授权原因");
        }
    }

    /** 按角色回收关系：目标由 (accountId, schoolId, role) 定位，避免把内部行 ID 当对外标识。 */
    public record RevokeRoleCommand(PublicId accountId,
                                    long schoolId,
                                    ActorRole role,
                                    String reason,
                                    String otpCode) {

        public RevokeRoleCommand {
            Objects.requireNonNull(accountId, "accountId");
            Objects.requireNonNull(role, "role");
            DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, "回收原因");
        }
    }

    /** 回收关系：目标由 (accountId, schoolId) 定位，避免把内部行 ID 当对外标识。 */
    public record RevokeMembershipCommand(PublicId accountId,
                                          long schoolId,
                                          String reason,
                                          String otpCode) {

        public RevokeMembershipCommand {
            Objects.requireNonNull(accountId, "accountId");
            DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, "回收原因");
        }
    }

    /**
     * @param previousTenantId 切换前的安全租户，仅用于审计与客户端提示，不得用于后续判定
     */
    public record TenantSwitchResult(ActiveTenant tenant,
                                     IssuedTokens tokens,
                                     long previousTenantId,
                                     long tenantVersion) {

        public TenantSwitchResult {
            Objects.requireNonNull(tenant, "tenant");
            Objects.requireNonNull(tokens, "tokens");
        }
    }
}
