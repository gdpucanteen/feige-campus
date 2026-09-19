package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.StudentVerificationApplicationService.ReviewCommand;
import com.feige.v2.identity.application.StudentVerificationApplicationService.ReviewQueueQuery;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * /api/v2/admin/verifications* 与 /api/v2/admin/schools/{id}/access-policy 的交付面行为：
 * 每条路由 happy path + 未认证 401 + 校级管理员跨校 403 TENANT_MISMATCH（谓词只来自服务端租户上下文）。
 */
@DisplayName("管理端认证审核与学校访问策略")
class V2AdminVerificationControllerTest {

    private static final PublicId VERIFICATION = PublicId.random();

    private StudentVerificationApplicationService profiles;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        profiles = mock(StudentVerificationApplicationService.class);
        TenantApplicationService tenants = V2AdminEndpointHarness.tenants();
        mvc = V2AdminEndpointHarness.mvc(new V2AdminVerificationController(profiles), tenants);
    }

    @Test
    @DisplayName("GET /verifications：管理员拉到本校 PENDING 队列，服务收到的 schoolId 谓词来自服务端上下文")
    void listsReviewQueue() throws Exception {
        when(profiles.reviewQueue(any(), any(), any())).thenReturn(new CursorPage<>(
                java.util.List.of(V2AdminEndpointHarness.verification(VERIFICATION,
                        V2AdminEndpointHarness.TENANT_A, VerificationStatus.PENDING, 4L)), null, false));

        mvc.perform(get("/api/v2/admin/verifications").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(VERIFICATION.value()))
                .andExpect(jsonPath("$.items[0].status").value("PENDING"))
                .andExpect(jsonPath("$.items[0].tenantId").value("101"))
                .andExpect(jsonPath("$.items[0].studentNumberMasked").value("2023****07"))
                .andExpect(jsonPath("$.items[0].version").value(4));

        ArgumentCaptor<ReviewQueueQuery> query = ArgumentCaptor.forClass(ReviewQueueQuery.class);
        ArgumentCaptor<ActiveTenant> reviewer = ArgumentCaptor.forClass(ActiveTenant.class);
        org.mockito.Mockito.verify(profiles).reviewQueue(reviewer.capture(), any(), query.capture());
        assertThat(reviewer.getValue().tenantId()).isEqualTo(V2AdminEndpointHarness.TENANT_A);
        assertThat(query.getValue().status()).isEqualTo(VerificationStatus.PENDING);
    }

    @Test
    @DisplayName("POST /verifications/{id}/approve：通过审核返回 VERIFIED 全字段")
    void approvesVerification() throws Exception {
        when(profiles.review(any(), any(), any())).thenReturn(V2AdminEndpointHarness.verification(VERIFICATION,
                V2AdminEndpointHarness.TENANT_A, VerificationStatus.VERIFIED, 5L));

        mvc.perform(post("/api/v2/admin/verifications/" + VERIFICATION.value() + "/approve")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"note\":\"材料齐全\",\"expectedVersion\":4}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(VERIFICATION.value()))
                .andExpect(jsonPath("$.status").value("VERIFIED"))
                .andExpect(jsonPath("$.reviewerId").value(V2AdminEndpointHarness.ADMIN.value()))
                .andExpect(jsonPath("$.version").value(5));

        ArgumentCaptor<ReviewCommand> command = ArgumentCaptor.forClass(ReviewCommand.class);
        org.mockito.Mockito.verify(profiles).review(any(), any(), command.capture());
        assertThat(command.getValue().expectedVersion()).isEqualTo(4L);
        assertThat(command.getValue().decision())
                .isEqualTo(StudentVerificationApplicationService.ReviewDecision.APPROVE);
    }

    @Test
    @DisplayName("POST /verifications/{id}/reject 与 /revoke：驳回与撤销同样落在 identity 的强制入口")
    void rejectsAndRevokes() throws Exception {
        when(profiles.review(any(), any(), any())).thenReturn(V2AdminEndpointHarness.verification(VERIFICATION,
                V2AdminEndpointHarness.TENANT_A, VerificationStatus.REJECTED, 5L));
        when(profiles.revoke(any(), any(), any())).thenReturn(V2AdminEndpointHarness.verification(VERIFICATION,
                V2AdminEndpointHarness.TENANT_A, VerificationStatus.REVOKED, 6L));

        mvc.perform(post("/api/v2/admin/verifications/" + VERIFICATION.value() + "/reject")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"MATERIAL_UNCLEAR\",\"expectedVersion\":4}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        mvc.perform(post("/api/v2/admin/verifications/" + VERIFICATION.value() + "/revoke")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"reason\":\"VIOLATION\",\"expectedVersion\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REVOKED"));
    }

    @Test
    @DisplayName("GET /schools/{id}/access-policy：本校策略 200 全字段")
    void readsAccessPolicy() throws Exception {
        when(profiles.requirePolicy(V2AdminEndpointHarness.TENANT_A)).thenReturn(
                V2AdminEndpointHarness.policy(V2AdminEndpointHarness.TENANT_A,
                        SchoolAccessPolicyMode.VERIFIED_ONLY, 3L));

        mvc.perform(get("/api/v2/admin/schools/101/access-policy")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value("101"))
                .andExpect(jsonPath("$.mode").value("VERIFIED_ONLY"))
                .andExpect(jsonPath("$.studentVerificationEnabled").value(true))
                .andExpect(jsonPath("$.policyVersion").value(3));
    }

    @Test
    @DisplayName("PUT /schools/{id}/access-policy：变更经 changePolicy（服务内二次因子 + 审计 + 版本递增）")
    void updatesAccessPolicy() throws Exception {
        when(profiles.changePolicy(any(), any(), any())).thenReturn(
                V2AdminEndpointHarness.policy(V2AdminEndpointHarness.TENANT_A,
                        SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL, 4L));

        mvc.perform(put("/api/v2/admin/schools/101/access-policy")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"mode\":\"VERIFIED_SAME_SCHOOL\",\"expectedVersion\":3,\"reason\":\"收紧口径\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.policyVersion").value(4))
                .andExpect(jsonPath("$.mode").value("VERIFIED_SAME_SCHOOL"));
    }

    @Test
    @DisplayName("未认证 401（TENANT_CONTEXT_MISSING），请求不进入 Controller")
    void unauthenticatedIsRejected() throws Exception {
        mvc.perform(get("/api/v2/admin/verifications"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(profiles);
    }

    @Test
    @DisplayName("失效令牌 401（AUTH_TOKEN_REVOKED）")
    void revokedTokenIsRejected() throws Exception {
        mvc.perform(get("/api/v2/admin/verifications").header("Authorization", "Bearer stale-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_TOKEN_REVOKED"));
        verifyNoInteractions(profiles);
    }

    @Test
    @DisplayName("非管理角色 403（ACCESS_DENIED）：学生令牌进不了管理端")
    void studentRoleIsRejected() throws Exception {
        mvc.perform(get("/api/v2/admin/verifications").header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        verifyNoInteractions(profiles);
    }

    @Test
    @DisplayName("跨校拒绝：101 校管理员读/改 202 校策略 → 403 TENANT_MISMATCH，不触服务")
    void crossTenantPolicyAccessIsDenied() throws Exception {
        mvc.perform(get("/api/v2/admin/schools/202/access-policy").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TENANT_MISMATCH"));
        mvc.perform(put("/api/v2/admin/schools/202/access-policy")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"mode\":\"OFF\",\"expectedVersion\":1,\"reason\":\"越权尝试\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TENANT_MISMATCH"));
        verifyNoInteractions(profiles);
    }

    @Test
    @DisplayName("缺乐观锁版本的审核请求 400：与其带进领域必然 409，不如入口就拒")
    void approveWithoutVersionIsRejected() throws Exception {
        mvc.perform(post("/api/v2/admin/verifications/" + VERIFICATION.value() + "/approve")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"note\":\"缺版本\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(profiles);
    }
}
