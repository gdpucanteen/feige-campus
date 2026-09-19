package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.SettlementSubmission;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.SettlementCommandPort.Outcome;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.schedule.ScheduleApplicationService;

/**
 * 管理端订单强操作与课程导入的交付面行为：每条路由 happy path + 未认证 401 + 跨租户拒绝
 * （跨校订单在两套订单状态机里按 findByIdInTenant 谓词得到 404，不区分"不存在"与"别校的"）。
 */
@DisplayName("管理端订单强操作 / 课程导入")
class V2AdminOrderControllerTest {

    private static final PublicId ORDER_ID = PublicId.random();
    private static final PublicId APPROVAL_ID = PublicId.random();

    private TradeApplicationService trades;
    private ErrandApplicationService errands;
    private ScheduleApplicationService schedule;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        trades = mock(TradeApplicationService.class);
        errands = mock(ErrandApplicationService.class);
        schedule = mock(ScheduleApplicationService.class);
        mvc = V2AdminEndpointHarness.mvc(
                new V2AdminOrderController(trades, errands, schedule),
                V2AdminEndpointHarness.tenants());
    }

    private static SettlementSubmission submission(Outcome outcome) {
        SettlementCommand command = mock(SettlementCommand.class);
        return new SettlementSubmission(command, outcome);
    }

    @Test
    @DisplayName("POST /orders（SECONDHAND / FORCE_RELEASE_ESCROW）：走担保放款入口，回执 APPLIED")
    void releasesSecondhandEscrow() throws Exception {
        when(trades.releaseEscrow(any(), any())).thenReturn(submission(Outcome.ACCEPTED));

        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(orderJson("SECONDHAND", "FORCE_RELEASE_ESCROW", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receiptId").value(ORDER_ID.value()))
                .andExpect(jsonPath("$.action").value("FORCE_RELEASE_ESCROW"))
                .andExpect(jsonPath("$.state").value("APPLIED"))
                .andExpect(jsonPath("$.tenantId").value("101"));

        ArgumentCaptor<TradeApplicationService.ReleaseEscrow> command =
                ArgumentCaptor.forClass(TradeApplicationService.ReleaseEscrow.class);
        org.mockito.Mockito.verify(trades).releaseEscrow(command.capture(), any());
        org.assertj.core.api.Assertions.assertThat(command.getValue().tenantId())
                .isEqualTo(V2AdminEndpointHarness.TENANT_A);
        org.assertj.core.api.Assertions.assertThat(command.getValue().orderId()).isEqualTo(ORDER_ID);
    }

    @Test
    @DisplayName("POST /orders（SECONDHAND / FORCE_REFUND）：带金额与审批单走退款命令，资金侧拒绝时回执 REJECTED")
    void forceRefundsSecondhandOrder() throws Exception {
        when(trades.approveRefund(any(), any())).thenReturn(submission(Outcome.REJECTED));

        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(orderJson("SECONDHAND", "FORCE_REFUND", 5000L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("REJECTED"))
                .andExpect(jsonPath("$.message").value("结算命令 REJECTED"));
    }

    @Test
    @DisplayName("POST /orders（SECONDHAND / FORCE_CANCEL 与 CLOSE）：经同一状态机的强制迁移入口")
    void cancelsAndClosesSecondhandOrder() throws Exception {
        SecondhandOrder cancelled = mock(SecondhandOrder.class);
        when(cancelled.orderId()).thenReturn(ORDER_ID);
        when(cancelled.tenantId()).thenReturn(V2AdminEndpointHarness.TENANT_A);
        when(cancelled.orderState())
                .thenReturn(com.feige.v2.commerce.domain.trade.TradeOrderState.CANCELLED);
        when(cancelled.createdAt()).thenReturn(V2AdminEndpointHarness.T0);
        when(trades.cancel(any(), any())).thenReturn(cancelled);
        when(trades.close(any(), any())).thenReturn(cancelled);

        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(orderJson("SECONDHAND", "FORCE_CANCEL", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("CANCELLED"));
        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(orderJson("SECONDHAND", "CLOSE", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("APPLIED"));
    }

    @Test
    @DisplayName("POST /orders（ERRAND / FORCE_COMPLETE）：完成并投递骑手收入结算命令")
    void completesErrandOrder() throws Exception {
        ErrandApplicationService.CompletionResult result = new ErrandApplicationService.CompletionResult(
                errandOrder(), submission(Outcome.ACCEPTED));
        when(errands.complete(any(), any())).thenReturn(result);

        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(orderJson("ERRAND", "FORCE_COMPLETE", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("APPLIED"))
                .andExpect(jsonPath("$.message").value("结算命令 ACCEPTED"));
    }

    @Test
    @DisplayName("POST /orders（ERRAND / FORCE_RELEASE_ESCROW）：无独立放款用例 → 503 而不是绕过状态机")
    void errandEscrowReleaseRefusesHonestly() throws Exception {
        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(orderJson("ERRAND", "FORCE_RELEASE_ESCROW", null)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));
        verifyNoInteractions(errands);
    }

    @Test
    @DisplayName("POST /orders 缺审批单 → 409 ADMIN_ACTION_REQUIRES_APPROVAL（契约语义）")
    void orderActionWithoutApprovalIsRejected() throws Exception {
        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"orderId\":\"" + ORDER_ID.value()
                                + "\",\"bizType\":\"SECONDHAND\",\"action\":\"FORCE_COMPLETE\",\"reason\":\"缺审批\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ADMIN_ACTION_REQUIRES_APPROVAL"));
        verifyNoInteractions(trades);
    }

    @Test
    @DisplayName("POST /courses（JSON）：教务行解析进 importTerm，回执 202")
    void importsCourses() throws Exception {
        when(schedule.importTerm(any(), any())).thenReturn(new ScheduleApplicationService.ImportSummary(
                "2026S-2026-03-01", "2026S", 3, 1, 2, 20, 0, 4, false, false));

        mvc.perform(post("/api/v2/admin/courses")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"semesterCode\":\"2026S\",\"format\":\"JSON\",\"dryRun\":false,\"rows\":["
                                + "{\"courseCode\":\"CS101\",\"courseName\":\"数据结构\","
                                + "\"teacherName\":\"王老师\",\"department\":\"计算机学院\","
                                + "\"credit\":3.5,\"weekday\":1,\"startSlot\":1,\"endSlot\":2,"
                                + "\"weekParity\":\"ALL\",\"classroom\":\"A101\"}]}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.state").value("SUCCEEDED"))
                .andExpect(jsonPath("$.totalRows").value(4))
                .andExpect(jsonPath("$.importedRows").value(4));

        ArgumentCaptor<ScheduleApplicationService.TermImportCommand> command =
                ArgumentCaptor.forClass(ScheduleApplicationService.TermImportCommand.class);
        org.mockito.Mockito.verify(schedule).importTerm(any(), command.capture());
        org.assertj.core.api.Assertions.assertThat(command.getValue().rows()).hasSize(1);
        org.assertj.core.api.Assertions.assertThat(command.getValue().rows().get(0).courseCode()).isEqualTo("CS101");
    }

    @Test
    @DisplayName("未认证 401（TENANT_CONTEXT_MISSING），请求不进入 Controller")
    void unauthenticatedIsRejected() throws Exception {
        mvc.perform(post("/api/v2/admin/orders")
                        .contentType("application/json")
                        .content(orderJson("SECONDHAND", "CLOSE", null)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(trades);
    }

    @Test
    @DisplayName("跨租户拒绝：强制操作他校订单 → 状态机内 findByIdInTenant 谓词给出 404")
    void crossTenantOrderActionIsDenied() throws Exception {
        when(trades.releaseEscrow(any(), any()))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("二手订单不存在: " + ORDER_ID));

        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(orderJson("SECONDHAND", "FORCE_RELEASE_ESCROW", null)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    @DisplayName("学生角色 403：订单队列需要 SCHOOL_ADMIN/PLATFORM_ADMIN/FINANCE_OPERATOR")
    void studentRoleIsRejected() throws Exception {
        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content(orderJson("SECONDHAND", "CLOSE", null)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        verifyNoInteractions(trades);
    }

    private static String orderJson(String bizType, String action, Long amountMinor) {
        return "{\"orderId\":\"" + ORDER_ID.value() + "\",\"bizType\":\"" + bizType + "\",\"action\":\"" + action
                + "\",\"reason\":\"管理端强制操作\",\"approvalId\":\"" + APPROVAL_ID.value() + "\""
                + (amountMinor == null ? "" : ",\"amountMinor\":" + amountMinor) + "}";
    }

    private static ErrandOrder errandOrder() {
        ErrandOrder order = mock(ErrandOrder.class);
        when(order.orderId()).thenReturn(ORDER_ID);
        when(order.tenantId()).thenReturn(V2AdminEndpointHarness.TENANT_A);
        when(order.status()).thenReturn(new ErrandOrder.Status(ErrandOrderState.DELIVERED, PaymentState.PAID,
                SettlementState.NOT_SETTLED));
        return order;
    }
}
