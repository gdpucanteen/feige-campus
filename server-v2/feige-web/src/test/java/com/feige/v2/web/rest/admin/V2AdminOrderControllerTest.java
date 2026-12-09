package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.SecondhandCampaignSubsidyService;
import com.feige.v2.commerce.port.SecondhandCampaignSubsidyRepository.OrderSummary;
import com.feige.v2.commerce.application.SettlementSubmission;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import java.util.List;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.port.SettlementCommandPort.Outcome;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.schedule.ScheduleApplicationService;
import com.feige.v2.platform.operation.ApprovalApplicationService;
import com.feige.v2.social.application.DirectMessageApplicationService;
import com.feige.v2.social.domain.Conversation;
import com.feige.v2.social.port.DirectMessageAdminReadPort;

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
    private static final PublicId CASE_ID = PublicId.random();
    /** 免审批执行时写进迁移记录与审计的审批引用：前缀 + 本次管理员的账号 ID。 */
    private static final String SELF_REF =
            AdminOrderActions.SELF_APPROVED_PREFIX + V2AdminEndpointHarness.ADMIN.value();

    private TradeApplicationService trades;
    private final SecondhandCampaignSubsidyService subsidies = mock(SecondhandCampaignSubsidyService.class);
    private ErrandApplicationService errands;
    private ScheduleApplicationService schedule;
    private DirectMessageApplicationService directMessages;
    private DirectMessageAdminReadPort directMessageAdminRead;
    private V2AdminEndpointHarness.RecordingAudit audit;
    private V2AdminEndpointHarness.RecordingDenials denials;
    private ApprovalApplicationService approvals;
    private com.feige.v2.identity.application.AdminMfaService adminMfa;
    /** 进入工作单元的次数：免审批的强操作也必须跑在事务边界里（领域写与审计行同提交同回滚）。 */
    private int[] transactions;
    private MockMvc mvc;

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder post(String path,Object... variables) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path,variables)
                .header("Idempotency-Key","controller-"+java.util.UUID.randomUUID());
    }

    @BeforeEach
    void setUp() {
        trades = mock(TradeApplicationService.class);
        errands = mock(ErrandApplicationService.class);
        schedule = mock(ScheduleApplicationService.class);
        directMessages = mock(DirectMessageApplicationService.class);
        directMessageAdminRead = mock(DirectMessageAdminReadPort.class);
        audit = new V2AdminEndpointHarness.RecordingAudit();
        denials = new V2AdminEndpointHarness.RecordingDenials();
        // 审批校验本身由 ApprovalApplicationServiceTest / JooqApprovalRepositoryTest 钉住；
        // 本类只关心"控制器把 action/target/amount 三格交给审批层，并在它放行后执行领域动作"。
        approvals = mock(ApprovalApplicationService.class);
        doAnswer(invocation -> ((java.util.function.Supplier<?>) invocation.getArgument(3)).get())
                .when(approvals).execute(any(), any(), any(), any());
        doAnswer(invocation -> ((java.util.function.Supplier<?>) invocation.getArgument(5)).get())
                .when(approvals).executeBound(any(),any(),any(),any(),any(),any(),any(),any());
        // P1-05：二次因子门禁由 AdminMfaService 自己的用例钉住；控制器测试只验证它被调用且不阻断。
        adminMfa = mock(com.feige.v2.identity.application.AdminMfaService.class);
        // 记录型工作单元：直通执行，但数清"进来了几次"——审批层的替身自己放行不经过它，
        // 所以这个计数只反映免审批路径有没有自己包事务。
        transactions = new int[1];
        com.feige.v2.kernel.tx.UnitOfWork unitOfWork = new com.feige.v2.kernel.tx.UnitOfWork() {
            @Override
            public <T> T inTransaction(java.util.function.Supplier<T> action) {
                transactions[0] += 1;
                return action.get();
            }
        };
        mvc = V2AdminEndpointHarness.mvc(
                new V2AdminOrderController(trades, errands, schedule, directMessages, directMessageAdminRead,
                        V2AdminEndpointHarness.adminAudit(audit),
                        denials, approvals, adminMfa,
                        com.feige.v2.kernel.time.TimeProvider.fixed(V2AdminEndpointHarness.T0), unitOfWork,
                        V2AdminEndpointHarness.funds(approvals, adminMfa, denials), subsidies),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    void sourceFundedRiderCompensationRequiresCancelAuthorityAndDisallowsClose() {
        var order = mock(ErrandOrder.class);
        when(order.paymentState()).thenReturn(com.feige.v2.commerce.domain.support.PaymentState.UNPAID);
        when(order.compensatesRiderOnCancel()).thenReturn(true);
        org.assertj.core.api.Assertions.assertThat(ErrandFundsGuard.permissionFor(
                com.feige.v2.platform.operation.AdminAuditService.SensitiveAction.ORDER_FORCE_CANCEL,
                order)).isEqualTo("errand.funds.cancel");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> ErrandFundsGuard.permissionFor(
                com.feige.v2.platform.operation.AdminAuditService.SensitiveAction.ORDER_CLOSE, order))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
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
    @DisplayName("P1-05：订单强操作先过 MFA 二次因子（ORDER_FUNDS_ACTION，验证码取 X-MFA-Code 头）")
    void orderActionRequiresSecondFactor() throws Exception {
        when(trades.releaseEscrow(any(), any())).thenReturn(submission(Outcome.ACCEPTED));

        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .header("X-MFA-Code", "123456")
                        .contentType("application/json")
                        .content(orderJson("SECONDHAND", "FORCE_RELEASE_ESCROW", null)))
                .andExpect(status().isOk());

        org.mockito.Mockito.verify(adminMfa).requireSecondFactor(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(com.feige.v2.identity.domain.HighRiskAction.ORDER_FUNDS_ACTION),
                org.mockito.ArgumentMatchers.eq("123456"));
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
    @DisplayName("分级（2026-11-27）：关闭订单不动钱，不带审批单凭理由直接执行——不过二次因子、不走审批")
    void closeWithoutApprovalRunsOnReasonAlone() throws Exception {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        SecondhandOrder closed = secondhandOrder(buyer, seller);
        when(closed.orderState()).thenReturn(com.feige.v2.commerce.domain.trade.TradeOrderState.CLOSED);
        when(trades.close(any(), any())).thenReturn(closed);

        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(noApprovalJson("CLOSE")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("APPLIED"));

        ArgumentCaptor<TradeApplicationService.CloseOrder> command =
                ArgumentCaptor.forClass(TradeApplicationService.CloseOrder.class);
        org.mockito.Mockito.verify(trades).close(command.capture(), any());
        org.assertj.core.api.Assertions.assertThat(command.getValue().approvalRef()).isEqualTo(SELF_REF);
        org.mockito.Mockito.verify(adminMfa, org.mockito.Mockito.never())
                .requireSecondFactor(any(), any(), any(), any());
        // 没交到审批层，但成功照常落恰好一行审计，审批引用如实写 self: 而不是伪造一个审批单号
        verifyNoInteractions(approvals);
        org.assertj.core.api.Assertions.assertThat(onlyAuditRow().approvalRef()).isEqualTo(SELF_REF);
        org.assertj.core.api.Assertions.assertThat(denials.denied()).isEmpty();
    }

    @Test
    @DisplayName("免审批不等于免事务：不动钱的动作也在同一工作单元里执行——领域写与审计行同提交同回滚")
    void approvalFreeActionStillRunsInsideAUnitOfWork() throws Exception {
        SecondhandOrder closed = secondhandOrder(PublicId.random(), PublicId.random());
        when(closed.orderState()).thenReturn(com.feige.v2.commerce.domain.trade.TradeOrderState.CLOSED);
        when(trades.close(any(), any())).thenReturn(closed);

        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(noApprovalJson("CLOSE")))
                .andExpect(status().isOk());

        org.assertj.core.api.Assertions.assertThat(transactions[0])
                .as("免审批路径绕开了审批层提供的事务，必须自己包一层工作单元：否则审计写失败时订单状态已经改了").isEqualTo(1);

        // 对照：带审批单的路径由审批层提供事务，不经过这层——计数不增加
        when(trades.releaseEscrow(any(), any())).thenReturn(submission(Outcome.ACCEPTED));
        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(orderJson("SECONDHAND", "FORCE_RELEASE_ESCROW", null)))
                .andExpect(status().isOk());
        org.assertj.core.api.Assertions.assertThat(transactions[0])
                .as("带审批单的路径不在审批层的事务之外再包一层").isEqualTo(1);
    }

    @Test
    @DisplayName("分级：已付款订单的强制取消会派生退款，属动钱——不带审批单 409，订单未动、拒绝留痕")
    void cancellingPaidOrderStillNeedsApproval() throws Exception {
        SecondhandOrder paid = secondhandOrder(PublicId.random(), PublicId.random());
        when(paid.cancelsIntoRefund()).thenReturn(true);
        when(trades.findForActor(any(), eq(ORDER_ID))).thenReturn(paid);

        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(noApprovalJson("FORCE_CANCEL")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ADMIN_ACTION_REQUIRES_APPROVAL"));

        org.mockito.Mockito.verify(trades, org.mockito.Mockito.never()).cancel(any(), any());
        org.assertj.core.api.Assertions.assertThat(audit.appended).isEmpty();
        org.assertj.core.api.Assertions.assertThat(denials.denied()).hasSize(1);
    }

    @Test
    @DisplayName("分级：未付款订单的强制取消只是释放库存——不带审批单直接执行，不触发退款")
    void cancellingUnpaidOrderNeedsNoApproval() throws Exception {
        SecondhandOrder unpaid = secondhandOrder(PublicId.random(), PublicId.random());
        when(unpaid.cancelsIntoRefund()).thenReturn(false);
        when(unpaid.orderState()).thenReturn(com.feige.v2.commerce.domain.trade.TradeOrderState.CANCELLED);
        when(trades.findForActor(any(), eq(ORDER_ID))).thenReturn(unpaid);
        when(trades.cancel(any(), any())).thenReturn(unpaid);

        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(noApprovalJson("FORCE_CANCEL")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("APPLIED"));

        ArgumentCaptor<TradeApplicationService.CancelOrder> command =
                ArgumentCaptor.forClass(TradeApplicationService.CancelOrder.class);
        org.mockito.Mockito.verify(trades).cancel(command.capture(), any());
        org.assertj.core.api.Assertions.assertThat(command.getValue().approvalRef()).isEqualTo(SELF_REF);
        org.mockito.Mockito.verify(adminMfa, org.mockito.Mockito.never())
                .requireSecondFactor(any(), any(), any(), any());
        verifyNoInteractions(approvals);
        org.assertj.core.api.Assertions.assertThat(denials.denied()).isEmpty();
    }

    @Test
    @DisplayName("分级：不动钱的裁决（继续履行）与它的执行不带审批单可直接做")
    void nonRefundArbitrationNeedsNoApproval() throws Exception {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        SecondhandOrder shipped = secondhandOrder(buyer, seller);
        when(shipped.orderState()).thenReturn(com.feige.v2.commerce.domain.trade.TradeOrderState.SHIPPED);
        when(trades.ruleArbitration(any(), any())).thenReturn(shipped);

        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(arbitrationNoApprovalJson("RULE_ARBITRATION", "CONTINUE_PERFORMANCE")))
                .andExpect(status().isOk());
        ArgumentCaptor<TradeApplicationService.RuleArbitration> rule =
                ArgumentCaptor.forClass(TradeApplicationService.RuleArbitration.class);
        org.mockito.Mockito.verify(trades).ruleArbitration(rule.capture(), any());
        org.assertj.core.api.Assertions.assertThat(rule.getValue().ruling())
                .isEqualTo(com.feige.v2.commerce.domain.support.ArbitrationCase.Ruling.CONTINUE_PERFORMANCE);
        org.assertj.core.api.Assertions.assertThat(rule.getValue().approvalRef()).isEqualTo(SELF_REF);

        // 执行它：案件已裁决为继续履行，执行同样不动钱
        com.feige.v2.commerce.domain.support.ArbitrationCase ruledCase =
                new com.feige.v2.commerce.domain.support.ArbitrationCase(CASE_ID, buyer, seller,
                        "商品与描述不符",
                        com.feige.v2.commerce.domain.support.ArbitrationCase.State.RULED,
                        com.feige.v2.commerce.domain.support.ArbitrationCase.Ruling.CONTINUE_PERFORMANCE, null,
                        V2AdminEndpointHarness.T0, V2AdminEndpointHarness.T0.plusSeconds(3_600),
                        V2AdminEndpointHarness.T0, V2AdminEndpointHarness.ADMIN, APPROVAL_ID.value(),
                        List.of(), 1L);
        when(shipped.arbitrations()).thenReturn(List.of(ruledCase));
        // 订单是替身：按案号取案件的方法也要点名打桩，否则它回"查不到"——
        // 而查不到案件时分级口径保守地按动钱处理（要走审批），那正是下面这条用例要绕开的前提
        when(shipped.arbitration(eq(CASE_ID))).thenReturn(Optional.of(ruledCase));
        when(trades.findForActor(any(), eq(ORDER_ID))).thenReturn(shipped);
        when(trades.executeArbitration(any(), any())).thenReturn(Optional.empty());

        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(arbitrationNoApprovalJson("EXECUTE_ARBITRATION", "CONTINUE_PERFORMANCE")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("APPLIED"));

        org.mockito.Mockito.verify(trades).executeArbitration(any(), any());
        org.mockito.Mockito.verify(adminMfa, org.mockito.Mockito.never())
                .requireSecondFactor(any(), any(), any(), any());
        verifyNoInteractions(approvals);
        // 裁决一次、执行一次：两步各落恰好一行审计
        org.assertj.core.api.Assertions.assertThat(audit.appended).hasSize(2);
        org.assertj.core.api.Assertions.assertThat(denials.denied()).isEmpty();
    }

    @Test
    @DisplayName("分级：退款类裁决动钱——不带审批单 409，案子没动、拒绝留痕")
    void refundArbitrationStillNeedsApproval() throws Exception {
        mvc.perform(post("/api/v2/admin/orders")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(arbitrationNoApprovalJson("RULE_ARBITRATION", "REFUND_FULL")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ADMIN_ACTION_REQUIRES_APPROVAL"));

        org.mockito.Mockito.verify(trades, org.mockito.Mockito.never()).ruleArbitration(any(), any());
        verifyNoInteractions(approvals);
        org.assertj.core.api.Assertions.assertThat(denials.denied()).hasSize(1);
    }

    @Test
    @DisplayName("GET /orders/{id}：处置全貌——交付方式/自取点/仲裁案卷与举证/可退余额/关联跑腿单逐项下发")
    void readsOrderDetailWithHandlingFacts() throws Exception {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId caseId = PublicId.random();
        PublicId evidenceId = PublicId.random();
        PublicId mediaId = PublicId.random();
        com.feige.v2.commerce.domain.support.OrderTimeoutPolicy timeouts =
                new com.feige.v2.commerce.domain.support.OrderTimeoutPolicy(java.time.Duration.ofHours(1),
                        java.time.Duration.ofHours(2), java.time.Duration.ofDays(3), java.time.Duration.ofHours(4),
                        java.time.Duration.ofDays(7), java.time.Duration.ofDays(3), java.time.Duration.ofHours(2),
                        java.time.Duration.ofHours(4));
        // 走真实领域方法造单：锁定库存 → 已付款 → 当面交付 → 买家申请客服介入并上传一张举证
        SecondhandOrder order = SecondhandOrder.open(new SecondhandOrder.NewOrder(ORDER_ID,
                V2AdminEndpointHarness.TENANT_A, "NO-DETAIL-2", PublicId.random(), seller, buyer,
                "九成新机械键盘", Money.ofCnyMinor(10_000L), V2AdminEndpointHarness.T0, "三食堂门口", "尽快面交"));
        order = order.reserve(order.orderState(), order.version(), V2AdminEndpointHarness.T0);
        com.feige.v2.commerce.domain.support.Supervision channel =
                com.feige.v2.commerce.domain.support.Supervision.bySystem(PublicId.random(),
                        "payment.succeeded:test", "evt-detail-2", V2AdminEndpointHarness.T0);
        order = order.confirmPayment(new SecondhandOrder.PaymentConfirmation(PublicId.random(),
                Money.ofCnyMinor(10_000L), PublicId.random(), PublicId.random(), V2AdminEndpointHarness.T0),
                channel, order.orderState(), order.version());
        com.feige.v2.commerce.domain.support.Supervision sellerShip =
                new com.feige.v2.commerce.domain.support.Supervision(seller, ActorRole.STUDENT, "当面交付", null,
                        V2AdminEndpointHarness.T0);
        order = order.markShipped(new SecondhandOrder.ShipmentProof("IN_PERSON", null, "带上学生证",
                V2AdminEndpointHarness.T0), sellerShip, order.orderState(), order.version());
        com.feige.v2.commerce.domain.support.Supervision buyerAct =
                new com.feige.v2.commerce.domain.support.Supervision(buyer, ActorRole.STUDENT, "申请客服介入", null,
                        V2AdminEndpointHarness.T0);
        order = order.openArbitration(new SecondhandOrder.ArbitrationFiling(caseId, buyer, seller,
                "商品与描述不符", V2AdminEndpointHarness.T0), buyerAct, timeouts, order.orderState(), order.version());
        order = order.submitArbitrationEvidence(caseId,
                new com.feige.v2.commerce.domain.support.ArbitrationCase.Evidence(evidenceId, buyer,
                        mediaId.value(), "开箱即破损", V2AdminEndpointHarness.T0, false),
                buyerAct, order.orderState(), order.version());

        when(trades.findForActor(any(), eq(ORDER_ID))).thenReturn(order);
        when(trades.orderTimeline(any(), eq(ORDER_ID))).thenReturn(List.of());
        when(trades.feeSnapshot(org.mockito.ArgumentMatchers.anyLong(), eq(ORDER_ID)))
                .thenReturn(Optional.empty());
        when(trades.payoutHoldUntilOf(org.mockito.ArgumentMatchers.anyLong(), any())).thenReturn(java.util.Map.of());
        when(errands.sourceLink(org.mockito.ArgumentMatchers.anyLong(), any(), any())).thenReturn(Optional.of(
                new ErrandApplicationService.ErrandSourceLink("E-2026-03-0001",
                        ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION.name(), V2AdminEndpointHarness.T0, true)));
        when(subsidies.orderSummary(V2AdminEndpointHarness.TENANT_A, ORDER_ID)).thenReturn(Optional.of(
                new OrderSummary("winter-books", Money.ofCnyMinor(600), Money.ofCnyMinor(1000),
                        Money.ofCnyMinor(400), Money.ofCnyMinor(250), Money.ofCnyMinor(150))));

        mvc.perform(get("/api/v2/admin/orders/" + ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderState").value("SHIPPED"))
                .andExpect(jsonPath("$.deliveryMode").value("IN_PERSON"))
                .andExpect(jsonPath("$.pickupAddress").value("三食堂门口"))
                .andExpect(jsonPath("$.campaignSubsidy.campaignKey").value("winter-books"))
                .andExpect(jsonPath("$.campaignSubsidy.netConsumedMinor").value(600))
                .andExpect(jsonPath("$.campaignSubsidy.sellerDisbursedMinor").value(1000))
                .andExpect(jsonPath("$.campaignSubsidy.refundReversedMinor").value(400))
                .andExpect(jsonPath("$.campaignSubsidy.pendingRestorationMinor").value(250))
                .andExpect(jsonPath("$.campaignSubsidy.restoredMinor").value(150))
                .andExpect(jsonPath("$.shipNote").value("带上学生证"))
                .andExpect(jsonPath("$.arbitrationCaseId").value(caseId.value()))
                .andExpect(jsonPath("$.refundableMinor").value(10_000))
                .andExpect(jsonPath("$.pendingRefundAmountMinor").doesNotExist())
                .andExpect(jsonPath("$.arbitrations[0].caseId").value(caseId.value()))
                .andExpect(jsonPath("$.arbitrations[0].claim").value("商品与描述不符"))
                .andExpect(jsonPath("$.arbitrations[0].state").value("FILED"))
                .andExpect(jsonPath("$.arbitrations[0].ruling").doesNotExist())
                .andExpect(jsonPath("$.arbitrations[0].evidences[0].fileReference").value(mediaId.value()))
                .andExpect(jsonPath("$.arbitrations[0].evidences[0].description").value("开箱即破损"))
                .andExpect(jsonPath("$.arbitrations[0].evidences[0].lateSubmission").value(false))
                // 没有到账期（钱还在担保户）：整格缺席，前端据此知道"仍可强制退款"
                .andExpect(jsonPath("$.payoutHoldUntil").doesNotExist())
                .andExpect(jsonPath("$.errand.orderNo").value("E-2026-03-0001"))
                .andExpect(jsonPath("$.errand.state").value("DELIVERED_AWAITING_CONFIRMATION"));
    }

    @Test
    @DisplayName("GET /orders/{id}：裁决退款的案卷——金额与币种同进同出（Money 的两半，不是常量补位）")
    void ruledRefundCaseEmitsAmountWithCurrency() throws Exception {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId caseId = PublicId.random();
        com.feige.v2.commerce.domain.support.OrderTimeoutPolicy timeouts =
                new com.feige.v2.commerce.domain.support.OrderTimeoutPolicy(java.time.Duration.ofHours(1),
                        java.time.Duration.ofHours(2), java.time.Duration.ofDays(3), java.time.Duration.ofHours(4),
                        java.time.Duration.ofDays(7), java.time.Duration.ofDays(3), java.time.Duration.ofHours(2),
                        java.time.Duration.ofHours(4));
        SecondhandOrder order = SecondhandOrder.open(new SecondhandOrder.NewOrder(ORDER_ID,
                V2AdminEndpointHarness.TENANT_A, "NO-DETAIL-3", PublicId.random(), seller, buyer,
                "九成新机械键盘", Money.ofCnyMinor(10_000L), V2AdminEndpointHarness.T0, "三食堂门口", "尽快面交"));
        order = order.reserve(order.orderState(), order.version(), V2AdminEndpointHarness.T0);
        order = order.confirmPayment(new SecondhandOrder.PaymentConfirmation(PublicId.random(),
                Money.ofCnyMinor(10_000L), PublicId.random(), PublicId.random(), V2AdminEndpointHarness.T0),
                com.feige.v2.commerce.domain.support.Supervision.bySystem(PublicId.random(),
                        "payment.succeeded:test", "evt-detail-3", V2AdminEndpointHarness.T0),
                order.orderState(), order.version());
        order = order.markShipped(new SecondhandOrder.ShipmentProof("IN_PERSON", null, "带上学生证",
                        V2AdminEndpointHarness.T0),
                new com.feige.v2.commerce.domain.support.Supervision(seller, ActorRole.STUDENT, "当面交付", null,
                        V2AdminEndpointHarness.T0), order.orderState(), order.version());
        order = order.openArbitration(new SecondhandOrder.ArbitrationFiling(caseId, buyer, seller,
                "商品与描述不符", V2AdminEndpointHarness.T0),
                new com.feige.v2.commerce.domain.support.Supervision(buyer, ActorRole.STUDENT, "申请客服介入", null,
                        V2AdminEndpointHarness.T0), timeouts, order.orderState(), order.version());
        // 管理员裁决部分退款：金额进 domain 的 Money，契约侧必须同时拿到 minor 与 currency
        order = order.ruleArbitration(caseId,
                com.feige.v2.commerce.domain.support.ArbitrationCase.Ruling.REFUND_PARTIAL,
                Money.ofCnyMinor(3_000L),
                new com.feige.v2.commerce.domain.support.Supervision(V2AdminEndpointHarness.ADMIN,
                        ActorRole.PLATFORM_ADMIN, "部分退款", "ARB-" + caseId.value(),
                        V2AdminEndpointHarness.T0), order.orderState(), order.version());

        when(trades.findForActor(any(), eq(ORDER_ID))).thenReturn(order);
        when(trades.orderTimeline(any(), eq(ORDER_ID))).thenReturn(List.of());
        when(trades.feeSnapshot(org.mockito.ArgumentMatchers.anyLong(), eq(ORDER_ID)))
                .thenReturn(Optional.empty());
        when(trades.payoutHoldUntilOf(org.mockito.ArgumentMatchers.anyLong(), any())).thenReturn(java.util.Map.of());
        when(errands.sourceLink(org.mockito.ArgumentMatchers.anyLong(), any(), any())).thenReturn(Optional.empty());

        mvc.perform(get("/api/v2/admin/orders/" + ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.arbitrations[0].state").value("RULED"))
                .andExpect(jsonPath("$.arbitrations[0].ruling").value("REFUND_PARTIAL"))
                .andExpect(jsonPath("$.arbitrations[0].refundAmountMinor").value(3_000))
                .andExpect(jsonPath("$.arbitrations[0].currency").value("CNY"));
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

    @Test
    @DisplayName("GET /orders/{id}/conversation：只查询订单商品的咨询会话")
    void exposesOrderConversationWithSenders() throws Exception {
        PublicId buyerId = PublicId.random();
        PublicId sellerId = PublicId.random();
        // 先造好替身再打桩：在 when(...) 与 thenReturn(...) 之间调用会打桩的工厂方法，
        // 会把外层桩顶成 UnfinishedStubbing（与本文件既有约定一致）。
        SecondhandOrder order = secondhandOrder(buyerId, sellerId);
        PublicId listingId = order.listingId();
        when(trades.findForActor(any(), any())).thenReturn(order);
        PublicId conversationId = PublicId.random();
        when(directMessages.findForOrderAdmin(eq(V2AdminEndpointHarness.TENANT_A), eq(ORDER_ID)))
                .thenReturn(Optional.of(Conversation.open(conversationId, V2AdminEndpointHarness.TENANT_A,
                        buyerId, sellerId, V2AdminEndpointHarness.T0, false, listingId)));
        PublicId firstMessageId = PublicId.random();
        PublicId secondMessageId = PublicId.random();
        when(directMessageAdminRead.pageOfOrder(V2AdminEndpointHarness.TENANT_A, ORDER_ID, conversationId, null, 200)).thenReturn(
                new com.feige.v2.kernel.pagination.CursorPage<>(java.util.List.of(
                        new DirectMessageAdminReadPort.Message(firstMessageId, buyerId, "你好，还在吗？",
                                V2AdminEndpointHarness.T0, V2AdminEndpointHarness.T0.plusSeconds(60),
                                "AVAILABLE", false, null),
                        new DirectMessageAdminReadPort.Message(secondMessageId, sellerId, null,
                                V2AdminEndpointHarness.T0.plusSeconds(120), null, "DESTROYED", false,
                                V2AdminEndpointHarness.T0.plusSeconds(300))), null, false));

        mvc.perform(get("/api/v2/admin/orders/" + ORDER_ID.value() + "/conversation")
                        .header("Authorization", "Bearer admin-token")
                        .param("reason", "客诉取证：核对买卖双方约定"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conversationId").value(conversationId.value()))
                .andExpect(jsonPath("$.buyerUserId").value(buyerId.value()))
                .andExpect(jsonPath("$.sellerUserId").value(sellerId.value()))
                .andExpect(jsonPath("$.messages.length()").value(2))
                .andExpect(jsonPath("$.messages[0].id").value(firstMessageId.value()))
                .andExpect(jsonPath("$.messages[0].senderId").value(buyerId.value()))
                .andExpect(jsonPath("$.messages[0].body").value("你好，还在吗？"))
                .andExpect(jsonPath("$.messages[0].sentAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.messages[0].readAt").value("2026-03-01T00:01:00Z"))
                .andExpect(jsonPath("$.messages[1].senderId").value(sellerId.value()))
                .andExpect(jsonPath("$.messages[1].body").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.messages[1].destroyedAt").value("2026-03-01T00:05:00Z"));

        // 订单必须带着服务端签发的操作者身份读：路径上的 orderId 是请求输入，租户不能来自请求。
        ArgumentCaptor<com.feige.v2.contracts.tenant.ActiveTenant> actorCaptor =
                ArgumentCaptor.forClass(com.feige.v2.contracts.tenant.ActiveTenant.class);
        org.mockito.Mockito.verify(trades).findForActor(actorCaptor.capture(), eq(ORDER_ID));
        org.assertj.core.api.Assertions.assertThat(actorCaptor.getValue().tenantId())
                .isEqualTo(V2AdminEndpointHarness.TENANT_A);
        var entry = onlyAuditRow();
        org.assertj.core.api.Assertions.assertThat(entry.action()).isEqualTo("SECONDHAND_ORDER_CHAT_VIEW");
        org.assertj.core.api.Assertions.assertThat(entry.targetType()).isEqualTo("secondhand_order");
        org.assertj.core.api.Assertions.assertThat(entry.targetId()).isEqualTo(ORDER_ID);
        org.assertj.core.api.Assertions.assertThat(entry.reason()).isEqualTo("客诉取证：核对买卖双方约定");
        org.assertj.core.api.Assertions.assertThat(entry.afterSummary()).isEqualTo("messages=2,cursor=FIRST");
        org.assertj.core.api.Assertions.assertThat(entry.tenantId()).isEqualTo(V2AdminEndpointHarness.TENANT_A);
        org.mockito.Mockito.verify(directMessages)
                .findForOrderAdmin(V2AdminEndpointHarness.TENANT_A, ORDER_ID);
    }

    @Test
    @DisplayName("GET /orders/{id}/conversation：双方从未开过会话 → 200 + messages 空数组，conversationId 缺席")
    void missingConversationIsEmptyView() throws Exception {
        PublicId buyerId = PublicId.random();
        PublicId sellerId = PublicId.random();
        SecondhandOrder order = secondhandOrder(buyerId, sellerId);
        PublicId listingId = order.listingId();
        when(trades.findForActor(any(), any())).thenReturn(order);
        when(directMessages.findForOrderAdmin(eq(V2AdminEndpointHarness.TENANT_A), eq(ORDER_ID)))
                .thenReturn(Optional.empty());

        mvc.perform(get("/api/v2/admin/orders/" + ORDER_ID.value() + "/conversation")
                        .header("Authorization", "Bearer admin-token")
                        .param("reason", "客诉取证：核对买卖双方约定"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conversationId").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.buyerUserId").value(buyerId.value()))
                .andExpect(jsonPath("$.sellerUserId").value(sellerId.value()))
                .andExpect(jsonPath("$.messages").isEmpty());
        verifyNoInteractions(directMessageAdminRead);

        org.assertj.core.api.Assertions.assertThat(onlyAuditRow().afterSummary()).isEqualTo("messages=0,cursor=FIRST");
    }

    @Test
    @DisplayName("订单聊天取证超过一页时返回续页游标，翻页再次核验订单并留痕")
    void conversationEvidenceCanContinuePastFirstPage() throws Exception {
        PublicId buyerId = PublicId.random();
        PublicId sellerId = PublicId.random();
        SecondhandOrder order = secondhandOrder(buyerId, sellerId);
        PublicId conversationId = PublicId.random();
        PublicId listingId = order.listingId();
        when(trades.findForActor(any(), any())).thenReturn(order);
        when(directMessages.findForOrderAdmin(eq(V2AdminEndpointHarness.TENANT_A), eq(ORDER_ID)))
                .thenReturn(Optional.of(Conversation.open(conversationId,
                V2AdminEndpointHarness.TENANT_A, buyerId, sellerId, V2AdminEndpointHarness.T0, false,
                listingId)));
        var firstPage = java.util.stream.IntStream.range(0, 200)
                .mapToObj(index -> new DirectMessageAdminReadPort.Message(PublicId.random(), buyerId, "消息" + index,
                        V2AdminEndpointHarness.T0.plusSeconds(index), null, "AVAILABLE", false, null))
                .toList();
        PublicId nextCursor = firstPage.get(0).id();
        when(directMessageAdminRead.pageOfOrder(V2AdminEndpointHarness.TENANT_A, ORDER_ID, conversationId, null, 200))
                .thenReturn(new com.feige.v2.kernel.pagination.CursorPage<>(firstPage, nextCursor.value(), true));
        PublicId olderId = PublicId.random();
        when(directMessageAdminRead.pageOfOrder(V2AdminEndpointHarness.TENANT_A, ORDER_ID, conversationId, nextCursor, 200))
                .thenReturn(new com.feige.v2.kernel.pagination.CursorPage<>(java.util.List.of(
                        new DirectMessageAdminReadPort.Message(olderId, buyerId, "更早消息",
                                V2AdminEndpointHarness.T0.minusSeconds(1), null, "AVAILABLE", false, null)),
                        null, false));

        mvc.perform(get("/api/v2/admin/orders/" + ORDER_ID.value() + "/conversation")
                        .header("Authorization", "Bearer admin-token").param("reason", "首次取证"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages.length()").value(200))
                .andExpect(jsonPath("$.hasMore").value(true))
                .andExpect(jsonPath("$.nextCursor").value(nextCursor.value()));
        mvc.perform(get("/api/v2/admin/orders/" + ORDER_ID.value() + "/conversation")
                        .header("Authorization", "Bearer admin-token").param("reason", "首次取证")
                        .param("cursor", nextCursor.value()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages[0].id").value(olderId.value()))
                .andExpect(jsonPath("$.hasMore").value(false));
        org.mockito.Mockito.verify(trades, org.mockito.Mockito.times(2)).findForActor(any(), eq(ORDER_ID));
        org.assertj.core.api.Assertions.assertThat(audit.appended).hasSize(2);
        org.assertj.core.api.Assertions.assertThat(audit.appended.get(1).afterSummary())
                .isEqualTo("messages=1,cursor=" + nextCursor.value());
    }

    @Test
    @DisplayName("GET /orders/{id}/conversation：学生 403——沟通记录只对订单队列角色开放，且不落审计")
    void studentCannotReadOrderConversation() throws Exception {
        mvc.perform(get("/api/v2/admin/orders/" + ORDER_ID.value() + "/conversation")
                        .header("Authorization", "Bearer student-token")
                        .param("reason", "客诉取证：核对买卖双方约定"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        verifyNoInteractions(trades, directMessages, directMessageAdminRead);
        org.assertj.core.api.Assertions.assertThat(audit.appended).isEmpty();
    }

    @Test
    @DisplayName("GET /orders/{id}/conversation：理由过短 400——查看即审计，没有理由就没有查看")
    void shortReasonIsRejected() throws Exception {
        mvc.perform(get("/api/v2/admin/orders/" + ORDER_ID.value() + "/conversation")
                        .header("Authorization", "Bearer admin-token")
                        .param("reason", "查"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(trades, directMessages);
        org.assertj.core.api.Assertions.assertThat(audit.appended).isEmpty();
    }

    @Test
    @DisplayName("GET /orders/{id}：五轴状态/金额/时间线逐项下发；无费用快照时 fee 缺席不补算")
    void readsOrderDetail() throws Exception {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        SecondhandOrder order = SecondhandOrder.open(new SecondhandOrder.NewOrder(ORDER_ID,
                V2AdminEndpointHarness.TENANT_A, "NO-DETAIL-1", PublicId.random(), seller, buyer,
                "九成新机械键盘", Money.ofCnyMinor(10_000L), V2AdminEndpointHarness.T0, null, null));
        when(trades.findForActor(any(), eq(ORDER_ID))).thenReturn(order);
        StateMove move = new StateMove("secondhand_order", ORDER_ID, V2AdminEndpointHarness.TENANT_A,
                "secondhand.place", "CREATED", "CREATED", "UNPAID", "UNPAID", "NOT_SHIPPED", "NOT_SHIPPED",
                "NONE", "NONE", "NOT_SETTLED", "NOT_SETTLED", seller, ActorRole.STUDENT, "买家下单",
                null, V2AdminEndpointHarness.T0, 1L, "trace-detail-1");
        when(trades.orderTimeline(any(), eq(ORDER_ID))).thenReturn(List.of(move));
        when(trades.feeSnapshot(org.mockito.ArgumentMatchers.anyLong(), eq(ORDER_ID)))
                .thenReturn(Optional.empty());

        mvc.perform(get("/api/v2/admin/orders/" + ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ORDER_ID.value()))
                .andExpect(jsonPath("$.orderNo").value("NO-DETAIL-1"))
                .andExpect(jsonPath("$.orderState").value("CREATED"))
                .andExpect(jsonPath("$.paymentState").value("UNPAID"))
                .andExpect(jsonPath("$.priceMinor").value(10_000))
                .andExpect(jsonPath("$.timeline[0].action").value("secondhand.place"))
                .andExpect(jsonPath("$.timeline[0].orderStateFrom").value("CREATED"))
                .andExpect(jsonPath("$.timeline[0].operatorRole").value("STUDENT"))
                .andExpect(jsonPath("$.fee").doesNotExist());
    }

    private static SecondhandOrder secondhandOrder(PublicId buyerId, PublicId sellerId) {
        SecondhandOrder order = mock(SecondhandOrder.class);
        when(order.orderId()).thenReturn(ORDER_ID);
        when(order.tenantId()).thenReturn(V2AdminEndpointHarness.TENANT_A);
        when(order.buyerId()).thenReturn(buyerId);
        when(order.sellerId()).thenReturn(sellerId);
        when(order.listingId()).thenReturn(PublicId.random());
        return order;
    }

    private static String orderJson(String bizType, String action, Long amountMinor) {
        return "{\"orderId\":\"" + ORDER_ID.value() + "\",\"bizType\":\"" + bizType + "\",\"action\":\"" + action
                + "\",\"reason\":\"管理端强制操作\",\"approvalId\":\"" + APPROVAL_ID.value() + "\""
                + (amountMinor == null ? "" : ",\"amountMinor\":" + amountMinor) + "}";
    }

    /** 不带审批单的二手订单强操作请求：分级口径下只有"不动钱"的动作才凭理由放行。 */
    private static String noApprovalJson(String action) {
        return "{\"orderId\":\"" + ORDER_ID.value() + "\",\"bizType\":\"SECONDHAND\",\"action\":\"" + action
                + "\",\"reason\":\"买家失联，未成交订单关闭\"}";
    }

    /** 不带审批单的仲裁动作请求：案号与结论必带。 */
    private static String arbitrationNoApprovalJson(String action, String ruling) {
        return "{\"orderId\":\"" + ORDER_ID.value() + "\",\"bizType\":\"SECONDHAND\",\"action\":\"" + action
                + "\",\"caseId\":\"" + CASE_ID.value() + "\",\"ruling\":\"" + ruling
                + "\",\"reason\":\"双方已线下和解\"}";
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
