package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.feige.v2.infrastructure.db.UuidBytes;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 管理端**账号动作**的竖切片：{@code POST /api/v2/admin/users} 的动作族
 * （撤销全部会话 / 授予版主 / 撤销版主）第一次跑成真进程证据。
 *
 * <p>为什么必须有这一类（台账 §41.7 把它列成"登记未做"的最要紧一条）：这三条路径的每一层都躲过了
 * 已有的判据——MockMvc 用例跑的是 standalone 上下文（Security 过滤链、jOOQ 真 SQL、Redis 装配都不在），
 * 单元测试跑的是内存替身。而这条路上恰好有三处"只有真装配才暴露"的写法：
 * <ol>
 *   <li>二次因子门禁 {@code AdminMfaService#requireSecondFactor} 在未绑定/缺码/码错三种情况下的
 *       契约码与状态码（§29.11 之前这里就是错的：401 未按契约码分类）；</li>
 *   <li>拒绝路径写进行为审计（V28 的 {@code outcome=DENIED}）——被拒必须<b>既拒得掉、又留得下痕</b>；</li>
 *   <li>回执里的 {@code tenantId} 是<b>被操作者</b>的租户：这一格在真 HTTP 面上才看得见，
 *       写错不会报错，只会让跨校核查把动作记到别人账上。</li>
 * </ol>
 *
 * <p>策略：先证明"三次拒绝都没有产生 revoked_at"（拒绝必须无副作用），再证明"成功那一次
 * 落了 ALLOWED 审计 + 会话真的整族撤销"，最后用 {@code GET /admin/audit-logs} 把同一个管理员的
 * DENIED 行与 APPLIED 行<b>按 (action, state) 成对</b>读回来——这正是 §52 那三态下发在真进程里的落点。
 *
 * <p><b>本版把第一跑纠正的三件事钉在用例里</b>（第一跑 3/3 失败，两处是我的用例缺陷）：
 * <ol>
 *   <li>审计计数必须带 {@code actor_id}。整套 E2E 共用一个容器库，只按 {@code action} 数会把别的用例
 *       算进来——第一版因此"证明"了一次拒绝同时留下放行行，即一条与产品相反的断言。</li>
 *   <li>会话撤销条数的口径必须与 {@code JooqDeviceSessionRepository#bulkRevoke} 的谓词
 *       （{@code status='ACTIVE'}）一致，用"未撤销且未过期"去数会对不上。</li>
 *   <li>校级管理员签发 MODERATOR 被反提权门禁挡下（{@code TenantApplicationService#grantMembership}
 *       要求平台管理员），而<b>平台管理员形态确实有可登录的落库写法</b>：门禁认的是校行上的
 *       {@code role}，跨校视图认的是 {@code viewScope} 里的哨兵，两条独立事实（见
 *       {@link #promoteToPlatformAdmin}）。第一跑时我据此得出过"HTTP 面产出不了平台管理员"的结论，
 *       那是否定性结论没按能力复查造成的误判，纠正过程记在台账 §53。</li>
 * </ol>
 */
@DisplayName("E2E 管理端账号动作：二次因子三挡拒绝→撤销会话→版主门禁与回收→审计三态可读")
class V2AdminAccountActionsE2EIT extends V2EndToEndFixture {

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of());
    }

    @Test
    @DisplayName("撤销会话：未绑定/缺码/码错三种拒绝都不留下 revoked_at，但每种都落一行 DENIED 审计")
    void sessionRevocationIsGatedAndEveryDenialLeavesTrace() {
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        Session student = registerAndLogin(SCHOOL_A);

        int deniedBefore = deniedRows(admin, "mfa.SESSION_REVOCATION");
        Response unbound = post("/api/v2/admin/users", admin.accessToken, newKey("revoke"),
                body().put("userId", student.accountId).put("action", "REVOKE_SESSIONS")
                        .put("reason", "E2E：管理员还没绑定二次因子"));
        assertThat(unbound.status()).as("信封=%s", unbound.body()).isEqualTo(403);
        assertThat(unbound.code()).isEqualTo("AUTH_MFA_REQUIRED");
        assertThat(activeSessionsOf(student)).as("被拒之后会话一条都不能少").isPositive();
        assertThat(deniedRows(admin, "mfa.SESSION_REVOCATION")).as("拒绝要留痕，否则核查时看不见有人在试")
                .isEqualTo(deniedBefore + 1);

        TotpCodes codes = bindTotp(admin);

        Response missingCode = post("/api/v2/admin/users", admin.accessToken, newKey("revoke"),
                body().put("userId", student.accountId).put("action", "REVOKE_SESSIONS")
                        .put("reason", "E2E：绑定之后故意漏发 otpCode"));
        assertThat(missingCode.status()).as("信封=%s", missingCode.body()).isEqualTo(403);
        assertThat(missingCode.code()).isEqualTo("AUTH_MFA_REQUIRED");

        Response wrongCode = post("/api/v2/admin/users", admin.accessToken, newKey("revoke"),
                body().put("userId", student.accountId).put("action", "REVOKE_SESSIONS")
                        .put("reason", "E2E：一次性码不在窗口内").put("otpCode", "000000"));
        assertThat(wrongCode.status()).as("信封=%s", wrongCode.body()).isEqualTo(401);
        assertThat(wrongCode.code()).isEqualTo("AUTH_MFA_INVALID");

        assertThat(activeSessionsOf(student)).as("三次拒绝合计不得产生任何撤销").isPositive();
        assertThat(deniedRows(admin, "mfa.SESSION_REVOCATION")).isEqualTo(deniedBefore + 3);
        assertThat(allowedRows(admin, "identity.session.revoke_all"))
                .as("被拒的动作不得同时留下\"已执行\"的审计行")
                .isZero();
    }

    @Test
    @DisplayName("带正确二次因子的那一发：回执带被操作者租户、会话整族撤销、审计落 ALLOWED，且列表读回三态")
    void successfulRevocationWritesReceiptSessionsAndAudit() {
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        Session student = registerAndLogin(SCHOOL_A);
        TotpCodes codes = bindTotp(admin);

        // 先制造一次失败：同一个管理员后面既要有一行 DENIED 又要有一行 APPLIED，清单才分得出三态。
        Response wrongCode = post("/api/v2/admin/users", admin.accessToken, newKey("revoke"),
                body().put("userId", student.accountId).put("action", "REVOKE_SESSIONS")
                        .put("reason", "E2E：先输错一次性码").put("otpCode", "000000"));
        assertThat(wrongCode.status()).as("信封=%s", wrongCode.body()).isEqualTo(401);
        assertThat(deniedRows(admin, "mfa.SESSION_REVOCATION")).isEqualTo(1);
        assertThat(allowedRows(admin, "identity.session.revoke_all")).as("错码那发不得撤销").isZero();

        int revokable = activeStatusSessionsOf(student);
        assertThat(revokable).as("被操作者必须先有可撤销的会话，否则下面的等式两边都是 0，等于没断言").isPositive();

        Response ok = post("/api/v2/admin/users", admin.accessToken, newKey("revoke"),
                body().put("userId", student.accountId).put("action", "REVOKE_SESSIONS")
                        .put("reason", "E2E：设备丢失，撤销全部会话").put("otpCode", codes.next()));
        assertThat(ok.status()).as("信封=%s", ok.body()).isEqualTo(200);
        assertThat(ok.body().path("state").asText()).isEqualTo("APPLIED");
        assertThat(ok.body().path("auditLogId").asText()).as("契约要求回执必须能回查审计行").isNotBlank();
        // 这一格是 C3 修过的：回执租户必须是被操作者的，不是操作者的
        assertThat(ok.body().path("tenantId").asText()).isEqualTo(String.valueOf(SCHOOL_A));

        assertThat(activeSessionsOf(student)).as("该账号当前这一族会话必须整族撤销").isZero();
        assertThat(activeStatusSessionsOf(student)).as("撤销后不得再有 status='ACTIVE' 的行").isZero();
        // 撤销原因与操作者要落成事实，不能只剩一个 revoked_at：核查时要能回答"是谁清的"
        assertThat(jdbc.queryForObject("SELECT count(*) FROM device_session WHERE account_id = ?"
                        + " AND revoke_reason = 'ADMIN_REVOKE' AND revoked_by = ?", Integer.class,
                UuidBytes.toBytes(java.util.UUID.fromString(student.accountId)),
                UuidBytes.toBytes(java.util.UUID.fromString(admin.accountId))))
                .as("被撤销的行数必须等于撤销前 status='ACTIVE' 的行数（与 bulkRevoke 同谓词）")
                .isEqualTo(revokable);
        assertThat(allowedRows(admin, "identity.session.revoke_all")).isEqualTo(1);
        assertThat(deniedRows(admin, "identity.session.revoke_all")).as("成功那一次不得同时留下一行拒绝")
                .isZero();

        // §52 三态在真进程里的落点：清单必须把同一个动作码的拒绝行与放行行分得开。
        // 按 (action, state) 成对取值，而不是在 JSON 文本里 find 一个词——后者会被 reason 撞中。
        Response list = get("/api/v2/admin/audit-logs?actorId=" + admin.accountId + "&limit=50",
                admin.accessToken);
        assertThat(list.status()).as("信封=%s", list.body()).isEqualTo(200);
        assertThat(list.body().path("hasMore").asBoolean())
                .as("窗口装不下本次种下的行，断言就会因为截断而偶然成立或偶然失败").isFalse();
        Set<String> actionAndState = actionAndStateOf(list.body().path("items"));
        assertThat(actionAndState)
                .as("清单实际内容=%s", actionAndState)
                .contains("mfa.SESSION_REVOCATION|DENIED", "mfa.SESSION_REVOCATION|APPLIED",
                        "identity.session.revoke_all|APPLIED", "ACCOUNT_SESSIONS_REVOKE|APPLIED");
    }

    @Test
    @DisplayName("版主：校级签发被门禁挡下并留下 DENIED 痕；平台签发成功且记得下签发人；回收按角色精确命中；他校管理员连门都进不去")
    void moderatorRoleGatesAndRevocationLeaveTraces() {
        Session schoolAdmin = registerAndLoginAdmin(SCHOOL_A);
        Session platform = registerAndLoginAdmin(SCHOOL_A);
        promoteToPlatformAdmin(platform);
        Session foreign = registerAndLoginAdmin(SCHOOL_B);
        Session student = registerAndLogin(SCHOOL_A);
        TotpCodes schoolCodes = bindTotp(schoolAdmin);
        TotpCodes platformCodes = bindTotp(platform);

        // ① 反提权门禁：校级管理员不得签发任何管理角色。这一发必须挡下——并且审计里看得见。
        Response grantAttempt = post("/api/v2/admin/users", schoolAdmin.accessToken, newKey("grant"),
                body().put("userId", student.accountId).put("action", "GRANT_MODERATOR")
                        .put("reason", "E2E：校级管理员试图签发版主").put("otpCode", schoolCodes.next()));
        assertThat(grantAttempt.status()).as("信封=%s", grantAttempt.body()).isEqualTo(403);
        assertThat(grantAttempt.code()).isEqualTo("ACCESS_DENIED");
        assertThat(activeMembership(student, "MODERATOR")).as("被挡下的签发不得留下成员关系").isZero();
        assertThat(deniedRows(schoolAdmin, "tenant.membership.grant"))
                .as("试图提权被挡下必须留痕：否则一次被挡和一百次被挡在审计里同形")
                .isEqualTo(1);
        assertThat(allowedRows(schoolAdmin, "tenant.membership.grant")).isZero();
        assertThat(allowedRows(schoolAdmin, "MODERATOR_GRANT"))
                .as("领域层挡下之后交付层不得再补一行\"已执行\"的平台侧审计")
                .isZero();

        // ② 平台管理员签发：这才是契约里 GRANT_MODERATOR 真正可执行的那条路径
        Response granted = post("/api/v2/admin/users", platform.accessToken, newKey("grant"),
                body().put("userId", student.accountId).put("action", "GRANT_MODERATOR")
                        .put("reason", "E2E：平台管理员签发版主").put("otpCode", platformCodes.next()));
        assertThat(granted.status()).as("信封=%s", granted.body()).isEqualTo(200);
        assertThat(granted.body().path("state").asText()).isEqualTo("APPLIED");
        assertThat(granted.body().path("tenantId").asText())
                .as("回执租户是目标关系所在学校").isEqualTo(String.valueOf(SCHOOL_A));
        assertThat(activeMembership(student, "MODERATOR")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tenant_membership WHERE account_id = ?"
                        + " AND role = 'MODERATOR' AND tenant_id = ? AND granted_by = ? AND status = 'ACTIVE'",
                Integer.class, UuidBytes.toBytes(java.util.UUID.fromString(student.accountId)), SCHOOL_A,
                UuidBytes.toBytes(java.util.UUID.fromString(platform.accountId))))
                .as("签发人必须是平台管理员本人：只有一行 MODERATOR 关系，关系表才是事实源")
                .isEqualTo(1);
        assertThat(allowedRows(platform, "tenant.membership.grant")).isEqualTo(1);
        assertThat(allowedRows(platform, "MODERATOR_GRANT")).isEqualTo(1);

        // ③ 校级回收：按角色精确命中，学生关系不得被连带删掉
        Response revoked = post("/api/v2/admin/users", schoolAdmin.accessToken, newKey("revoke-role"),
                body().put("userId", student.accountId).put("action", "REVOKE_MODERATOR")
                        .put("reason", "E2E：回收版主").put("otpCode", schoolCodes.next()));
        assertThat(revoked.status()).as("信封=%s", revoked.body()).isEqualTo(200);
        assertThat(activeMembership(student, "MODERATOR")).as("回收后现役版主关系必须归零").isZero();
        assertThat(activeMembership(student, "STUDENT"))
                .as("回收必须按角色精确命中：把学生关系一起删掉是比目标更大的破坏面")
                .isEqualTo(1);
        assertThat(allowedRows(schoolAdmin, "tenant.membership.revoke")).isEqualTo(1);
        // 同一个动作在两套词汇里各留一行：点号小写（identity 写）与大写目录码（platform 写）
        assertThat(allowedRows(schoolAdmin, "MODERATOR_REVOKE")).isEqualTo(1);

        // ④ 他校管理员：门禁在 MFA 之后、动作之前挡住，且这一挡要留痕
        TotpCodes foreignCodes = bindTotp(foreign);
        Response crossSchool = post("/api/v2/admin/users", foreign.accessToken, newKey("cross"),
                body().put("userId", student.accountId).put("action", "REVOKE_SESSIONS")
                        .put("reason", "E2E：他校管理员试图撤销").put("otpCode", foreignCodes.next()));
        assertThat(crossSchool.status()).as("他校目标不得被受理（信封=%s）", crossSchool.body())
                .isEqualTo(403);
        assertThat(crossSchool.code()).isEqualTo("TENANT_MISMATCH");
        assertThat(activeSessionsOf(student)).as("越权尝试不得撤销任何人——该账号会话应当原样还在")
                .isPositive();
        assertThat(allowedRows(foreign, "identity.session.revoke_all"))
                .as("被挡下的这一次不得产生\"已执行\"审计")
                .isZero();
        assertThat(deniedRows(foreign, "identity.session.revoke_all"))
                .as("跨校尝试要留下 DENIED 行；这条断言顺带证明点号词汇与 outcome 能一起查到")
                .isEqualTo(1);
    }

    // ------------------------------------------------------------------ 库内读数

    /** 该账号当前还活着的会话数（未撤销且未过期）。撤销前必然 ≥1。 */
    private int activeSessionsOf(Session student) {
        return jdbc.queryForObject("SELECT count(*) FROM device_session WHERE account_id = ?"
                        + " AND revoked_at IS NULL AND expires_at > UTC_TIMESTAMP(6)", Integer.class,
                UuidBytes.toBytes(java.util.UUID.fromString(student.accountId)));
    }

    /**
     * 与 {@code JooqDeviceSessionRepository#bulkRevoke} 的谓词同口径的可撤销行数（{@code status='ACTIVE'}）。
     * 用它做等式两边，才不会把"已过期但未撤销"的行算漏。
     */
    private int activeStatusSessionsOf(Session student) {
        return jdbc.queryForObject("SELECT count(*) FROM device_session WHERE account_id = ?"
                + " AND status = 'ACTIVE'", Integer.class,
                UuidBytes.toBytes(java.util.UUID.fromString(student.accountId)));
    }

    private int activeMembership(Session student, String role) {
        return jdbc.queryForObject("SELECT count(*) FROM tenant_membership WHERE account_id = ?"
                        + " AND role = ? AND status = 'ACTIVE' AND revoked_at IS NULL", Integer.class,
                UuidBytes.toBytes(java.util.UUID.fromString(student.accountId)), role);
    }

    /**
     * 把一个已登录的本校管理员就地提升为平台管理员——V2 里<b>唯一能登录</b>的
     * {@code ActiveTenant#isPlatformAdmin()} 形态。手法与 {@code registerAndLoginAdmin} 同源：
     * 角色不是令牌 claim，每次请求都回读 {@code tenant_membership}，所以改这一行即刻生效。
     *
     * <p>为什么不是"插一条哨兵学校 0 的平台级关系然后登录"：{@code MembershipSelection#select}
     * 明确过滤 {@code platformWide()} 的行（那条关系授予的是跨校读取范围，不是一个可切入的租户），
     * 拿它当当前关系会让 {@code authenticate} 直接失败。因此门禁认的是<b>校行上的 role</b>，
     * 跨校读取认的是 <b>viewScope 里的哨兵</b>（{@code ActiveTenant#viewScopeAllowed}）——
     * 运营要两行都有才是一个完整的平台管理员。本用例只需要前者，所以只改 role。
     *
     * <p>不动 {@code tenant_version}：令牌 claim 校验的是它，改了会把已签发的令牌一并作废。
     */
    private void promoteToPlatformAdmin(Session actor) {
        int rows = jdbc.update("UPDATE tenant_membership SET role='PLATFORM_ADMIN'"
                        + " WHERE account_id = ? AND tenant_id = ? AND revoked_at IS NULL",
                UuidBytes.toBytes(java.util.UUID.fromString(actor.accountId)), actor.tenantId);
        if (rows != 1) {
            throw new IllegalStateException("提升平台管理员未命中唯一成员关系行（rows=" + rows
                    + "，账号=" + actor.accountId + "）");
        }
    }

    private int deniedRows(Session actor, String action) {
        return auditRows(actor, action, "DENIED");
    }

    private int allowedRows(Session actor, String action) {
        return auditRows(actor, action, "ALLOWED");
    }

    /** 清单里每行的 {@code action|state} 对（同一个动作码可能同时出现拒绝与放行两种状态）。 */
    private static Set<String> actionAndStateOf(JsonNode items) {
        Set<String> pairs = new HashSet<>();
        for (JsonNode item : items) {
            pairs.add(item.path("action").asText() + "|" + item.path("state").asText());
        }
        return pairs;
    }

    /**
     * 按 (操作者, action, outcome) 精确计数——<b>必须带 actor_id</b>：整套 E2E 共用一个容器库，
     * 只按 action 数会把别的用例的行算进来（第一版就是这么错的：它"证明"了一次拒绝同时留下了放行行）。
     *
     * <p>这一句本身就是 §52 的判据：同一个 {@code action} 既可能是拒绝行也可能是放行行，
     * 没有 outcome 就数不出来。
     */
    private int auditRows(Session actor, String action, String outcome) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM operation_audit"
                        + " WHERE actor_id = ? AND action = ? AND outcome = ?",
                Integer.class, UuidBytes.toBytes(java.util.UUID.fromString(actor.accountId)), action, outcome);
        return count == null ? 0 : count;
    }
}
