package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.content.application.CommandContext;
import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentOperationResult;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.AccountStatus;
import com.feige.v2.identity.domain.MembershipStatus;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.platform.port.OperationAuditGateway;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.rating.CourseRating;
import com.feige.v2.platform.rating.RatingApplicationService;

/**
 * 管理端内容/用户/评价处置的交付面行为：每条路由 happy path + 未认证 401 + 跨租户拒绝。
 * 内容命令的租户与认证状态取自服务端快照（snapshotFor），幂等键取契约要求的 Idempotency-Key 头。
 *
 * <p>每条成功的动作都必须落一行 {@code operation_audit} 并把它的 id 回填进回执
 * （契约 {@code AdminActionReceipt.auditLogId} 必填）；审计网关是记录型替身，
 * 所以"有没有落、落在哪个动作码上"是可以逐条核对的，而不是"看起来返回了 200"。
 */
@DisplayName("管理端内容审核 / 账号动作 / 评价裁决")
class V2AdminModerationControllerTest {

    private static final PublicId CONTENT_ID = PublicId.random();
    private static final PublicId USER_ID = PublicId.random();
    private static final PublicId RATING_ID = PublicId.random();

    private ContentApplicationService contents;
    private IdentityApplicationService identity;
    private RatingApplicationService ratings;
    private StudentVerificationApplicationService profiles;
    private TenantApplicationService tenants;
    private V2AdminEndpointHarness.RecordingAudit audit;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        contents = mock(ContentApplicationService.class);
        identity = mock(IdentityApplicationService.class);
        ratings = mock(RatingApplicationService.class);
        profiles = mock(StudentVerificationApplicationService.class);
        tenants = mock(TenantApplicationService.class);
        audit = new V2AdminEndpointHarness.RecordingAudit();
        when(profiles.snapshotFor(any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(V2AdminEndpointHarness.snapshot());
        mvc = V2AdminEndpointHarness.mvc(
                new V2AdminModerationController(contents, identity, ratings, profiles, tenants,
                        V2AdminEndpointHarness.adminAudit(audit)),
                V2AdminEndpointHarness.tenants());
    }

    private static ContentOperationResult result() {
        return new ContentOperationResult(CONTENT_ID, ContentStatus.PUBLISHED, 1L, 3L, false, false, "cache-key");
    }

    @Test
    @DisplayName("POST /contents（TOP）：置顶走内容域 moderate，CommandContext 携带服务端认证快照")
    void pinsContent() throws Exception {
        when(contents.moderate(any(), any(), any(), any())).thenReturn(result());

        mvc.perform(post("/api/v2/admin/contents")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "pin-20260301-a1b2c3d4")
                        .contentType("application/json")
                        .content("{\"contentId\":\"" + CONTENT_ID.value()
                                + "\",\"action\":\"TOP\",\"reason\":\"置顶展示\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receiptId").value(CONTENT_ID.value()))
                .andExpect(jsonPath("$.action").value("TOP"))
                .andExpect(jsonPath("$.state").value("APPLIED"))
                .andExpect(jsonPath("$.tenantId").value("101"));

        ArgumentCaptor<CommandContext> ctx = ArgumentCaptor.forClass(CommandContext.class);
        verify(contents).moderate(ctx.capture(), eq(CONTENT_ID),
                eq(ContentApplicationService.Moderation.PIN), eq("置顶展示"));
        assertThat(ctx.getValue().tenantId())
                .isEqualTo(V2AdminEndpointHarness.TENANT_A);
        assertThat(ctx.getValue().idempotencyKey()).isNotNull();

        var entry = onlyAuditRow();
        assertThat(entry.action()).isEqualTo("CONTENT_TOP");
        assertThat(entry.targetType()).isEqualTo("content");
        assertThat(entry.targetId()).isEqualTo(CONTENT_ID);
        assertThat(entry.reason()).isEqualTo("置顶展示");
        assertThat(entry.afterSummary())
                .as("摘要写状态事实，审计查询才能区分\"这次真的改了\"与\"幂等重放\"")
                .isEqualTo("status=PUBLISHED revision=1");
    }

    @ParameterizedTest(name = "{0} → 审计动作码 {1}")
    @CsvSource({"APPROVE,CONTENT_APPROVE", "REJECT,CONTENT_REJECT", "TOP,CONTENT_TOP", "UNTOP,CONTENT_UNTOP",
            "FOLD,CONTENT_FOLD", "UNFOLD,CONTENT_UNFOLD", "DELETE,CONTENT_FORCE_DELETE",
            "RESTORE,CONTENT_RESTORE"})
    @DisplayName("八种内容动作各自的审计动作码：映射错位=审计查询把删除读成置顶")
    void everyContentActionHasItsOwnAuditCode(String action, String auditCode) throws Exception {
        when(contents.moderate(any(), any(), any(), any())).thenReturn(result());
        when(contents.review(any(), any(), any())).thenReturn(result());

        mvc.perform(post("/api/v2/admin/contents")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "audit-" + action + "-a1b2c3d4")
                        .contentType("application/json")
                        .content("{\"contentId\":\"" + CONTENT_ID.value() + "\",\"action\":\"" + action
                                + "\",\"reason\":\"板块运营已复核\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value(action))
                .andExpect(jsonPath("$.auditLogId").exists());

        var entry = onlyAuditRow();
        assertThat(entry.action()).isEqualTo(auditCode);
        assertThat(entry.targetType()).isEqualTo("content");
        assertThat(entry.reason()).isEqualTo("板块运营已复核");
    }

    @Test
    @DisplayName("内容动作幂等重放：仍留一行审计，摘要标明 replayed=true（不伪装成一次二次执行）")
    void replayedContentActionIsStillAudited() throws Exception {
        when(contents.moderate(any(), any(), any(), any()))
                .thenReturn(ContentOperationResult.replay(CONTENT_ID, "cache-key"));

        mvc.perform(post("/api/v2/admin/contents")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "pin-20260301-a1b2c3d4")
                        .contentType("application/json")
                        .content("{\"contentId\":\"" + CONTENT_ID.value()
                                + "\",\"action\":\"TOP\",\"reason\":\"置顶展示\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.auditLogId").exists());

        var entry = onlyAuditRow();
        assertThat(entry.afterSummary()).isEqualTo("replayed=true");
    }

    @Test
    @DisplayName("POST /contents（APPROVE）：审核通过走内容域 review 入口")
    void approvesContent() throws Exception {
        when(contents.review(any(), any(), any())).thenReturn(result());

        mvc.perform(post("/api/v2/admin/contents")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "approve-20260301-a1b2c3d4")
                        .contentType("application/json")
                        .content("{\"contentId\":\"" + CONTENT_ID.value()
                                + "\",\"action\":\"APPROVE\",\"reason\":\"内容合规\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("APPROVE"));
    }

    @Test
    @DisplayName("POST /contents 缺 Idempotency-Key 头 → 400：内容域幂等仓储靠它区分重放")
    void contentActionWithoutIdempotencyKeyIsRejected() throws Exception {
        mvc.perform(post("/api/v2/admin/contents")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"contentId\":\"" + CONTENT_ID.value() + "\",\"action\":\"TOP\",\"reason\":\"置顶\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(contents);
    }

    @Test
    @DisplayName("POST /users（DISABLE）：封禁走 identity 的 banAccount（MFA + 审计在服务内）")
    void bansUser() throws Exception {
        when(identity.banAccount(any(), any(), any())).thenReturn(account(AccountStatus.DISABLED));

        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "ban-20260301-a1b2c3d4")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"DISABLE\",\"reason\":\"多次发布违规内容\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receiptId").value(USER_ID.value()))
                .andExpect(jsonPath("$.action").value("DISABLE"))
                .andExpect(jsonPath("$.state").value("APPLIED"))
                .andExpect(jsonPath("$.occurredAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.tenantId").value("101"));

        var entry = onlyAuditRow();
        assertThat(entry.action()).isEqualTo("ACCOUNT_BAN");
        assertThat(entry.targetType()).isEqualTo("account");
        assertThat(entry.targetId()).isEqualTo(USER_ID);
        assertThat(entry.afterSummary()).isEqualTo("status=DISABLED");
        assertThat(entry.ipPrefix()).isEqualTo("127.0.0.0/24");
    }

    @Test
    @DisplayName("POST /users（ENABLE）：解封走 unbanAccount，审计动作码与封禁分开")
    void unbansUser() throws Exception {
        when(identity.unbanAccount(any(), any(), any())).thenReturn(account(AccountStatus.ACTIVE));

        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "unban-20260301-a1b2c3d4")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"ENABLE\",\"reason\":\"申诉通过恢复账号\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("APPLIED"))
                .andExpect(jsonPath("$.auditLogId").exists());

        var entry = onlyAuditRow();
        assertThat(entry.action()).as("解封不是封禁，动作码必须可分")
                .isEqualTo("ACCOUNT_ENABLE");
        assertThat(entry.afterSummary()).isEqualTo("status=ACTIVE");
    }

    @Test
    @DisplayName("POST /users（REVOKE_SESSIONS）：整账号会话清场，回执与审计都落在目标账号上")
    void revokesEverySessionOfAnAccount() throws Exception {
        when(identity.revokeAllSessionsOf(any(), any(), any())).thenReturn(
                new IdentityApplicationService.SessionRevocation(USER_ID,
                        V2AdminEndpointHarness.TENANT_A, 3));

        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"REVOKE_SESSIONS\",\"reason\":\"设备遗失\","
                                + "\"otpCode\":\"123456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("REVOKE_SESSIONS"))
                .andExpect(jsonPath("$.auditLogId").isString());

        ArgumentCaptor<IdentityApplicationService.RevokeSessionsCommand> command =
                ArgumentCaptor.forClass(IdentityApplicationService.RevokeSessionsCommand.class);
        verify(identity).revokeAllSessionsOf(any(), any(), command.capture());
        assertThat(command.getValue().accountId()).isEqualTo(USER_ID);
        assertThat(command.getValue().otpCode()).as("MFA 口令必须穿到领域门禁，不能被交付层吞掉")
                .isEqualTo("123456");

        var entry = onlyAuditRow();
        assertThat(entry.action()).isEqualTo("ACCOUNT_SESSIONS_REVOKE");
        assertThat(entry.targetId()).isEqualTo(USER_ID);
        assertThat(entry.afterSummary()).isEqualTo("撤销会话 3 条");
    }

    @Test
    @DisplayName("POST /users（GRANT_MODERATOR / REVOKE_MODERATOR）：角色授予与回收走 membership，动作码可分")
    void grantsAndRevokesModeratorRole() throws Exception {
        when(tenants.grantMembership(any(), any(), any())).thenReturn(
                membership(ActorRole.MODERATOR, MembershipStatus.ACTIVE));
        when(tenants.revokeRole(any(), any(), any())).thenReturn(
                membership(ActorRole.MODERATOR, MembershipStatus.REVOKED));

        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"GRANT_MODERATOR\",\"reason\":\"板块值班\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"REVOKE_MODERATOR\",\"reason\":\"离职\"}"))
                .andExpect(status().isOk());

        ArgumentCaptor<TenantApplicationService.GrantMembershipCommand> granted =
                ArgumentCaptor.forClass(TenantApplicationService.GrantMembershipCommand.class);
        verify(tenants).grantMembership(any(), any(), granted.capture());
        assertThat(granted.getValue().role()).as("路由名叫授予版主，签发角色就不能是别的").isEqualTo(ActorRole.MODERATOR);
        assertThat(granted.getValue().schoolId()).isEqualTo(V2AdminEndpointHarness.TENANT_A);

        ArgumentCaptor<TenantApplicationService.RevokeRoleCommand> revoked =
                ArgumentCaptor.forClass(TenantApplicationService.RevokeRoleCommand.class);
        verify(tenants).revokeRole(any(), any(), revoked.capture());
        assertThat(revoked.getValue().role()).as("回收必须按角色定位：不带角色的那条 API 会先删掉学生关系")
                .isEqualTo(ActorRole.MODERATOR);

        assertThat(audit.appended).extracting(OperationAuditGateway.OperationAuditEntry::action)
                .containsExactly("MODERATOR_GRANT", "MODERATOR_REVOKE");
    }

    @Test
    @DisplayName("跨校处置时回执带的是目标账号的学校，不是操作者的学校（两格不相等，写错就误导运营）")
    void receiptCarriesTargetTenantNotActorTenant() throws Exception {
        when(identity.revokeAllSessionsOf(any(), any(), any())).thenReturn(
                new IdentityApplicationService.SessionRevocation(USER_ID,
                        V2AdminEndpointHarness.TENANT_B, 1));

        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"REVOKE_SESSIONS\",\"reason\":\"协助他校处置\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value(String.valueOf(V2AdminEndpointHarness.TENANT_B)));
    }

    private static TenantMembership membership(ActorRole role, MembershipStatus status) {
        Instant when = V2AdminEndpointHarness.T0;
        return new TenantMembership(PublicId.random(), USER_ID, V2AdminEndpointHarness.TENANT_A, role, status,
                1L, false, V2AdminEndpointHarness.ADMIN, when,
                status == MembershipStatus.REVOKED ? when : null, "测试", 2L);
    }

    @Test
    @DisplayName("POST /users（RESET_CREDENTIAL）：唯一的凭据入口是本人自助改密，管理员那条仍诚实 503")
    void unsupportedUserActionsRefuseHonestly() throws Exception {
        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"RESET_CREDENTIAL\",\"reason\":\"管理端重置口令\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"))
                .andExpect(jsonPath("$.message").value(
                        containsString("没有可用的凭据通道")));
        verifyNoInteractions(identity);
        assertThat(audit.appended)
                .as("动作根本没执行，审计里不许出现这条动作")
                .isEmpty();
    }

    @Test
    @DisplayName("POST /ratings（REMOVED）：隐藏违规评价，scoreBps=评分×1000 整数")
    void hidesRating() throws Exception {
        when(ratings.hideRating(any(), any(), any())).thenReturn(rating(CourseRating.HIDDEN));

        mvc.perform(post("/api/v2/admin/ratings")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"ratingId\":\"" + RATING_ID.value()
                                + "\",\"verdict\":\"REMOVED\",\"reason\":\"恶意差评证据充分\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(RATING_ID.value()))
                .andExpect(jsonPath("$.state").value("HIDDEN"))
                .andExpect(jsonPath("$.scoreBps").value(4500));
    }

    @Test
    @DisplayName("未认证 401（TENANT_CONTEXT_MISSING），请求不进入 Controller")
    void unauthenticatedIsRejected() throws Exception {
        mvc.perform(post("/api/v2/admin/contents")
                        .contentType("application/json")
                        .content("{\"contentId\":\"" + CONTENT_ID.value() + "\",\"action\":\"TOP\",\"reason\":\"x\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(contents);
    }

    @Test
    @DisplayName("跨租户拒绝：封禁他校账号 → 服务内 requireSameTenant 抛 TENANT_MISMATCH 403")
    void crossTenantBanIsDenied() throws Exception {
        when(identity.banAccount(any(), any(), any()))
                .thenThrow(ErrorCode.TENANT_MISMATCH.of("账号不属于当前学校"));

        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"DISABLE\",\"reason\":\"越权封禁尝试\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TENANT_MISMATCH"));
        assertThat(audit.appended)
                .as("越权尝试在领域层就被挡下，动作没有执行就不许有审计行")
                .isEmpty();
    }

    /** 恰好一行审计：多写=一次点击记成两次动作，少写=管理动作无人可查，两种都判红。 */
    private com.feige.v2.platform.port.OperationAuditGateway.OperationAuditEntry onlyAuditRow() {
        assertThat(audit.appended)
                .as("每条成功的动作必须留下恰好一行 operation_audit")
                .hasSize(1);
        return audit.appended.get(0);
    }

    @Test
    @DisplayName("学生角色 403：处置动作需要管理角色")
    void studentRoleIsRejected() throws Exception {
        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"DISABLE\",\"reason\":\"学生令牌试图封禁\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        verifyNoInteractions(identity);
    }

    private static Account account(AccountStatus status) {
        return new Account(USER_ID, PublicId.random(), V2AdminEndpointHarness.TENANT_A, "小明", status,
                null, null, V2AdminEndpointHarness.T0, V2AdminEndpointHarness.T0, null,
                V2AdminEndpointHarness.ADMIN, "测试", null, 2L);
    }

    private static CourseRating rating(String state) {
        return new CourseRating(RATING_ID, V2AdminEndpointHarness.TENANT_A, PublicId.random(),
                V2AdminEndpointHarness.STUDENT, new BigDecimal("4.5"), "讲得不错", state,
                V2AdminEndpointHarness.T0, 1L);
    }
}
