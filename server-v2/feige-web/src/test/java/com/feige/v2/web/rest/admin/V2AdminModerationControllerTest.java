package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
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
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.content.application.CommandContext;
import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentOperationResult;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.AccountStatus;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.rating.CourseRating;
import com.feige.v2.platform.rating.RatingApplicationService;

/**
 * 管理端内容/用户/评价处置的交付面行为：每条路由 happy path + 未认证 401 + 跨租户拒绝。
 * 内容命令的租户与认证状态取自服务端快照（snapshotFor），幂等键取契约要求的 Idempotency-Key 头。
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
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        contents = mock(ContentApplicationService.class);
        identity = mock(IdentityApplicationService.class);
        ratings = mock(RatingApplicationService.class);
        profiles = mock(StudentVerificationApplicationService.class);
        when(profiles.snapshotFor(any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(V2AdminEndpointHarness.snapshot());
        mvc = V2AdminEndpointHarness.mvc(
                new V2AdminModerationController(contents, identity, ratings, profiles),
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
        org.mockito.Mockito.verify(contents).moderate(ctx.capture(), eq(CONTENT_ID),
                eq(ContentApplicationService.Moderation.PIN), eq("置顶展示"));
        org.assertj.core.api.Assertions.assertThat(ctx.getValue().tenantId())
                .isEqualTo(V2AdminEndpointHarness.TENANT_A);
        org.assertj.core.api.Assertions.assertThat(ctx.getValue().idempotencyKey()).isNotNull();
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
                .andExpect(jsonPath("$.tenantId").value("101"));
    }

    @Test
    @DisplayName("POST /users（ENABLE）：解封走 unbanAccount")
    void unbansUser() throws Exception {
        when(identity.unbanAccount(any(), any(), any())).thenReturn(account(AccountStatus.ACTIVE));

        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "unban-20260301-a1b2c3d4")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"ENABLE\",\"reason\":\"申诉通过恢复账号\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("APPLIED"));
    }

    @Test
    @DisplayName("POST /users（RESET_CREDENTIAL 等）：用例未装配 → 503 CAPABILITY_NOT_CONFIGURED")
    void unsupportedUserActionsRefuseHonestly() throws Exception {
        mvc.perform(post("/api/v2/admin/users")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"userId\":\"" + USER_ID.value()
                                + "\",\"action\":\"RESET_CREDENTIAL\",\"reason\":\"管理端重置口令\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));
        verifyNoInteractions(identity);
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
