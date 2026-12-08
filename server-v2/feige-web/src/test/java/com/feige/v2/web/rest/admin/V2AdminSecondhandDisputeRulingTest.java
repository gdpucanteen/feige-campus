package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService.RuleArbitration;
import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.domain.support.OrderTimeoutPolicy;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.port.DisputeQueueReadPort;
import com.feige.v2.commerce.port.SecondhandOrderListingSnapshotRepository;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.AdminMfaService;
import com.feige.v2.identity.domain.HighRiskAction;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.port.BlobStorageGateway;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.ApprovalApplicationService;
import com.feige.v2.platform.operation.ApprovalApplicationService.ApprovalRequirement;
import com.feige.v2.web.rest.commerce.OrderListingSnapshotRendering;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 仲裁工作台裁决端点的闸门口径（2026-11-27）。
 *
 * <p>这个端点此前零用例，也正因如此它一直绕着订单页的双闸走：直接调应用服务，不过二次因子、
 * 不校验审批单、不写操作审计——管钱的退款裁决从这里进去什么闸都没有。现在它与订单页共用
 * {@link AdminOrderActions}，这里逐条钉住：
 * <ul>
 *   <li>退款类裁决：必须带审批单并过二次因子，缺一不可；</li>
 *   <li>不动钱的裁决（继续履行/驳回/调解）：凭理由直接执行，审批引用如实记 {@code self:<管理员ID>}；</li>
 *   <li>成功一律落一行操作审计，拒绝留一行 DENIED；</li>
 *   <li>完整六种结论都出得来，部分退款金额由管理员给出，全额退款取当前可退上限而非毛额。</li>
 * </ul>
 */
@DisplayName("管理端二手仲裁裁决：与订单页同一条闸门")
class V2AdminSecondhandDisputeRulingTest {

    private static final PublicId ORDER_ID = PublicId.random();
    private static final PublicId CASE_ID = PublicId.random();
    private static final PublicId APPROVAL_ID = PublicId.random();
    private static final PublicId BUYER = PublicId.random();
    private static final PublicId SELLER = PublicId.random();
    private static final Money PAID = Money.ofCnyMinor(12_800L);

    /** 只用于造仲裁案的举证截止；数值与订单时限无关。 */
    private static final OrderTimeoutPolicy TIMEOUTS = new OrderTimeoutPolicy(Duration.ofHours(1),
            Duration.ofHours(2), Duration.ofDays(3), Duration.ofHours(4), Duration.ofDays(7),
            Duration.ofDays(3), Duration.ofHours(2), Duration.ofHours(4));

    private final DisputeQueueReadPort disputes = mock(DisputeQueueReadPort.class);
    private final TradeApplicationService trades = mock(TradeApplicationService.class);
    private final V2AdminEndpointHarness.RecordingAudit audit = new V2AdminEndpointHarness.RecordingAudit();
    private final V2AdminEndpointHarness.RecordingDenials denials = new V2AdminEndpointHarness.RecordingDenials();
    private final ApprovalApplicationService approvals = mock(ApprovalApplicationService.class);
    private final AdminMfaService adminMfa = mock(AdminMfaService.class);
    /** 进入工作单元的次数：免审批的裁决也必须跑在事务边界里（案件写与审计行同提交同回滚）。 */
    private final int[] transactions = new int[1];
    private final V2AdminSecondhandDisputeController controller =
            new V2AdminSecondhandDisputeController(disputes, trades,
                    mock(ErrandApplicationService.class),
                    V2AdminEndpointHarness.adminAudit(audit), denials, approvals, adminMfa,
                    TimeProvider.fixed(V2AdminEndpointHarness.T0),
                    new com.feige.v2.kernel.tx.UnitOfWork() {
                        @Override
                        public <T> T inTransaction(Supplier<T> action) {
                            transactions[0] += 1;
                            return action.get();
                        }
                    }, V2AdminEndpointHarness.funds(approvals, adminMfa, denials));
    private final MockMvc mvc = V2AdminEndpointHarness.mvc(controller, V2AdminEndpointHarness.tenants());

    /** 审批层被交到的每一次执行：交来的审批单与三格要求。两个清单都为空 = 这次裁决没走审批。 */
    private final List<PublicId> approvalIdsSeen = new java.util.ArrayList<>();
    private final List<ApprovalRequirement> approvalRequirementsSeen = new java.util.ArrayList<>();

    @BeforeEach
    void letApprovalsPass() {
        // 审批单三格校验由 ApprovalApplicationServiceTest 钉住；这里只关心"请求有没有被交到审批层"
        // 以及交过去的三格长什么样，所以放行后让动作直接执行，并把交来的审批单与三格记下来。
        when(approvals.execute(any(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    approvalIdsSeen.add(invocation.getArgument(1, PublicId.class));
                    approvalRequirementsSeen.add(invocation.getArgument(2, ApprovalRequirement.class));
                    return invocation.getArgument(3, Supplier.class).get();
                });
    }

    @Test
    void viewingOrderTermsUsesTheSelectedCaseAndRecordsTheReason() throws Exception {
        when(trades.arbitrationOrderEvidence(any(), eq(ORDER_ID), eq(CASE_ID)))
                .thenReturn(new TradeApplicationService.OrderEvidence(List.of(), java.util.Optional.empty()));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/api/v2/admin/secondhand/disputes/{orderId}/cases/{caseId}/terms", ORDER_ID.value(), CASE_ID.value())
                        .param("reason", "核对下单条款")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.terms.length()").value(0))
                .andExpect(jsonPath("$.listingSnapshot").doesNotExist());
        verify(trades).arbitrationOrderEvidence(any(), eq(ORDER_ID), eq(CASE_ID));
        assertThat(audit.appended).singleElement().satisfies(entry -> {
            assertThat(entry.action()).isEqualTo("SECONDHAND_ORDER_TERMS_VIEW");
            assertThat(entry.reason()).isEqualTo("核对下单条款");
        });
    }

    @Test
    void authorizedCaseReturnsFrozenDisclosureAndOriginalImagePosition() throws Exception {
        var media = mock(MediaApplicationService.class);
        PublicId photo = PublicId.random();
        var expires = V2AdminEndpointHarness.T0.plusSeconds(60);
        when(media.issueEvidenceReadUrl(101, photo))
                .thenReturn(new BlobStorageGateway.SignedUrl("https://media.example.test/signed", expires, "private", "sig"));
        controller.setListingSnapshotRendering(new OrderListingSnapshotRendering(media));
        var disclosure = new SecondhandListing.CategoryDisclosure("BOOKS", 2, List.of(
                new SecondhandListing.DisclosureAnswer("PAGES", "缺页", List.of(2), "纸质页码", "缺第 31 页")));
        var snapshot = new SecondhandOrderListingSnapshotRepository.Snapshot(9, "成交说明",
                SecondhandListing.ConditionLevel.FAIR, "图书", 3, List.of(photo), List.of(2), disclosure);
        when(trades.arbitrationOrderEvidence(any(), eq(ORDER_ID), eq(CASE_ID)))
                .thenReturn(new TradeApplicationService.OrderEvidence(List.of(), Optional.of(snapshot)));

        mvc.perform(get("/api/v2/admin/secondhand/disputes/{orderId}/cases/{caseId}/terms", ORDER_ID.value(), CASE_ID.value())
                        .param("reason", "核对下单时披露")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.listingSnapshot.conditionLevel").value("FAIR"))
                .andExpect(jsonPath("$.listingSnapshot.disclosure.fields[0].displayValue").value("缺第 31 页"))
                .andExpect(jsonPath("$.listingSnapshot.disclosure.fields[0].photoPositions[0]").value(2))
                .andExpect(jsonPath("$.listingSnapshot.images[0].position").value(2));
        verify(media).issueEvidenceReadUrl(101, photo);
    }

    @Test
    @DisplayName("退款裁决不带审批单 → 409 ADMIN_ACTION_REQUIRES_APPROVAL：案子没动，拒绝留一行 DENIED")
    void refundRulingWithoutApprovalIsRejected() throws Exception {
        givenCase(openCase(), ruled(ArbitrationCase.Ruling.REFUND_PARTIAL, Money.ofCnyMinor(3_000L)));

        mvc.perform(rulingRequest("\"ruling\":\"REFUND_PARTIAL\",\"refundAmountMinor\":3000"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ADMIN_ACTION_REQUIRES_APPROVAL"));

        verify(trades, never()).ruleArbitration(any(), any());
        assertThat(audit.appended).as("审批闸在动作之前：案子没动，也就没有 ALLOWED 收据行").isEmpty();
        assertThat(denials.denied()).hasSize(1);
        assertThat(((AuditTrailPort.AuditFact) denials.denied().get(0)).action())
                .isEqualTo("ARBITRATION_RULE");
    }

    @Test
    @DisplayName("退款裁决带审批单：过二次因子并走审批执行，命令带着请求的结论与金额，落一行审计")
    void refundRulingWithApprovalRunsBehindBothGates() throws Exception {
        givenCase(openCase(), ruled(ArbitrationCase.Ruling.REFUND_PARTIAL, Money.ofCnyMinor(3_000L)));

        mvc.perform(rulingRequest(PARTIAL_REFUND, APPROVAL_FIELD).header("X-MFA-Code", "123456"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.caseId").value(CASE_ID.value()))
                .andExpect(jsonPath("$.state").value("RULED"))
                .andExpect(jsonPath("$.ruling").value("REFUND_PARTIAL"));

        ArgumentCaptor<RuleArbitration> command = ArgumentCaptor.forClass(RuleArbitration.class);
        verify(trades).ruleArbitration(command.capture(), any());
        assertThat(command.getValue().caseId()).isEqualTo(CASE_ID);
        assertThat(command.getValue().ruling()).isEqualTo(ArbitrationCase.Ruling.REFUND_PARTIAL);
        assertThat(command.getValue().refundAmount()).isEqualTo(Money.ofCnyMinor(3_000L));
        assertThat(command.getValue().approvalRef()).isEqualTo(APPROVAL_ID.value());

        verify(adminMfa).requireSecondFactor(any(), any(),
                eq(HighRiskAction.ORDER_FUNDS_ACTION), eq("123456"));
        // 审批层拿到的三格：动作码 + 本单 + 本次退款额（审批单金额必须与它逐字一致）
        assertThat(approvalIdsSeen).containsExactly(APPROVAL_ID);
        assertThat(approvalRequirementsSeen).hasSize(1);
        ApprovalRequirement requirement = approvalRequirementsSeen.get(0);
        assertThat(requirement.action()).isEqualTo("ARBITRATION_RULE");
        assertThat(requirement.targetId()).isEqualTo(ORDER_ID);
        assertThat(requirement.amountMinor()).isEqualTo(3_000L);

        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).action()).isEqualTo("ARBITRATION_RULE");
        assertThat(audit.appended.get(0).approvalRef()).isEqualTo(APPROVAL_ID.value());
        assertThat(denials.denied()).isEmpty();
    }

    @Test
    @DisplayName("调解结案（不动钱）不带审批单：凭理由直接执行——不过二次因子、不走审批，引用如实记 self:")
    void nonRefundRulingNeedsNoApproval() throws Exception {
        givenCase(openCase(), ruled(ArbitrationCase.Ruling.MEDIATED, null));

        mvc.perform(rulingRequest("\"ruling\":\"MEDIATED\""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("RULED"))
                .andExpect(jsonPath("$.ruling").value("MEDIATED"));

        ArgumentCaptor<RuleArbitration> command = ArgumentCaptor.forClass(RuleArbitration.class);
        verify(trades).ruleArbitration(command.capture(), any());
        assertThat(command.getValue().ruling()).isEqualTo(ArbitrationCase.Ruling.MEDIATED);
        // 调解不动钱：交给应用层的裁决金额是零（订单动作路径对非退款结论的既有口径）
        assertThat(command.getValue().refundAmount().isZero()).isTrue();
        // 领域层要求管理员的强制迁移必须带非空引用：免审批时如实写"本人直接执行"，不伪造审批单号
        assertThat(command.getValue().approvalRef()).isEqualTo(SELF_REF);

        verify(adminMfa, never()).requireSecondFactor(any(), any(), any(), any());
        assertThat(approvalIdsSeen).isEmpty();
        // 免审批不等于免事务：裁决与它那一行审计在同一工作单元里
        assertThat(transactions[0])
                .as("免审批路径绕开了审批层的事务，必须自己包一层工作单元").isEqualTo(1);
        assertThat(denials.denied()).isEmpty();
        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).approvalRef()).isEqualTo(SELF_REF);
    }

    @Test
    @DisplayName("兼容字段 judgement=BUYER → 全额退款，金额取当前可退上限而非毛额（已取货扣运费的单才判得下去）")
    void legacyBuyerJudgementRefundsUpToCeiling() throws Exception {
        Money ceiling = Money.ofCnyMinor(12_300L);
        givenCase(openCase(), ruled(ArbitrationCase.Ruling.REFUND_FULL, ceiling));
        when(trades.refundCeilingOf(any())).thenReturn(ceiling);

        mvc.perform(rulingRequest("\"judgement\":\"BUYER\"", APPROVAL_FIELD).header("X-MFA-Code", "123456"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ruling").value("REFUND_FULL"));

        ArgumentCaptor<RuleArbitration> command = ArgumentCaptor.forClass(RuleArbitration.class);
        verify(trades).ruleArbitration(command.capture(), any());
        assertThat(command.getValue().ruling()).isEqualTo(ArbitrationCase.Ruling.REFUND_FULL);
        assertThat(command.getValue().refundAmount()).isEqualTo(ceiling);
        assertThat(approvalRequirementsSeen.get(0).amountMinor()).isEqualTo(12_300L);
    }

    @Test
    @DisplayName("入参把门：结论缺失 / 部分退款缺金额 / 不动钱的结论带金额 → 400，案子没动、不留 DENIED")
    void malformedRulingsAreRejectedBeforeAnyGate() throws Exception {
        // 连发三个都该被拒的请求：订单上始终有一件未决案件，案子不动
        givenStickyOpenCase();

        // 结论缺失（ruling 与兼容字段 judgement 都没给）
        mvc.perform(rulingRequest()).andExpect(status().isBadRequest());
        // 部分退款必须给出金额
        mvc.perform(rulingRequest("\"ruling\":\"REFUND_PARTIAL\"")).andExpect(status().isBadRequest());
        // 调解不产生退款，带了金额就是"顺手多退一笔"
        mvc.perform(rulingRequest("\"ruling\":\"MEDIATED\",\"refundAmountMinor\":100"))
                .andExpect(status().isBadRequest());

        verify(trades, never()).ruleArbitration(any(), any());
        verify(adminMfa, never()).requireSecondFactor(any(), any(), any(), any());
        // 入参错误在闸门之前就拦下：它既不是"被审批拒了"，也不该在拒绝台账里留下痕迹
        assertThat(denials.denied()).isEmpty();
    }

    @Test
    @DisplayName("订单上没有待裁决的案件（已被他人处置）→ 404，不产生任何裁决")
    void orderWithoutOpenCaseIsNotFound() throws Exception {
        givenCase(ruled(ArbitrationCase.Ruling.MEDIATED, null), ruled(ArbitrationCase.Ruling.MEDIATED, null));

        mvc.perform(rulingRequest("\"ruling\":\"MEDIATED\"")).andExpect(status().isNotFound());

        verify(trades, never()).ruleArbitration(any(), any());
    }

    @Test
    @DisplayName("订单不存在或不属于本校 → 404：裁决端点按租户谓词读订单，跨校单探不到有没有未决案件")
    void foreignOrderIsNotFound() throws Exception {
        when(trades.findForActor(any(), eq(ORDER_ID)))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("订单不存在"));

        mvc.perform(rulingRequest("\"ruling\":\"MEDIATED\"")).andExpect(status().isNotFound());

        verify(trades, never()).ruleArbitration(any(), any());
    }

    // ------------------------------------------------------------------ 夹具

    /** 免审批执行时写进迁移记录与审计的审批引用：前缀 + 本次管理员的账号 ID。 */
    private static final String SELF_REF =
            AdminOrderActions.SELF_APPROVED_PREFIX + V2AdminEndpointHarness.ADMIN.value();

    /** 请求体的业务字段：各用例按需组合传入，用例体内不做字符串拼接。 */
    private static final String PARTIAL_REFUND = "\"ruling\":\"REFUND_PARTIAL\",\"refundAmountMinor\":3000";
    private static final String APPROVAL_FIELD = "\"approvalId\":\"" + APPROVAL_ID.value() + "\"";

    /** 裁决请求体：业务字段由各用例给，理由统一带上。 */
    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder rulingRequest(
            String... fields) {
        return post("/api/v2/admin/secondhand/disputes/" + ORDER_ID.value() + "/ruling")
                .header("Authorization", "Bearer admin-token")
                .contentType("application/json")
                .content("{" + String.join(",", fields) + ",\"reason\":\"商品破损，双方各让一步\"}");
    }

    private static ArbitrationCase openCase() {
        return ArbitrationCase.file(CASE_ID, BUYER, SELLER, "商品与描述不符",
                V2AdminEndpointHarness.T0, TIMEOUTS);
    }

    /** 一件已经裁决过的案件：裁决后回读订单时拿到的形状。 */
    private static ArbitrationCase ruled(ArbitrationCase.Ruling ruling, Money refund) {
        return openCase().rule(ruling, refund, new Supervision(V2AdminEndpointHarness.ADMIN,
                ActorRole.SCHOOL_ADMIN, "仲裁裁决", APPROVAL_ID.value(), V2AdminEndpointHarness.T0));
    }

    /** 裁决端点读两次订单：裁决前找未决案件，裁决后回读案件结论。 */
    private void givenCase(ArbitrationCase before, ArbitrationCase after) {
        // 两个替身先各自造好再交给 thenReturn：在它的参数位置里继续打桩会被 Mockito 判为嵌套打桩
        SecondhandOrder filedOrder = orderWith(before);
        SecondhandOrder ruledOrder = orderWith(after);
        when(trades.findForActor(any(), eq(ORDER_ID))).thenReturn(filedOrder, ruledOrder);
        when(trades.refundCeilingOf(any())).thenReturn(PAID);
        when(trades.ruleArbitration(any(), any())).thenReturn(ruledOrder);
    }

    /** 订单上一直有一件未决案件：给"连发多个被拒请求、案子始终不动"的用例用。 */
    private void givenStickyOpenCase() {
        SecondhandOrder filedOrder = orderWith(openCase());
        when(trades.findForActor(any(), eq(ORDER_ID))).thenReturn(filedOrder);
        when(trades.refundCeilingOf(any())).thenReturn(PAID);
    }

    private static SecondhandOrder orderWith(ArbitrationCase caseItem) {
        SecondhandOrder order = mock(SecondhandOrder.class);
        when(order.orderId()).thenReturn(ORDER_ID);
        when(order.arbitrations()).thenReturn(List.of(caseItem));
        when(order.paidAmount()).thenReturn(PAID);
        when(order.orderState()).thenReturn(TradeOrderState.SHIPPED);
        return order;
    }
}
