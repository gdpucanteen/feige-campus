package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.ApprovalApplicationService;
import com.feige.v2.platform.operation.ApprovalDecision;
import com.feige.v2.platform.operation.ApprovalRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 审批中心交付面：申请/列表/详情/复核四条路由的角色闸、幂等头、入参收型与出参形状。
 *
 * <p>四眼原则、金额分级、CAS 消费由 {@code ApprovalApplicationServiceTest} 与
 * {@code ApprovalRequestTest} 钉住；本类只验证"HTTP 层有没有把事实原样交给应用层"。
 */
@DisplayName("管理端审批中心")
class V2AdminApprovalControllerTest {

    private static final Instant T0 = V2AdminEndpointHarness.T0;
    private static final PublicId TARGET = PublicId.random();

    private ApprovalApplicationService approvals;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        approvals = mock(ApprovalApplicationService.class);
        mvc = V2AdminEndpointHarness.mvc(new V2AdminApprovalController(approvals, mock(V2AdminErrandPreviewController.class),
                new com.feige.v2.web.config.V2ApprovalJson(tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build()),
                com.feige.v2.kernel.tx.UnitOfWork.passthrough()), V2AdminEndpointHarness.tenants());
    }

    @Test
    @DisplayName("POST /approvals：SCHOOL_ADMIN + 幂等头 → 201，动作/目标/金额原样进应用层")
    void createsApproval() throws Exception {
        ApprovalRequest request = ApprovalRequest.request(PublicId.random(), V2AdminEndpointHarness.TENANT_A,
                "FORCE_REFUND", "secondhand_order", TARGET, 150_000L, "CNY", "大额退款需双人复核",
                V2AdminEndpointHarness.ADMIN, "SCHOOL_ADMIN", T0);
        when(approvals.create(any(), any(), any(), any()))
                .thenReturn(new ApprovalApplicationService.ApprovalView(request, List.of()));

        mvc.perform(post("/api/v2/admin/approvals")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "approval-create-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"FORCE_REFUND\",\"targetType\":\"SECONDHAND_ORDER\","
                                + "\"targetId\":\"" + TARGET.value() + "\",\"amountMinor\":150000,"
                                + "\"currency\":\"CNY\",\"reason\":\"大额退款需双人复核\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("PENDING"))
                .andExpect(jsonPath("$.requiredApprovals").value(2))
                .andExpect(jsonPath("$.targetType").value("secondhand_order"))
                .andExpect(jsonPath("$.requestedBy").value(V2AdminEndpointHarness.ADMIN.value()));

        ArgumentCaptor<ApprovalApplicationService.CreateApprovalCommand> command =
                ArgumentCaptor.forClass(ApprovalApplicationService.CreateApprovalCommand.class);
        verify(approvals).create(any(), command.capture(), any(), any());
        assertThat(command.getValue().action()).isEqualTo("FORCE_REFUND");
        assertThat(command.getValue().targetType()).isEqualTo("secondhand_order");
        assertThat(command.getValue().amountMinor()).isEqualTo(150_000L);
    }

    @Test
    @DisplayName("POST /approvals 缺 Idempotency-Key → 400，应用层不被触碰")
    void createRequiresIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v2/admin/approvals")
                        .header("Authorization", "Bearer admin-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"FORCE_REFUND\",\"targetType\":\"SECONDHAND_ORDER\","
                                + "\"targetId\":\"" + TARGET.value() + "\",\"reason\":\"缺幂等头\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(approvals);
    }

    @Test
    @DisplayName("学生角色访问审批中心 → 403（与订单治理同一档 moneyOperator）")
    void studentCannotUseApprovalCenter() throws Exception {
        mvc.perform(get("/api/v2/admin/approvals")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(approvals);
    }

    @Test
    @DisplayName("GET /approvals：state/cursor/limit 透传，items 与 nextCursor 原样下发")
    void listsApprovals() throws Exception {
        ApprovalRequest request = ApprovalRequest.request(PublicId.random(), V2AdminEndpointHarness.TENANT_A,
                "ORDER_CLOSE", "secondhand_order", TARGET, null, null, "关闭未成交订单",
                V2AdminEndpointHarness.ADMIN, "SCHOOL_ADMIN", T0);
        when(approvals.page(any(), eq(ApprovalRequest.State.PENDING), any(), any(), any(), eq(20)))
                .thenReturn(new CursorPage<>(List.of(request), null, false));

        mvc.perform(get("/api/v2/admin/approvals")
                        .param("state", "PENDING")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(request.id().value()))
                .andExpect(jsonPath("$.items[0].action").value("ORDER_CLOSE"))
                .andExpect(jsonPath("$.items[0].requiredApprovals").value(1))
                .andExpect(jsonPath("$.hasMore").value(false));

        verify(approvals).page(any(), eq(ApprovalRequest.State.PENDING),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.isNull(), eq(20));
    }

    @Test
    @DisplayName("GET /approvals?state=乱码 → 400，不把非法状态读成全部")
    void rejectsUnknownStateFilter() throws Exception {
        mvc.perform(get("/api/v2/admin/approvals")
                        .param("state", "WHATEVER")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(approvals);
    }

    @Test
    @DisplayName("POST /approvals/{id}/decisions：APPROVE/REJECT 映射到领域枚举，回执含表决列表")
    void decidesApproval() throws Exception {
        PublicId approvalId = PublicId.random();
        PublicId reviewer = PublicId.random();
        ApprovalRequest approved = ApprovalRequest.request(approvalId, V2AdminEndpointHarness.TENANT_A,
                "FORCE_REFUND", "secondhand_order", TARGET, 50_000L, "CNY", "退款申请",
                V2AdminEndpointHarness.ADMIN, "SCHOOL_ADMIN", T0)
                .decide(ApprovalRequest.Decision.APPROVE, reviewer, T0);
        ApprovalDecision decision = ApprovalDecision.of(approvalId, V2AdminEndpointHarness.TENANT_A,
                V2AdminEndpointHarness.ADMIN, "SCHOOL_ADMIN", ApprovalRequest.Decision.APPROVE, "同意",
                T0);
        when(approvals.decide(any(), eq(approvalId), eq(ApprovalRequest.Decision.REJECT), eq("证据不足"),
                any(), any()))
                .thenReturn(new ApprovalApplicationService.ApprovalView(approved, List.of(decision)));

        mvc.perform(post("/api/v2/admin/approvals/" + approvalId.value() + "/decisions")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "approval-decide-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"REJECT\",\"comment\":\"证据不足\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("APPROVED"))
                .andExpect(jsonPath("$.decisions[0].decision").value("APPROVE"));
    }

    @Test
    @DisplayName("GET /approvals/{id}：不存在/别校 → 404（应用层的 RESOURCE_NOT_FOUND 原样透出）")
    void missingApprovalIs404() throws Exception {
        PublicId approvalId = PublicId.random();
        when(approvals.detail(any(), eq(approvalId)))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("审批单不存在或不属于当前学校"));

        mvc.perform(get("/api/v2/admin/approvals/" + approvalId.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    @DisplayName("GET /approvals/summary：只回未过期待复核存量；学生角色 403")
    void summaryReturnsPendingCount() throws Exception {
        when(approvals.pendingCount(any())).thenReturn(3L);

        mvc.perform(get("/api/v2/admin/approvals/summary")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingCount").value(3));

        mvc.perform(get("/api/v2/admin/approvals/summary")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("路径 id 非 UUIDv7 → 400，不拿非法串去查库")
    void rejectsMalformedId() throws Exception {
        mvc.perform(get("/api/v2/admin/approvals/not-a-uuid")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(approvals);
    }
}
