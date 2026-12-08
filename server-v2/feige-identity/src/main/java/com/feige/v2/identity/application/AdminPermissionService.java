package com.feige.v2.identity.application;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.AdminRole;
import com.feige.v2.identity.port.AccountRepository;
import com.feige.v2.identity.port.AdminRoleRepository;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 细粒度 RBAC 应用服务（V72）：有效权限解析、自定义角色 CRUD、账号指派。
 *
 * <p>解析规则（管理端拦截器与 {@code GET /auth/permissions} 共用这一条路径）：
 * <ol>
 *   <li>账号在本租户有 ACTIVE 自定义角色指派 → 有效权限 = 该角色的键集（<b>覆盖</b>内置集，
 *       不是并集——"给了自定义角色"语义上就是"按这张工单上岗"）；</li>
 *   <li>否则 → 内置角色固定权限集（{@link AdminPermissionCatalog#builtInKeys}）；</li>
 *   <li>停用角色虽然保留指派行，解析时视同无指派（回退内置），不产生"半失效"状态。</li>
 * </ol>
 *
 * <p>防提权不变量：创建/修改角色的权限集、把角色指派给账号，都要求
 * <b>操作者本人有效权限 ⊇ 目标权限集</b>——持有 {@code roles.manage}/{@code roles.assign}
 * 的受限角色只能在自己权限范围内分发权限。越界 403 并点名键。
 *
 * <p>缓存：解析按请求走库太重（管理端每个请求都要过闸），本服务对"指派→键集"做
 * 30s 本机缓存；任何写路径（角色改/删、指派/解除）主动失效。多实例部署下最迟 30s 收敛，
 * 这是有意的：权限变更的传播延迟上限是可解释的，而每个请求两次 join 不可接受。
 */
public class AdminPermissionService {

    /** 内置角色在角色列表里的稳定展示 ID：不入库、不可改删（PUT/DELETE 打到这些 ID 一律 409）。 */
    public static final Map<ActorRole, PublicId> BUILT_IN_ROLE_IDS = Map.of(
            ActorRole.PLATFORM_ADMIN, PublicId.parse("01970000-0000-7000-8000-00000000b001"),
            ActorRole.SCHOOL_ADMIN, PublicId.parse("01970000-0000-7000-8000-00000000b002"),
            ActorRole.MODERATOR, PublicId.parse("01970000-0000-7000-8000-00000000b003"),
            ActorRole.FINANCE_OPERATOR, PublicId.parse("01970000-0000-7000-8000-00000000b004"));

    private static final Duration CACHE_TTL = Duration.ofSeconds(30);

    private final AdminRoleRepository roles;
    private final AccountRepository accounts;
    private final AuditTrailPort audit;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;

    private final Map<CacheKey, Cached> cache = new ConcurrentHashMap<>();

    private record CacheKey(long tenantId, PublicId accountId) {
    }

    private record Cached(Set<String> keys, String source, PublicId roleId, String roleName, Instant cachedAt) {
    }

    /** 有效权限解析结果：交付层拼契约响应，拦截器只取 keys。 */
    public record EffectivePermissions(Set<String> keys, String source, PublicId roleId, String roleName) {

        /** 防御性拷贝：缓存/解析结果不是调用方可变 Set 的视图（SpotBugs EI_EXPOSE_REP2）。 */
        public EffectivePermissions {
            keys = Set.copyOf(keys);
        }

        /** 返回不可变副本，调用方无法篡改权限集合（SpotBugs EI_EXPOSE_REP）。 */
        @Override
        public Set<String> keys() {
            return Set.copyOf(keys);
        }

        public static EffectivePermissions builtIn(Set<String> keys) {
            return new EffectivePermissions(Set.copyOf(keys), "BUILTIN", null, null);
        }
    }

    /** 角色列表行：内置行只读；custom 行带成员数与状态（停用角色的指派保留但解析回退内置）。 */
    public record RoleView(PublicId roleId, long tenantId, String name, String description,
                           List<String> permissionKeys, boolean builtIn, long memberCount,
                           String status, Instant createdAt) {

        /** 防御性拷贝：角色行是读模型快照，不与调用方共享可变列表（SpotBugs EI_EXPOSE_REP2）。 */
        public RoleView {
            permissionKeys = List.copyOf(permissionKeys);
        }

        /** 返回不可变副本（SpotBugs EI_EXPOSE_REP）。 */
        @Override
        public List<String> permissionKeys() {
            return List.copyOf(permissionKeys);
        }
    }

    /** 创建/修改命令；status=null 表示保持现状态（create 时默认 ACTIVE）。 */
    public record UpsertCommand(String name, String description, String status, List<String> permissionKeys) {

        public UpsertCommand {
            Objects.requireNonNull(permissionKeys, "permissionKeys");
            permissionKeys = List.copyOf(permissionKeys);
        }

        /** 兼容入口：不带状态的调用方（测试/内部装配）默认 ACTIVE。 */
        public static UpsertCommand of(String name, String description, List<String> permissionKeys) {
            return new UpsertCommand(name, description, null, permissionKeys);
        }
    }

    public AdminPermissionService(AdminRoleRepository roles,
                                  AccountRepository accounts,
                                  AuditTrailPort audit,
                                  TimeProvider time,
                                  UnitOfWork unitOfWork) {
        this.roles = Objects.requireNonNull(roles, "roles");
        this.accounts = Objects.requireNonNull(accounts, "accounts");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    // ------------------------------------------------------------------ 解析（拦截器 + my-permissions）

    public EffectivePermissions effectivePermissions(ActiveTenant actor) {
        Instant now = time.now();
        CacheKey key = new CacheKey(actor.tenantId(), actor.actorId());
        Cached cached = cache.get(key);
        if (cached != null && now.isBefore(cached.cachedAt().plus(CACHE_TTL))) {
            return new EffectivePermissions(cached.keys(), cached.source(), cached.roleId(), cached.roleName());
        }
        // 过期条目顺手摘除（读路径自愈）：否则 map 只增不减，随历史活跃账号数无界增长。
        // 并发下另一线程可能刚好 put 了新值——remove 返回 false 就用它的，别覆盖。
        if (cached != null && !cache.remove(key, cached)) {
            cached = cache.get(key);
            if (cached != null && now.isBefore(cached.cachedAt().plus(CACHE_TTL))) {
                return new EffectivePermissions(cached.keys(), cached.source(), cached.roleId(), cached.roleName());
            }
        }
        EffectivePermissions resolved = resolve(actor);
        cache.put(key, new Cached(resolved.keys(), resolved.source(), resolved.roleId(), resolved.roleName(), now));
        return resolved;
    }

    /** 便捷闸：调用方是否持有全部所需键（拦截器按注册表逐请求调用）。 */
    public List<AdminRoleRepository.Candidate> eligibleDispatchers(long school, String query, PublicId after,
            PublicId exact, int limit) {
        return eligibleMembers(school, "errand.orders", query, after, exact, limit);
    }

    public List<AdminRoleRepository.Candidate> eligibleMembers(long school, String key, String query,
            PublicId after, PublicId exact, int limit) {
        var defaults = java.util.Arrays.stream(com.feige.v2.contracts.tenant.ActorRole.values())
                .filter(role -> AdminPermissionCatalog.builtInKeys(role).contains(key)).map(Enum::name).toList();
        return roles.eligibleMembers(school, key, defaults, query, after, exact, limit);
    }

    public boolean hasAll(ActiveTenant actor, Set<String> requiredKeys) {
        return effectivePermissions(actor).keys().containsAll(requiredKeys);
    }

    private EffectivePermissions resolve(ActiveTenant actor) {
        Optional<PublicId> assigned = roles.assignedRoleId(actor.tenantId(), actor.actorId());
        if (assigned.isPresent()) {
            Optional<AdminRole> role = roles.findById(assigned.get());
            if (role.isPresent() && role.get().active()) {
                AdminRole active = role.get();
                return new EffectivePermissions(Set.copyOf(roles.permissionKeysOf(active.roleId())),
                        "CUSTOM", active.roleId(), active.name());
            }
            // 指派指向的角色被删/停用：回退内置，不留空权限的"隐形人"。
        }
        return EffectivePermissions.builtIn(AdminPermissionCatalog.builtInKeys(actor.role()));
    }

    private void invalidate(PublicId... accountIds) {
        cache.keySet().removeIf(key -> {
            for (PublicId accountId : accountIds) {
                if (key.accountId().equals(accountId)) {
                    return true;
                }
            }
            return false;
        });
    }

    // ------------------------------------------------------------------ 目录与角色列表

    public List<AdminPermissionCatalog.Group> catalog() {
        return AdminPermissionCatalog.catalog();
    }

    public List<RoleView> listRoles(ActiveTenant actor) {
        List<RoleView> views = new ArrayList<>();
        for (Map.Entry<ActorRole, PublicId> entry : BUILT_IN_ROLE_IDS.entrySet()) {
            ActorRole role = entry.getKey();
            Set<String> keys = AdminPermissionCatalog.builtInKeys(role);
            if (keys.isEmpty()) {
                continue;
            }
            views.add(new RoleView(entry.getValue(), actor.tenantId(), builtInName(role), null,
                    keys.stream().sorted().toList(), true, 0, AdminRole.STATUS_ACTIVE, null));
        }
        for (AdminRole role : roles.findByTenant(actor.tenantId())) {
            views.add(new RoleView(role.roleId(), role.tenantId(), role.name(), role.description(),
                    roles.permissionKeysOf(role.roleId()), false, roles.countMembers(role.roleId()),
                    role.status(), role.createdAt()));
        }
        return List.copyOf(views);
    }

    private static String builtInName(ActorRole role) {
        return switch (role) {
            case PLATFORM_ADMIN -> "平台管理员（内置）";
            case SCHOOL_ADMIN -> "校级管理员（内置）";
            case MODERATOR -> "内容版主（内置）";
            case FINANCE_OPERATOR -> "财务运营（内置）";
            default -> role.name();
        };
    }

    // ------------------------------------------------------------------ 角色 CRUD（防提权）

    public RoleView createRole(ActiveTenant actor, RequestContext ctx, UpsertCommand cmd) {
        Instant now = time.now();
        List<String> keys = validatedKeys(cmd.permissionKeys());
        requireNoEscalation(actor, keys, "创建角色");
        String status = cmd.status() == null ? AdminRole.STATUS_ACTIVE
                : requireKnownStatus(cmd.status());
        AdminRole created = new AdminRole(PublicId.random(), actor.tenantId(), cmd.name(),
                cmd.description(), status, actor.actorId(), now, now, 1L);
        requireUniqueName(actor.tenantId(), created.name(), null);
        PublicId roleId = created.roleId();
        unitOfWork.inTransaction(() -> {
            roles.insert(created);
            roles.replacePermissions(roleId, keys);
            return null;
        });
        invalidate(actor.actorId());
        audit.allow(actor, "identity.role.create", "admin_role", roleId.value(),
                "创建自定义角色 " + created.name() + "（权限 " + keys.size() + " 项，状态 " + status + "）",
                now, ctx.traceId());
        return new RoleView(roleId, created.tenantId(), created.name(), created.description(),
                keys, false, 0, created.status(), created.createdAt());
    }

    public RoleView updateRole(ActiveTenant actor, RequestContext ctx, PublicId roleId, UpsertCommand cmd) {
        if (BUILT_IN_ROLE_IDS.containsValue(roleId)) {
            throw ErrorCode.CONFLICT.of("内置角色不可修改");
        }
        Instant now = time.now();
        AdminRole existing = requireTenantRole(actor, roleId);
        List<String> keys = validatedKeys(cmd.permissionKeys());
        requireNoEscalation(actor, keys, "修改角色");
        requireUniqueName(actor.tenantId(), cmd.name(), roleId);
        AdminRole renamed = existing.rename(cmd.name(), cmd.description(), now);
        // 停用/恢复与改名同一次 CAS：并发改名的输家整体重试，不出现"名字新了状态还是旧的"。
        AdminRole next = renamed;
        if (cmd.status() != null && !cmd.status().equals(existing.status())) {
            next = renamed.changeStatus(requireKnownStatus(cmd.status()), now);
        }
        // CAS 更新与权限集替换必须同事务：只改名字成功但权限替换失败会留下"名字是新的、权限还是旧的"的
        // 半提交态——事务保证两者要么全成、要么全回滚。
        final AdminRole finalNext = next;
        final long expectedVersion = existing.version();
        unitOfWork.inTransaction(() -> {
            AdminRole saved = roles.update(finalNext, expectedVersion);
            roles.replacePermissions(roleId, keys);
            return saved;
        });
        // `saved` 在事务内已被 CAS 写入并返回；后续读直接用 `next` 的字段（CAS 成功后行数据与 `next` 一致）。
        invalidateAll();
        audit.allow(actor, "identity.role.update", "admin_role", roleId.value(),
                "修改角色 " + next.name() + "（权限 " + keys.size() + " 项，状态 " + next.status() + "）",
                now, ctx.traceId());
        return new RoleView(next.roleId(), next.tenantId(), next.name(), next.description(),
                keys, false, roles.countMembers(roleId), next.status(), next.createdAt());
    }

    public void deleteRole(ActiveTenant actor, RequestContext ctx, PublicId roleId) {
        if (BUILT_IN_ROLE_IDS.containsValue(roleId)) {
            throw ErrorCode.CONFLICT.of("内置角色不可删除");
        }
        Instant now = time.now();
        AdminRole existing = requireTenantRole(actor, roleId);
        long members = roles.countMembers(roleId);
        if (members > 0) {
            throw ErrorCode.CONFLICT.of("仍有 " + members + " 个账号指派该角色，请先在用户管理解除指派");
        }
        unitOfWork.inTransaction(() -> {
            roles.delete(existing.roleId());
            return null;
        });
        invalidateAll();
        audit.allow(actor, "identity.role.delete", "admin_role", roleId.value(),
                "删除角色 " + existing.name(), now, ctx.traceId());
    }

    // ------------------------------------------------------------------ 指派

    /** 指派结果：roleId=null 表示已解除（回退内置权限集）。 */
    public record AssignResult(PublicId accountId, PublicId roleId) {
    }

    /** 指派回显：roleId/roleName 省略 = 未指派（当前生效内置权限集）。 */
    public record AssignmentView(PublicId accountId, PublicId roleId, String roleName) {
    }

    /** 成员行视图（交付面做昵称脱敏）。 */
    public record MemberView(PublicId accountId, String nickname, long tenantId, Instant assignedAt) {
    }

    /** 指派回显查询：目标账号租户可见性与 {@link #assignRole} 同一条闸。 */
    public AssignmentView assignmentOf(ActiveTenant actor, PublicId accountId) {
        var target = accounts.findById(accountId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("目标账号不存在"));
        if (!actor.isPlatformAdmin() && target.tenantId() != actor.tenantId()) {
            throw ErrorCode.TENANT_MISMATCH.of("校级管理员只能查看本校账号");
        }
        return roles.findAssignment(target.tenantId(), accountId)
                .map(assignment -> new AssignmentView(accountId, assignment.roleId(), assignment.roleName()))
                .orElse(new AssignmentView(accountId, null, null));
    }

    /** 角色在册成员分页：角色必须属于操作者本校（内置角色没有指派行，自然空页）。 */
    public com.feige.v2.kernel.pagination.CursorPage<MemberView> membersOf(ActiveTenant actor, PublicId roleId,
                                                                          PublicId afterAccountId, int limit) {
        requireTenantRole(actor, roleId);
        var page = roles.findMembers(roleId, afterAccountId, limit);
        List<MemberView> views = page.items().stream()
                .map(member -> new MemberView(member.accountId(), member.nickname(), member.tenantId(),
                        member.assignedAt()))
                .toList();
        return new com.feige.v2.kernel.pagination.CursorPage<>(views, page.nextCursor(), page.hasMore());
    }

    public AssignResult assignRole(ActiveTenant actor, RequestContext ctx, PublicId accountId, PublicId roleId) {
        Instant now = time.now();
        var target = accounts.findById(accountId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("目标账号不存在"));
        if (!actor.isPlatformAdmin() && target.tenantId() != actor.tenantId()) {
            audit.deny(actor, "identity.role.assign", "account", accountId.value(),
                    "跨校指派需平台管理员", now, ctx.traceId());
            throw ErrorCode.TENANT_MISMATCH.of("校级管理员只能处置本校账号");
        }
        if (roleId == null) {
            roles.clearAssignment(target.tenantId(), accountId);
            invalidate(accountId);
            audit.allow(actor, "identity.role.assign", "account", accountId.value(),
                    "解除自定义角色指派，回退内置权限集", now, ctx.traceId());
            return new AssignResult(accountId, null);
        }
        AdminRole role = roles.findById(roleId)
                .filter(candidate -> candidate.tenantId() == target.tenantId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("角色不存在或不属于目标账号所在学校"));
        if (!role.active()) {
            throw ErrorCode.CONFLICT.of("角色已停用，不能指派");
        }
        // 防提权：指派即授予，角色键集必须不超出操作者本人有效权限。
        requireNoEscalation(actor, roles.permissionKeysOf(roleId), "指派角色");
        // 实现的 assign 是"删旧行 + 插新行"两条语句，端口注释要求调用方同界：不包边界则两条语句
        // 各自 autocommit，插新行撞唯一键/外键时旧指派已消失——账号静默回退内置权限集而对外只有错误。
        unitOfWork.inTransaction(() -> {
            roles.assign(target.tenantId(), accountId, roleId, actor.actorId(), now);
            return null;
        });
        invalidate(accountId);
        audit.allow(actor, "identity.role.assign", "account", accountId.value(),
                "指派自定义角色 " + role.name(), now, ctx.traceId());
        return new AssignResult(accountId, roleId);
    }

    // ------------------------------------------------------------------ 私有

    private List<String> validatedKeys(List<String> rawKeys) {
        List<String> keys = AdminPermissionCatalog.normalizeKeys(rawKeys);
        if (keys.isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("权限集不能为空");
        }
        for (String key : keys) {
            if (!AdminPermissionCatalog.isKnownKey(key)) {
                throw ErrorCode.VALIDATION_FAILED.of("权限键不在目录内: " + key);
            }
        }
        return keys;
    }

    /** 防提权：目标键集必须落在操作者本人有效权限内；越界 403 并点名。 */
    private void requireNoEscalation(ActiveTenant actor, List<String> keys, String verb) {
        Set<String> mine = effectivePermissions(actor).keys();
        List<String> beyond = keys.stream().filter(key -> !mine.contains(key)).toList();
        if (!beyond.isEmpty()) {
            throw ErrorCode.ACCESS_DENIED.of("不能" + verb + "：权限超出本人有效权限（" + String.join(", ", beyond) + "）");
        }
    }

    private AdminRole requireTenantRole(ActiveTenant actor, PublicId roleId) {
        AdminRole role = roles.findById(roleId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("角色不存在"));
        if (role.tenantId() != actor.tenantId()) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("角色不存在");
        }
        return role;
    }

    /** 状态取值域校验：非法值 400 而不是静默落库一个没人认识的字符串。 */
    private static String requireKnownStatus(String status) {
        if (AdminRole.STATUS_ACTIVE.equals(status) || AdminRole.STATUS_DISABLED.equals(status)) {
            return status;
        }
        throw ErrorCode.VALIDATION_FAILED.of("角色状态非法: " + status);
    }

    private void requireUniqueName(long tenantId, String name, PublicId excludingRoleId) {
        boolean taken = roles.findByTenant(tenantId).stream()
                .anyMatch(candidate -> candidate.name().equalsIgnoreCase(name)
                        && !candidate.roleId().equals(excludingRoleId));
        if (taken) {
            throw ErrorCode.CONFLICT.of("角色名已存在: " + name);
        }
    }

    private void invalidateAll() {
        cache.clear();
    }
}
