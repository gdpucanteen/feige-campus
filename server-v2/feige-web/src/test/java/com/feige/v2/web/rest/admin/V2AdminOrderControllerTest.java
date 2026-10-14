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
 *
 * <p>审计网关用真 {@code AdminAuditService} + 记录型替身：每条强操作必须留下**恰好一行**
 * {@code operation_audit}，且其 id 原样回填进回执的 {@code auditLogId}（契约必填字段）。
 */
@DisplayName("管理端订单强操作 / 课程导入")
class V2AdminOrderControllerTest {

    private static final PublicId ORDER_ID = PublicId.random();
    private static final PublicId APPROVAL_ID = PublicId.random();

    private TradeApplicationService trades;
    private ErrandApplicationService errands;
    private ScheduleApplicationService schedule;
    private V2AdminEndpointHarness.RecordingAudit audit;
    private V2AdminEndpointHarness.RecordingDenials denials;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        trades = mock(TradeApplicationService.class);
        errands = mock(ErrandApplicationService.class);
        schedule = mock(ScheduleApplicationService.class);
        audit = new V2AdminEndpointHarness.RecordingAudit();
        denials = new V2AdminEndpointHarness.RecordingDenials();
        mvc = V2AdminEndpointHarness.mvc(
                new V2AdminOrderController(trades, errands, schedule, V2AdminEndpointHarness.adminAudit(audit),
                        denials, com.feige.v2.kernel.time.TimeProvider.fixed(V2AdminEndpointHarness.T0)),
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
                .andExpect(jsonPath("$.occurredAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.tenantId").value("101"));

        ArgumentCaptor<TradeApplicationService.ReleaseEscrow> command =
                ArgumentCaptor.forClass(TradeApplicationService.ReleaseEscrow.class);
        org.mockito.Mockito.verify(trades).releaseEscrow(command.capture(), any());
        org.assertj.core.api.Assertions.assertThat(command.getValue().tenantId())
                .isEqualTo(V2AdminEndpointHarness.TENANT_A);
        org.assertj.core.api.Assertions.assertThat(command.getValue().orderId()).isEqualTo(ORDER_ID);

        var entry = onlyAuditRow();
        org.assertj.core.api.Assertions.assertThat(entry.action()).isEqualTo("ESCROW_RELEASE");
        org.assertj.core.api.Assertions.assertThat(entry.targetType()).isEqualTo("secondhand_order");
        org.assertj.core.api.Assertions.assertThat(entry.targetId()).isEqualTo(ORDER_ID);
        org.assertj.core.api.Assertions.assertThat(entry.approvalRef()).isEqualTo(APPROVAL_ID.value());
        org.assertj.core.api.Assertions.assertThat(entry.reason()).isEqualTo("管理端强制操作");
        org.assertj.core.api.Assertions.assertThat(entry.afterSummary()).isEqualTo("settlement=ACCEPTED");
        org.assertj.core.api.Assertions.assertThat(entry.ipPrefix())
                .as("完整来源 IP 属 PII，入表的只能是 /24 前缀")
                .isEqualTo("127.0.0.0/24");
        org.assertj.core.api.Assertions.assertThat(entry.tenantId()).isEqualTo(V2AdminEndpointHarness.TENANT_A);
    }

    @Test
    @DisplayName("回执的 auditLogId 就是刚落的那行审计：客户端据此可回查 /admin/audit-logs")
    void receiptCarriesTheAuditEntryId() throws Exception {
        when(trades.releaseEscrow(any(), any())).thenReturn(submission(Outcome.ACCEPTED));

        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(orderJson("SECONDHAND", "FORCE_RELEASE_ESCROW", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.auditLogId").value(onlyAuditRow().id().value()));
    }

    @Test
    @DisplayName("结算命令重放（NO_OP）也要留审计行：重放是一次真实的按钮操作，只是不产生第二份资金事实")
    void duplicateSettlementStillLeavesOneAuditRow() throws Exception {
        when(trades.approveRefund(any(), any())).thenReturn(submission(Outcome.DUPLICATE));

        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(orderJson("SECONDHAND", "FORCE_REFUND", 5000L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("NO_OP"))
                .andExpect(jsonPath("$.auditLogId").exists());

        var entry = onlyAuditRow();
        org.assertj.core.api.Assertions.assertThat(entry.action()).isEqualTo("FORCE_REFUND");
        org.assertj.core.api.Assertions.assertThat(entry.afterSummary())
                .as("业务结局写进摘要，审计查询才能把\"投递成功\"和\"幂等重放\"分开")
                .isEqualTo("settlement=DUPLICATE");
    }

    @Test
    @DisplayName("二手 FORCE_COMPLETE/CANCEL/CLOSE 与跑腿强操作各自落到自己的动作码与表名")
    void eachOverrideHasItsOwnActionCodeAndTarget() throws Exception {
        SecondhandOrder order = mock(SecondhandOrder.class);
        when(order.orderState()).thenReturn(com.feige.v2.commerce.domain.trade.TradeOrderState.COMPLETED);
        when(trades.confirmReceipt(any(), any())).thenReturn(order);
        mvc.perform(post("/api/v2/admin/orders")
                .header("Authorization", "Bearer admin-token")
                .contentType("application/json")
                .content(orderJson("SECONDHAND", "FORCE_COMPLETE", null))).andExpect(status().isOk());
        org.assertj.core.api.Assertions.assertThat(onlyAuditRow().action())
                .isEqualTo("ORDER_FORCE_COMPLETE");

        audit.appended.clear();
        // 先造好替身再打桩：在 when(...) 与 thenReturn(...) 之间调用会打桩的工厂方法，
        // 会把外层桩顶成 UnfinishedStubbing（台账 §13.4.3 踩过的那一颗）。
        ErrandOrder delivery = errandOrder();
        when(errands.cancel(any(), any())).thenReturn(delivery);
        mvc.perform(post("/api/v2/admin/orders")
                .header("Authorization", "Bearer admin-token")
                .contentType("application/json")
                .content(orderJson("ERRAND", "FORCE_CANCEL", null))).andExpect(status().isOk());
        var cancelled = onlyAuditRow();
        org.assertj.core.api.Assertions.assertThat(cancelled.action()).isEqualTo("ORDER_FORCE_CANCEL");
        org.assertj.core.api.Assertions.assertThat(cancelled.targetType()).isEqualTo("errand_order");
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
    @DisplayName("POST /orders（ERRAND / FORCE_COMPLETE）：管理员人工完结并投递骑手收入结算命令")
    void completesErrandOrder() throws Exception {
        ErrandApplicationService.CompletionResult result = new ErrandApplicationService.CompletionResult(
                errandOrder(), submission(Outcome.ACCEPTED));
        when(errands.adminComplete(any(), any())).thenReturn(result);

        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(orderJson("ERRAND", "FORCE_COMPLETE", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("APPLIED"))
                .andExpect(jsonPath("$.message").value("结算命令 ACCEPTED"));

        ArgumentCaptor<ErrandApplicationService.AdminComplete> command =
                ArgumentCaptor.forClass(ErrandApplicationService.AdminComplete.class);
        org.mockito.Mockito.verify(errands).adminComplete(command.capture(), any());
        org.assertj.core.api.Assertions.assertThat(command.getValue().tenantId())
                .isEqualTo(V2AdminEndpointHarness.TENANT_A);
        org.assertj.core.api.Assertions.assertThat(command.getValue().orderId()).isEqualTo(ORDER_ID);
        org.assertj.core.api.Assertions.assertThat(command.getValue().capabilityOk()).isTrue();
    }

    @Test
    @DisplayName("POST /orders（ERRAND / FORCE_RELEASE_ESCROW）：重投骑手收益结算命令，回执 APPLIED + 审计行")
    void releasesErrandEarning() throws Exception {
        when(errands.releaseEarning(any(), any())).thenReturn(submission(Outcome.ACCEPTED));

        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(orderJson("ERRAND", "FORCE_RELEASE_ESCROW", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("APPLIED"))
                .andExpect(jsonPath("$.message").value("结算命令 ACCEPTED"));

        ArgumentCaptor<ErrandApplicationService.ReleaseEarning> command =
                ArgumentCaptor.forClass(ErrandApplicationService.ReleaseEarning.class);
        org.mockito.Mockito.verify(errands).releaseEarning(command.capture(), any());
        org.assertj.core.api.Assertions.assertThat(command.getValue().tenantId())
                .isEqualTo(V2AdminEndpointHarness.TENANT_A);
        org.assertj.core.api.Assertions.assertThat(command.getValue().orderId()).isEqualTo(ORDER_ID);

        var entry = onlyAuditRow();
        org.assertj.core.api.Assertions.assertThat(entry.action()).isEqualTo("ESCROW_RELEASE");
        org.assertj.core.api.Assertions.assertThat(entry.targetType()).isEqualTo("errand_order");
        org.assertj.core.api.Assertions.assertThat(entry.approvalRef()).isEqualTo(APPROVAL_ID.value());
    }

    @Test
    @DisplayName("POST /orders（ERRAND / FORCE_RELEASE_ESCROW）：重复放款回 NO_OP，同样落恰好一行审计")
    void duplicateErrandReleaseIsNoOpWithAudit() throws Exception {
        when(errands.releaseEarning(any(), any())).thenReturn(submission(Outcome.DUPLICATE));

        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(orderJson("ERRAND", "FORCE_RELEASE_ESCROW", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("NO_OP"))
                .andExpect(jsonPath("$.auditLogId").exists());

        var entry = onlyAuditRow();
        org.assertj.core.api.Assertions.assertThat(entry.afterSummary()).isEqualTo("settlement=DUPLICATE");
    }

    @Test
    @DisplayName("POST /orders（ERRAND / FORCE_RELEASE_ESCROW）：未完成订单 409，且拒绝留一行 DENIED 审计")
    void errandReleaseOnUncompletedOrderIsDenied() throws Exception {
        when(errands.releaseEarning(any(), any()))
                .thenThrow(ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of(
                        "跑腿订单未完成，没有可放款的担保收益: DELIVERED（强制完成请使用 FORCE_COMPLETE）"));

        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(orderJson("ERRAND", "FORCE_RELEASE_ESCROW", null)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONTENT_STATE_TRANSITION_DENIED"));
        org.assertj.core.api.Assertions.assertThat(audit.appended)
                .as("动作没有执行，就没有 ALLOWED 收据行")
                .isEmpty();
        // P3-32：拒绝也要留痕——"反复尝试放款被拒"是比撞无权接口更强的滥用信号。
        org.assertj.core.api.Assertions.assertThat(denials.denied()).hasSize(1);
        var denied = (com.feige.v2.identity.port.AuditTrailPort.AuditFact) denials.denied().get(0);
        org.assertj.core.api.Assertions.assertThat(denied.action()).isEqualTo("ESCROW_RELEASE");
        org.assertj.core.api.Assertions.assertThat(denied.targetType()).isEqualTo("errand_order");
        org.assertj.core.api.Assertions.assertThat(denied.targetId()).isEqualTo(ORDER_ID.value());
        org.assertj.core.api.Assertions.assertThat(denied.outcome())
                .isEqualTo(com.feige.v2.identity.port.AuditTrailPort.Outcome.DENIED);
    }

    @Test
    @DisplayName("POST /orders 缺审批单 → 409 ADMIN_ACTION_REQUIRES_APPROVAL，订单未动但拒绝留痕")
    void orderActionWithoutApprovalIsRejected() throws Exception {
        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"orderId\":\"" + ORDER_ID.value()
                                + "\",\"bizType\":\"SECONDHAND\",\"action\":\"FORCE_COMPLETE\",\"reason\":\"缺审批\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ADMIN_ACTION_REQUIRES_APPROVAL"));
        verifyNoInteractions(trades);
        org.assertj.core.api.Assertions.assertThat(audit.appended)
                .as("审批闸在动作之前：订单没动，也就没有 ALLOWED 收据行")
                .isEmpty();
        // P3-32：审批缺失同样是一次"被拒绝的强操作尝试"，落 DENIED 而不是无声无息。
        org.assertj.core.api.Assertions.assertThat(denials.denied()).hasSize(1);
        org.assertj.core.api.Assertions.assertThat(((com.feige.v2.identity.port.AuditTrailPort.AuditFact)
                denials.denied().get(0)).action()).isEqualTo("ORDER_FORCE_COMPLETE");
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
        org.assertj.core.api.Assertions.assertThat(audit.appended)
                .as("别校订单根本没被改动，审计里也不许出现这条动作")
                .isEmpty();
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

    /** 恰好一行审计：多写=一次点击记成两次动作，少写=强操作无人可查，两种都判红。 */
    private com.feige.v2.platform.port.OperationAuditGateway.OperationAuditEntry onlyAuditRow() {
        org.assertj.core.api.Assertions.assertThat(audit.appended)
                .as("每条成功的强操作必须留下恰好一行 operation_audit")
                .hasSize(1);
        return audit.appended.get(0);
    }

    private static ErrandOrder errandOrder() {
        ErrandOrder order = mock(ErrandOrder.class);
        when(order.orderId()).thenReturn(ORDER_ID);
        when(order.tenantId()).thenReturn(V2AdminEndpointHarness.TENANT_A);
        when(order.status()).thenReturn(new ErrandOrder.Status(
                ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION, PaymentState.PAID,
                SettlementState.NOT_SETTLED));
        return order;
    }
}
