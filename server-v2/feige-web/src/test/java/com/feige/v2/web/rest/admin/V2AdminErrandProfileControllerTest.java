package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandApplicationService.ErrandUserProfile;
import com.feige.v2.commerce.application.ErrandApplicationService.RiderSummary;
import com.feige.v2.commerce.application.ErrandApplicationService.UserErrandStats;
import com.feige.v2.commerce.application.ErrandContactService;
import com.feige.v2.commerce.domain.errand.ErrandAutoCompletionBlockReason;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.ErrandRiskLevel;
import com.feige.v2.commerce.domain.errand.RiderProfile;
import com.feige.v2.commerce.domain.errand.RiderQualification;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.platform.operation.AdminAuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 用户跑腿档案投影（E09）交付面：理由门槛（缺失/超短/超长 400 且不落审计）、
 * 审计闭环（ERRAND_PROFILE_VIEW + targetType account + 理由原文）、非管理角色 403、
 * 计数与骑手切片的投影正确性（含"无档案行 → rider 缺席"）、租户谓词取自令牌。
 * 响应里只有脱敏号——真实号码字段在响应体任何位置都不出现。
 */
@DisplayName("用户跑腿档案投影：理由门槛 / 审计闭环 / 角色闸 / 投影正确性")
class V2AdminErrandProfileControllerTest {

    private static final PublicId USER_ID = PublicId.random();

    private ErrandApplicationService errands;
    private ErrandContactService contacts;
    private com.feige.v2.content.port.AuthorQueryPort authors;
    private V2AdminEndpointHarness.RecordingAudit audit;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        errands = mock(ErrandApplicationService.class);
        contacts = mock(ErrandContactService.class);
        authors = mock(com.feige.v2.content.port.AuthorQueryPort.class);
        audit = new V2AdminEndpointHarness.RecordingAudit();
        mvc = V2AdminEndpointHarness.mvc(
                new V2AdminErrandProfileController(errands, contacts, V2AdminEndpointHarness.adminAudit(audit),
                        authors),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    @DisplayName("reason 缺失/超短/超长一律 400：不读档案、不落审计")
    void rejectsMissingOrMalformedReason() throws Exception {
        mvc.perform(get("/api/v2/admin/users/{id}/errand-profile", USER_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v2/admin/users/{id}/errand-profile", USER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .param("reason", "查"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v2/admin/users/{id}/errand-profile", USER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .param("reason", "长".repeat(201)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(errands);
        verifyNoInteractions(contacts);
        assertThat(audit.appended).isEmpty();
    }

    @Test
    @DisplayName("投影正确：骑手切片/五项计数/最近订单行逐字同形；审计行带理由与 account 目标")
    void projectsProfileAndWritesAudit() throws Exception {
        when(errands.userProfile(V2AdminEndpointHarness.TENANT_A, USER_ID)).thenReturn(new ErrandUserProfile(
                USER_ID,
                new RiderSummary(RiderProfile.State.PENDING, RiderQualification.Level.BASIC, null),
                new UserErrandStats(3, 2, 2, 1, 1),
                List.of(recentOrder())));
        when(contacts.profileContact(V2AdminEndpointHarness.TENANT_A, USER_ID)).thenReturn(
                new ErrandContactService.ProfileContact("138****5678", true));
        when(authors.findAuthor(USER_ID)).thenReturn(Optional.of(new AuthorSnapshot(USER_ID, "出校门右拐",
                V2AdminEndpointHarness.TENANT_A, VerificationStatus.VERIFIED, false)));

        mvc.perform(get("/api/v2/admin/users/{id}/errand-profile", USER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .param("reason", "用户投诉需要核查该用户履约历史"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(USER_ID.value()))
                .andExpect(jsonPath("$.handle").value("出校门右拐"))
                .andExpect(jsonPath("$.tenantId").value(V2AdminEndpointHarness.TENANT_A))
                .andExpect(jsonPath("$.maskedPhone").value("138****5678"))
                .andExpect(jsonPath("$.phoneBound").value(true))
                .andExpect(jsonPath("$.rider.state").value("PENDING"))
                .andExpect(jsonPath("$.rider.qualificationLevel").value("BASIC"))
                .andExpect(jsonPath("$.errandStats.publishedCount").value(3))
                .andExpect(jsonPath("$.errandStats.riddenCount").value(2))
                .andExpect(jsonPath("$.errandStats.completedAsPublisher").value(2))
                .andExpect(jsonPath("$.errandStats.completedAsRider").value(1))
                .andExpect(jsonPath("$.errandStats.disputesOpened").value(1))
                .andExpect(jsonPath("$.recentOrders[0].id").value(orderId().value()))
                .andExpect(jsonPath("$.recentOrders[0].state").value("COMPLETED_MANUAL"))
                .andExpect(jsonPath("$.auditedAt").exists());

        ArgumentCaptor<Long> tenant = ArgumentCaptor.forClass(Long.class);
        verify(errands).userProfile(tenant.capture(), any(PublicId.class));
        assertThat(tenant.getValue()).as("租户谓词一律 actor.tenantId()").isEqualTo(
                V2AdminEndpointHarness.TENANT_A);
        assertThat(audit.appended).hasSize(1);
        var entry = audit.appended.get(0);
        assertThat(entry.action()).isEqualTo(
                AdminAuditService.SensitiveAction.ERRAND_PROFILE_VIEW.actionCode());
        assertThat(entry.targetType()).isEqualTo("account");
        assertThat(entry.targetId()).isEqualTo(USER_ID);
        assertThat(entry.reason()).isEqualTo("用户投诉需要核查该用户履约历史");
        assertThat(String.valueOf(entry.afterSummary())).as("审计摘要不携带手机号").doesNotContain("138");
    }

    @Test
    @DisplayName("无骑手档案行：rider 整格缺席（不伪造 NONE 行），计数照常投影")
    void omitsRiderSliceWhenNoProfileRow() throws Exception {
        when(errands.userProfile(anyLong(), any())).thenReturn(new ErrandUserProfile(USER_ID, null,
                new UserErrandStats(0, 0, 0, 0, 0), List.of()));
        when(contacts.profileContact(anyLong(), any())).thenReturn(
                new ErrandContactService.ProfileContact(null, false));

        mvc.perform(get("/api/v2/admin/users/{id}/errand-profile", USER_ID.value())
                        .header("Authorization", "Bearer admin-token")
                        .param("reason", "安全复核随机抽档"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rider").doesNotExist())
                .andExpect(jsonPath("$.phoneBound").value(false))
                .andExpect(jsonPath("$.maskedPhone").doesNotExist())
                .andExpect(jsonPath("$.recentOrders").isEmpty())
                .andExpect(jsonPath("$.errandStats.publishedCount").value(0));
    }

    @Test
    @DisplayName("全部路由：学生角色 403（管理端闸门），不触读用例、不落审计")
    void routesRequireAdminRole() throws Exception {
        mvc.perform(get("/api/v2/admin/users/{id}/errand-profile", USER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .param("reason", "越权尝试"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(errands);
        assertThat(audit.appended).isEmpty();
    }

    // ------------------------------------------------------------------ 夹具

    private static final PublicId ORDER = PublicId.random();

    private static PublicId orderId() {
        return ORDER;
    }

    /** 行事实替身：与 {@code V2AdminErrandControllerTest.rowOrder} 同款最小事实集。 */
    private static ErrandOrder recentOrder() {
        Map<String, Object> facts = new java.util.HashMap<>();
        facts.put("orderId", ORDER);
        facts.put("tenantId", V2AdminEndpointHarness.TENANT_A);
        facts.put("orderNo", "E20260301-0009");
        facts.put("orderState", ErrandOrderState.COMPLETED_MANUAL);
        facts.put("completion", null);
        facts.put("blockReason", ErrandAutoCompletionBlockReason.NONE);
        facts.put("riskLevel", ErrandRiskLevel.LOW);
        facts.put("dispute", ErrandOrder.Dispute.none());
        facts.put("autoCompleteDeadlineAt", null);
        facts.put("deliveredAt", V2AdminEndpointHarness.T0);
        facts.put("completedAt", V2AdminEndpointHarness.T0.plusSeconds(600));
        facts.put("publisherId", USER_ID);
        facts.put("riderId", PublicId.random());
        facts.put("fee", Money.ofCnyMinor(1_500L));
        facts.put("closeKind", null);
        facts.put("createdAt", V2AdminEndpointHarness.T0);
        facts.put("version", 9L);
        return mock(ErrandOrder.class, invocation -> {
            String accessor = invocation.getMethod().getName();
            return facts.containsKey(accessor) ? facts.get(accessor)
                    : org.mockito.Mockito.RETURNS_DEFAULTS.answer(invocation);
        });
    }
}
