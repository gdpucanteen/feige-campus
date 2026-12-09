package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.commerce.application.SettlementSubmission;
import com.feige.v2.commerce.application.SecondhandListingReadService;
import com.feige.v2.commerce.application.SecondhandPayoutHoldService;
import com.feige.v2.commerce.application.SecondhandTradeNodeSettingsService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService.ApproveRefund;
import com.feige.v2.commerce.application.TradeApplicationService.CancelOrder;
import com.feige.v2.commerce.application.TradeApplicationService.CloseOrder;
import com.feige.v2.commerce.application.TradeApplicationService.ConfirmReceipt;
import com.feige.v2.commerce.application.TradeApplicationService.ExecuteArbitration;
import com.feige.v2.commerce.application.TradeApplicationService.FileArbitration;
import com.feige.v2.commerce.application.TradeApplicationService.PaymentSucceededNotice;
import com.feige.v2.commerce.application.TradeApplicationService.PlaceSecondhandOrder;
import com.feige.v2.commerce.application.TradeApplicationService.RefundReceipt;
import com.feige.v2.commerce.application.TradeApplicationService.RefundRejection;
import com.feige.v2.commerce.application.TradeApplicationService.ReleaseEscrow;
import com.feige.v2.commerce.application.TradeApplicationService.Reprice;
import com.feige.v2.commerce.application.TradeApplicationService.RequestRefund;
import com.feige.v2.commerce.application.TradeApplicationService.ReturnGoods;
import com.feige.v2.commerce.application.TradeApplicationService.RuleArbitration;
import com.feige.v2.commerce.application.TradeApplicationService.ScanQuery;
import com.feige.v2.commerce.application.TradeApplicationService.SettlementReceipt;
import com.feige.v2.commerce.application.TradeApplicationService.ShipOrder;
import com.feige.v2.commerce.application.TradeApplicationService.SubmitArbitrationEvidence;
import com.feige.v2.commerce.application.TradeApplicationService.TimeoutKind;
import com.feige.v2.commerce.application.TradeApplicationService.TimeoutTask;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeEscrowState;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.domain.trade.TradeShippingState;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.fakes.PayoutHoldFakes;
import com.feige.v2.commerce.port.SecondhandTradeNodeSettingsRepository;
import com.feige.v2.commerce.port.SettlementCommandPort.Outcome;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.contracts.money.SettlementCommand.SettlementKind;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 二手担保交易状态机穷举测试（主执行文档 §1.3-1、附录 B Task 8 验收）。
 *
 * <p>覆盖：发货后绕过担保退款、未收货放款、重复完成、重复放款、重复/超额退款、已终态再迁移、
 * 管理员强制迁移的审批与审计要求、0 元订单终态一致性。
 */
class SecondhandStateMachineTest {

    private static final long TENANT = 42L;
    private static final Instant T0 = Instant.parse("2026-09-18T10:00:00Z");
    private static final Money PRICE = Money.ofCnyMinor(10_000L);
    private static final Duration AUTO_CONFIRM = Duration.ofDays(10);

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final CommerceFakes.SecondhandOrders orders = new CommerceFakes.SecondhandOrders();
    private final CommerceFakes.Reservations reservations = new CommerceFakes.Reservations();
    private final CommerceFakes.Settlements settlements = new CommerceFakes.Settlements();
    private final CommerceFakes.Payments payments = new CommerceFakes.Payments();
    private final CommerceFakes.Notifications notifications = new CommerceFakes.Notifications();
    private final CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
    private final CommerceFakes.Events events = new CommerceFakes.Events();
    private final CommerceFakes.Audit audit = new CommerceFakes.Audit();
    private final CommerceFakes.Identifiers identifiers = new CommerceFakes.Identifiers();

    private final PublicId buyerId = PublicId.random();
    private final PublicId sellerId = PublicId.random();
    private final PublicId adminId = PublicId.random();
    private final PublicId strangerId = PublicId.random();
    private final PublicId listingId = PublicId.random();
    private final PublicId payerAccount = PublicId.random();
    private final PublicId holdingAccount = PublicId.random();
    private final AtomicInteger sequence = new AtomicInteger();

    private final CommercePolicy policy = new CommercePolicy(
            Duration.ofMinutes(15), Duration.ofMinutes(30), Duration.ofDays(3), Duration.ofHours(2),
            AUTO_CONFIRM, Duration.ofDays(2), Duration.ofHours(2), Duration.ofHours(4),
            200, 300, 100, Duration.ofHours(6), Duration.ofMinutes(10),
            PublicId.random());

    private final ActiveTenant buyer = tenant(buyerId, ActorRole.STUDENT);
    private final ActiveTenant seller = tenant(sellerId, ActorRole.STUDENT);
    private final ActiveTenant admin = tenant(adminId, ActorRole.SCHOOL_ADMIN);
    private final ActiveTenant stranger = tenant(strangerId, ActorRole.STUDENT);

    private final TradeApplicationService service = new TradeApplicationService(orders, reservations, settlements,
            payments, notifications, idempotency, events, audit, identifiers, time, policy,
            UnitOfWork.passthrough());

    {
        service.setArbitrationEvidenceMedia((tenantId, uploaderId, mediaId) -> {
            // State-machine tests do not persist media; ownership and locks have separate integration coverage.
        });
    }

    @Test
    @DisplayName("担保交易闭环：付款→发货→收货→放款一次→结算回执，重复放款被拒绝")
    void escrowReleaseHappensExactlyOnce() {
        SecondhandOrder paid = pay(placed(PRICE));
        assertThat(paid.escrowState()).isEqualTo(TradeEscrowState.HELD);
        assertThat(paid.paymentState()).isEqualTo(PaymentState.PAID);

        SecondhandOrder shipped = service.ship(shipCmd(paid), seller);
        SecondhandOrder received = service.confirmReceipt(receipt(shipped), buyer);
        assertThat(received.orderState()).isEqualTo(TradeOrderState.COMPLETED);
        assertThat(received.shippingState()).isEqualTo(TradeShippingState.RECEIVED);
        assertThat(received.escrowState()).isEqualTo(TradeEscrowState.RELEASE_READY);

        SettlementSubmission release = service.releaseEscrow(release(received), seller);
        // 100.00 元、2% 佣金：放款净额 98.00，幂等键固定为 <orderId>:ESCROW_RELEASE
        assertThat(release.command().businessEventId()).isEqualTo(received.orderId().value() + ":ESCROW_RELEASE");
        assertThat(release.command().kind()).isEqualTo(SettlementKind.ESCROW_RELEASE);
        assertThat(release.command().amount()).isEqualTo(Money.ofCnyMinor(9_800L));
        assertThat(release.outcome()).isEqualTo(Outcome.ACCEPTED);

        SecondhandOrder settled = service.recordSettlementResult(settlementReceipt(received,
                release.command().businessEventId(), true));
        assertThat(settled.settlementState()).isEqualTo(SettlementState.SETTLED);
        assertThat(settled.escrowState()).isEqualTo(TradeEscrowState.RELEASED);

        assertDenied(() -> service.releaseEscrow(release(settled), seller),
                ErrorCode.SETTLEMENT_ALREADY_DONE);
        assertDenied(() -> service.recordSettlementResult(settlementReceipt(settled,
                release.command().businessEventId(), true)), ErrorCode.SETTLEMENT_ALREADY_DONE);

        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_RELEASE)).hasSize(1);
        assertThat(events.countOf(EventKind.SETTLEMENT_REQUESTED)).isEqualTo(1);
        assertThat(orders.findById(settled.orderId())).map(SecondhandOrder::settlementState)
                .contains(SettlementState.SETTLED);
    }

    @Test
    @DisplayName("放款结算在途时禁止新立案与退款命令，同一担保余额不得被两腿同时支出")
    void refundCannotRaceInFlightPayout() {
        SecondhandOrder received = service.confirmReceipt(
                receipt(service.ship(shipCmd(pay(placed(PRICE))), seller)), buyer);
        service.releaseEscrow(release(received), seller);
        assertDenied(() -> service.fileArbitration(new FileArbitration(TENANT, received.orderId(), sellerId,
                        "放款在途时提出售后", "t"), buyer),
                ErrorCode.SETTLEMENT_NOT_ELIGIBLE);

        // 遗留/异常聚合也不能绕过领域闸：已有退款裁决时，执行仍必须拒绝占用仍在途的放款余额。
        PublicId caseId = PublicId.random();
        SecondhandOrder inFlightWithRuling = new SecondhandOrder(PublicId.random(), TENANT, "NO-INFLIGHT-REFUND",
                PublicId.random(), sellerId, buyerId, "放款与退款赛跑的订单", PRICE, PRICE,
                Money.ZERO_CNY, payerAccount, holdingAccount, TradeOrderState.COMPLETED,
                PaymentState.PAID, TradeShippingState.RECEIVED, TradeEscrowState.RELEASE_READY,
                SettlementState.SETTLEMENT_REQUESTED, T0, T0, T0, T0, T0, null, null, 1L,
                List.of(new ArbitrationCase(caseId, buyerId, sellerId, "质量问题",
                        ArbitrationCase.State.RULED, ArbitrationCase.Ruling.REFUND_PARTIAL,
                        Money.ofCnyMinor(3_000L), T0, T0.plus(Duration.ofDays(7)), T0, adminId,
                        "ARBITRATION-INFLIGHT", List.of(), 1L)), null, null, null, null, null,
                null, null, null, null);
        Supervision executor = Supervision.bySystem(policy.systemOperatorId(), "执行裁决退款", caseId.value(), T0);
        assertDenied(() -> inFlightWithRuling.executeArbitration(caseId,
                        new SecondhandOrder.RefundTicket(caseId, Money.ofCnyMinor(3_000L), "执行裁决退款"),
                        executor, inFlightWithRuling.orderState(), inFlightWithRuling.version(), false),
                ErrorCode.SETTLEMENT_NOT_ELIGIBLE);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).isEmpty();
    }

    @Test
    @DisplayName("确认收货后仍可仲裁退款（V176）：窗口内立案 → 卖家钱包回冲 → 完成/担保事实不变")
    void postCompletionArbitrationRefundsFromSellerWallet() {
        PayoutHoldFakes.Holds holdRows = new PayoutHoldFakes.Holds();
        SecondhandPayoutHoldService holds = new SecondhandPayoutHoldService(
                new PayoutHoldFakes.Settings(), holdRows, (tenantId, orderId) -> false);
        service.setPayoutHolds(holds);

        // 付款 → 发货 → 确认收货 → 放款成功：货款已经进卖家钱包，担保户对这一单清零。
        SecondhandOrder received = service.confirmReceipt(
                receipt(service.ship(shipCmd(pay(placed(PRICE))), seller)), buyer);
        SettlementSubmission release = service.releaseEscrow(release(received), seller);
        SecondhandOrder settled = service.recordSettlementResult(
                settlementReceipt(received, release.command(), true));
        assertThat(settled.orderState()).isEqualTo(TradeOrderState.COMPLETED);
        assertThat(settled.escrowState()).isEqualTo(TradeEscrowState.RELEASED);
        PublicId sellerWallet = holds.releasedWalletOf(TENANT, settled.orderId()).orElseThrow();

        // 收货之后买家要退：只能走仲裁，而且只在售后窗口（冻结期）内受理。
        PublicId caseId = fileAndRuleFullRefund(settled);
        SettlementSubmission refund = service.executeArbitration(new ExecuteArbitration(TENANT,
                settled.orderId(), caseId, "按裁决退款", "t"), admin).orElseThrow();
        assertThat(refund.command().payerAccountId())
                .as("已放款的单只能从卖家钱包回冲，担保池一滴不碰").isEqualTo(sellerWallet);
        assertThat(refund.command().payeeAccountId()).isEqualTo(payerAccount);
        assertThat(refund.command().businessEventId())
                .isEqualTo(settled.orderId().value() + ":ESCROW_REFUND:" + caseId.value());

        SecondhandOrder refunded = service.confirmRefund(new RefundReceipt(TENANT, settled.orderId(), caseId,
                PRICE, "refund-v176", "t"));
        assertThat(refunded.paymentState()).isEqualTo(PaymentState.REFUNDED_FULL);
        assertThat(refunded.escrowState())
                .as("钱早已出账，售后回冲不改写担保事实").isEqualTo(TradeEscrowState.RELEASED);
        assertThat(refunded.settlementState()).isEqualTo(SettlementState.SETTLED);
        assertThat(refunded.orderState())
                .as("完成事实不变，退款记在付款轴上").isEqualTo(TradeOrderState.COMPLETED);
        assertThat(refunded.refundedAmount()).isEqualTo(PRICE);

        // 窗口结束后仍可立案，但那只是调解：退款裁决被到账期闸拒掉，调解结论（驳回）照常能出（V179）。
        SecondhandOrder lateReceived = service.confirmReceipt(
                receipt(service.ship(shipCmd(pay(placed(PRICE))), seller)), buyer);
        SettlementSubmission lateRelease = service.releaseEscrow(release(lateReceived), seller);
        SecondhandOrder late = service.recordSettlementResult(
                settlementReceipt(lateReceived, lateRelease.command(), true));
        time.advance(Duration.ofDays(2));
        SecondhandOrder filed = service.fileArbitration(new FileArbitration(TENANT, late.orderId(), sellerId,
                "过期申请", "t"), buyer);
        PublicId lateCase = filed.arbitrations().get(0).caseId();
        assertThatThrownBy(() -> service.ruleArbitration(new RuleArbitration(TENANT, filed.orderId(), lateCase,
                ArbitrationCase.Ruling.REFUND_FULL, PRICE, "ARBITRATION-V179", "支持全额退款", "t"), admin))
                .as("到账期外不许出退款裁决")
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        service.ruleArbitration(new RuleArbitration(TENANT, filed.orderId(), lateCase,
                ArbitrationCase.Ruling.DISMISS_CLAIM, null, "ARBITRATION-V179", "双方协商不成，调解结案", "t"), admin);
    }

    @Test
    @DisplayName("调解结案（MEDIATED）：不动钱、不改订单轴、不投结算命令，只封存案件（2026-11-14）")
    void mediatedRulingClosesCaseWithoutMovingMoney() {
        SecondhandOrder shipped = service.ship(shipCmd(pay(placed(PRICE))), seller);
        SecondhandOrder filed = service.fileArbitration(
                new FileArbitration(TENANT, shipped.orderId(), sellerId, "货不对板，要求退一半", "t"), buyer);
        PublicId caseId = filed.arbitrations().get(0).caseId();
        SecondhandOrder ruled = service.ruleArbitration(new RuleArbitration(TENANT, filed.orderId(), caseId,
                ArbitrationCase.Ruling.MEDIATED, null, "ARBITRATION-MEDIATED", "卖家自愿补偿 20 元，线下已转账", "t"),
                admin);
        assertThat(ruled.arbitrations().get(0).ruling()).isEqualTo(ArbitrationCase.Ruling.MEDIATED);
        assertThat(ruled.arbitrations().get(0).refundAmount()).as("调解不产生退款金额").isNull();
        assertThat(ruled.arbitrations().get(0).claim()).isEqualTo("货不对板，要求退一半");

        Optional<SettlementSubmission> executed = service.executeArbitration(new ExecuteArbitration(TENANT,
                ruled.orderId(), caseId, "调解结案封存", "t"), admin);
        assertThat(executed).as("调解结案不投任何结算命令（没有钱要退、没有钱要放）").isEmpty();

        SecondhandOrder sealed = orders.findById(ruled.orderId()).orElseThrow();
        assertThat(sealed.arbitrations().get(0).state()).isEqualTo(ArbitrationCase.State.EXECUTED);
        assertThat(sealed.orderState()).as("调解不改订单状态").isEqualTo(ruled.orderState());
        assertThat(sealed.refundedAmount()).as("调解不动已退金额").isEqualTo(Money.ZERO_CNY);
        assertThat(sealed.settlementState()).as("调解不触发结算").isEqualTo(ruled.settlementState());
        assertThat(notifications.templates()).contains("secondhand.arbitration.ruled", "secondhand.arbitration.executed");
    }

    @Test
    @DisplayName("退款被拒绝回执（V179）：不再记卖家欠款，只通知人工介入")
    void rejectedRefundNoLongerBooksSellerDebt() {
        PayoutHoldFakes.Holds holdRows = new PayoutHoldFakes.Holds();
        SecondhandPayoutHoldService holds = new SecondhandPayoutHoldService(
                new PayoutHoldFakes.Settings(), holdRows, (tenantId, orderId) -> false);
        service.setPayoutHolds(holds);
        var debts = new com.feige.v2.commerce.fakes.SellerDebtFakes.Debts();
        var sellerDebts = new com.feige.v2.commerce.application.SecondhandSellerDebtService(debts);
        service.setSellerDebts(sellerDebts);

        // 走到"已放款"：货款进卖家钱包，他随后把钱提走了。
        SecondhandOrder received = service.confirmReceipt(
                receipt(service.ship(shipCmd(pay(placed(PRICE))), seller)), buyer);
        SettlementSubmission release = service.releaseEscrow(release(received), seller);
        SecondhandOrder settled = service.recordSettlementResult(
                settlementReceipt(received, release.command(), true));
        PublicId sellerWallet = holds.releasedWalletOf(TENANT, settled.orderId()).orElseThrow();
        PublicId caseId = fileAndRuleFullRefund(settled);
        SettlementSubmission refund = service.executeArbitration(new ExecuteArbitration(TENANT,
                settled.orderId(), caseId, "按裁决退款", "t"), admin).orElseThrow();

        // 资金侧判 REJECTED：卖家钱包余额不足（钱已提现）。
        service.refundRejected(new RefundRejection(TENANT, settled.orderId(), refund.command().payerAccountId(),
                PRICE, PublicId.random(), "settlement-REJECTED", "t"));
        assertThat(sellerDebts.outstandingOfWallet(TENANT, sellerWallet, Money.CNY))
                .as("V179 起不再把退款失败算成卖家欠款").isEqualTo(Money.ZERO_CNY);
        assertThat(notifications.templates()).as("退款没付出去必须通知到人")
                .contains("secondhand.refund.failed");

        // 队列复位重排会再回执一次：重复通知，但不产生任何台账行。
        service.refundRejected(new RefundRejection(TENANT, settled.orderId(), refund.command().payerAccountId(),
                PRICE, PublicId.random(), "settlement-REJECTED", "t"));
        assertThat(sellerDebts.outstandingOfWallet(TENANT, sellerWallet, Money.CNY)).isEqualTo(Money.ZERO_CNY);

        // 退款最终成交 → 台账仍为零（没有历史欠款可冲销）。
        service.confirmRefund(new RefundReceipt(TENANT, settled.orderId(), caseId, PRICE, "refund-v177", "t"));
        assertThat(sellerDebts.outstandingOfWallet(TENANT, sellerWallet, Money.CNY)).isEqualTo(Money.ZERO_CNY);

        // 担保户出款被拒不记欠款：钱还在平台手上，记成卖家个人债会把平台的账错算到他头上。
        SecondhandOrder shipped = service.ship(shipCmd(pay(placed(PRICE))), seller);
        PublicId notPayoutCase = fileAndRuleFullRefund(shipped);
        SettlementSubmission escrowRefund = service.executeArbitration(new ExecuteArbitration(TENANT,
                shipped.orderId(), notPayoutCase, "按裁决退款", "t"), admin).orElseThrow();
        assertThat(escrowRefund.command().payerAccountId()).isEqualTo(holdingAccount);
        service.refundRejected(new RefundRejection(TENANT, shipped.orderId(),
                escrowRefund.command().payerAccountId(), PRICE, PublicId.random(), "settlement-REJECTED", "t"));
        assertThat(debts.size()).as("担保户退款被拒同样不记欠款").isZero();
    }

    @Test
    @DisplayName("0 天冻结：已放款仍能识别卖家钱包，但没有售后窗口，退款裁决在立案阶段明确拒绝")
    void zeroDayHoldRejectsPostCompletionRefundBeforeExecution() {
        PayoutHoldFakes.Settings holdSettings = new PayoutHoldFakes.Settings();
        holdSettings.save(TENANT, com.feige.v2.commerce.domain.policy.SecondhandPayoutHoldSettings.of(0),
                adminId, T0);
        PayoutHoldFakes.Holds holdRows = new PayoutHoldFakes.Holds();
        service.setPayoutHolds(new SecondhandPayoutHoldService(
                holdSettings, holdRows, (tenantId, orderId) -> false));
        SecondhandOrder received = service.confirmReceipt(
                receipt(service.ship(shipCmd(pay(placed(PRICE))), seller)), buyer);
        SettlementSubmission release = service.releaseEscrow(release(received), seller);
        SecondhandOrder settled = service.recordSettlementResult(
                settlementReceipt(received, release.command(), true));
        assertThat(holdRows.find(TENANT, settled.orderId())).isEmpty();
        SecondhandOrder filed = service.fileArbitration(new FileArbitration(TENANT, settled.orderId(), sellerId,
                "0 天窗口外要求退款", "t"), buyer);
        PublicId caseId = filed.arbitrations().get(0).caseId();
        service.submitArbitrationEvidence(new SubmitArbitrationEvidence(TENANT, filed.orderId(), caseId,
                PublicId.random().value(), "实物照片", "t"), buyer);

        assertDenied(() -> service.ruleArbitration(new RuleArbitration(TENANT, filed.orderId(), caseId,
                        ArbitrationCase.Ruling.REFUND_FULL, PRICE, "ARBITRATION-ZERO-DAY", "支持全额退款", "t"), admin),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).isEmpty();
    }

    @Test
    @DisplayName("到账期结束后裁决退款被拒：平台只调解，不强制从卖家账户扣钱（V179）")
    void refundAfterArrivalWindowIsDenied() {
        PayoutHoldFakes.Holds holdRows = new PayoutHoldFakes.Holds();
        SecondhandPayoutHoldService holds = new SecondhandPayoutHoldService(
                new PayoutHoldFakes.Settings(), holdRows, (tenantId, orderId) -> false);
        service.setPayoutHolds(holds);

        SecondhandOrder received = service.confirmReceipt(
                receipt(service.ship(shipCmd(pay(placed(PRICE))), seller)), buyer);
        SettlementSubmission release = service.releaseEscrow(release(received), seller);
        SecondhandOrder settled = service.recordSettlementResult(
                settlementReceipt(received, release.command(), true));
        // 到账期内立案并裁决（此时钱还冻在卖家钱包里，退款天经地义）。
        PublicId caseId = fileAndRuleFullRefund(settled);
        // 到账期走完（默认 1 天）：卖家已可提现，平台不再强制退款。
        time.advance(Duration.ofDays(2));

        assertThatThrownBy(() -> service.executeArbitration(new ExecuteArbitration(TENANT,
                settled.orderId(), caseId, "按裁决退款", "t"), admin))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.TRADE_STATE_TRANSITION_DENIED);
    }

    @Test
    @DisplayName("没放款的单裁决退款仍从担保持有户出（V176 不改旧口径）")
    void refundBeforePayoutStillLeavesEscrow() {
        SecondhandPayoutHoldService holds = new SecondhandPayoutHoldService(
                new PayoutHoldFakes.Settings(), new PayoutHoldFakes.Holds(), (tenantId, orderId) -> false);
        service.setPayoutHolds(holds);

        SecondhandOrder shipped = service.ship(shipCmd(pay(placed(PRICE))), seller);
        PublicId caseId = fileAndRuleFullRefund(shipped);
        SettlementSubmission refund = service.executeArbitration(new ExecuteArbitration(TENANT,
                shipped.orderId(), caseId, "按裁决退款", "t"), admin).orElseThrow();
        assertThat(refund.command().payerAccountId())
                .as("未放款的单退款仍从担保持有户出").isEqualTo(holdingAccount);
        assertThat(holds.releasedWalletOf(TENANT, shipped.orderId())).isEmpty();
    }

    /** 立案 → 举证 → 裁决全额退款 → 卖家登记退货，返回案号（退款命令的幂等键要用它）。 */
    private PublicId fileAndRuleFullRefund(SecondhandOrder order) {
        SecondhandOrder filed = service.fileArbitration(new FileArbitration(TENANT, order.orderId(), sellerId,
                "货物与描述不符，要求全额退款", "t"), buyer);
        PublicId caseId = filed.arbitrations().get(0).caseId();
        service.submitArbitrationEvidence(new SubmitArbitrationEvidence(TENANT, filed.orderId(), caseId,
                PublicId.random().value(), "实物照片", "t"), buyer);
        service.ruleArbitration(new RuleArbitration(TENANT, filed.orderId(), caseId,
                ArbitrationCase.Ruling.REFUND_FULL, PRICE, "ARBITRATION-V176", "支持全额退款", "t"), admin);
        // 裁决退款的前置事实是"货已全部退回"（executeArbitration 的领域闸），由卖家登记。
        service.returnGoods(new ReturnGoods(TENANT, filed.orderId(), null, "t"), seller);
        return caseId;
    }

    @Test
    @DisplayName("仲裁举证只接受已锁定的本人媒体；拒绝后案卷与版本不变")
    void arbitrationEvidenceRequiresOwnedMediaBeforeCommit() {
        SecondhandOrder paid = pay(placed(PRICE));
        SecondhandOrder filed = service.fileArbitration(new FileArbitration(TENANT, paid.orderId(), sellerId,
                "举证媒体校验", "t"), buyer);
        PublicId caseId = filed.arbitrations().get(0).caseId();
        PublicId mediaId = PublicId.random();
        AtomicInteger checks = new AtomicInteger();
        service.setArbitrationEvidenceMedia((tenantId, uploaderId, checkedId) -> {
            assertThat(tenantId).isEqualTo(TENANT);
            assertThat(uploaderId).isEqualTo(buyerId);
            assertThat(checkedId).isEqualTo(mediaId);
            checks.incrementAndGet();
            throw ErrorCode.MEDIA_REJECTED.of("媒体不可用");
        });

        assertDenied(() -> service.submitArbitrationEvidence(new SubmitArbitrationEvidence(TENANT,
                filed.orderId(), caseId, mediaId.value(), "实物照片", "t"), buyer), ErrorCode.MEDIA_REJECTED);
        assertThat(checks).hasValue(1);
        assertThat(orders.findById(filed.orderId()).orElseThrow().version()).isEqualTo(filed.version());
        assertThat(orders.findById(filed.orderId()).orElseThrow().arbitration(caseId).orElseThrow().evidences())
                .isEmpty();
        assertDenied(() -> service.submitArbitrationEvidence(new SubmitArbitrationEvidence(TENANT,
                filed.orderId(), caseId, "oss://legacy/path.jpg", "绕过媒体校验", "t"), buyer),
                ErrorCode.VALIDATION_FAILED);
        assertThat(checks).hasValue(1);
    }

    @Test
    @DisplayName("已发货不得绕过担保直接退款：申请/审核/取消/关闭全部被拒")
    void shippedOrderCannotBeRefundedDirectly() {
        SecondhandOrder shipped = service.ship(shipCmd(pay(placed(PRICE))), seller);

        assertDenied(() -> service.requestRefund(new RequestRefund(TENANT, shipped.orderId(),
                PublicId.random(), PRICE, "不想要了", null, "t"), buyer), ErrorCode.TRADE_ALREADY_SHIPPED);
        assertDenied(() -> service.approveRefund(new ApproveRefund(TENANT, shipped.orderId(),
                PublicId.random(), PRICE, "APPROVAL-1", "客服同意", "t"), admin), ErrorCode.TRADE_ALREADY_SHIPPED);
        assertDenied(() -> service.cancel(new CancelOrder(TENANT, shipped.orderId(), "APPROVAL-1", "买家反悔",
                "t"), buyer), ErrorCode.TRADE_ALREADY_SHIPPED);
        assertDenied(() -> service.close(new CloseOrder(TENANT, shipped.orderId(), "APPROVAL-1", "运营关闭",
                "t"), admin), ErrorCode.TRADE_STATE_TRANSITION_DENIED);

        SecondhandOrder unchanged = orders.findById(shipped.orderId()).orElseThrow();
        assertThat(unchanged.orderState()).isEqualTo(TradeOrderState.SHIPPED);
        assertThat(unchanged.paymentState()).isEqualTo(PaymentState.PAID);
        assertThat(unchanged.escrowState()).isEqualTo(TradeEscrowState.HELD);
        assertThat(settlements.accepted()).isEmpty();
    }

    @Test
    @DisplayName("裁决退款是唯一事后退款通道：裁决被记录、只能执行一次、终态唯一")
    void arbitrationIsTheOnlyPostShipmentRefundPath() {
        SecondhandOrder shipped = service.ship(shipCmd(pay(placed(PRICE))), seller);
        SecondhandOrder filed = service.fileArbitration(new FileArbitration(TENANT, shipped.orderId(),
                sellerId, "卖家描述不符，要求全额退款", "t"), buyer);
        PublicId caseId = filed.arbitrations().get(0).caseId();
        assertThat(filed.arbitrations()).hasSize(1);

        SecondhandOrder evidenced = service.submitArbitrationEvidence(new SubmitArbitrationEvidence(TENANT,
                filed.orderId(), caseId, PublicId.random().value(), "实物照片", "t"), buyer);
        assertThat(evidenced.arbitration(caseId).orElseThrow().evidences()).hasSize(1);

        SecondhandOrder ruled = service.ruleArbitration(new RuleArbitration(TENANT, filed.orderId(), caseId,
                ArbitrationCase.Ruling.REFUND_FULL, PRICE, "ARBITRATION-2026-0001", "支持全额退款", "t"), admin);
        assertThat(ruled.arbitration(caseId).orElseThrow().ruling()).isEqualTo(ArbitrationCase.Ruling.REFUND_FULL);
        // 未经裁决的退款申请仍被拒绝
        assertDenied(() -> service.approveRefund(new ApproveRefund(TENANT, filed.orderId(),
                PublicId.random(), PRICE, "AP-1", "跳过裁决", "t"), admin), ErrorCode.TRADE_ALREADY_SHIPPED);

        SecondhandOrder returned = service.returnGoods(new ReturnGoods(TENANT, filed.orderId(), null, "t"),
                seller);
        assertThat(returned.shippingState()).isEqualTo(TradeShippingState.RETURNED);

        SettlementSubmission refund = service.executeArbitration(new ExecuteArbitration(TENANT,
                returned.orderId(), caseId, "按裁决退款", "t"), admin).orElseThrow();
        assertThat(refund.command().businessEventId())
                .isEqualTo(returned.orderId().value() + ":ESCROW_REFUND:" + caseId.value());
        assertThat(refund.command().amount()).isEqualTo(PRICE);
        assertThat(refund.outcome()).isEqualTo(Outcome.ACCEPTED);

        SecondhandOrder refunded = service.confirmRefund(new RefundReceipt(TENANT, returned.orderId(), caseId,
                PRICE, "refund-msg-1", "t"));
        assertThat(refunded.paymentState()).isEqualTo(PaymentState.REFUNDED_FULL);
        assertThat(refunded.escrowState()).isEqualTo(TradeEscrowState.REFUNDED);
        assertThat(refunded.orderState()).isEqualTo(TradeOrderState.CANCELLED);
        assertThat(refunded.terminal()).isTrue();

        assertDenied(() -> service.executeArbitration(new ExecuteArbitration(TENANT, returned.orderId(),
                caseId, "重复执行", "t"), admin), ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        // 退款回执重放：订单已终态，第二次回执是纯幂等，不再产生第二笔退款
        SecondhandOrder replayed = service.confirmRefund(new RefundReceipt(TENANT, returned.orderId(), caseId, PRICE,
                "refund-msg-2", "t"));
        assertThat(replayed.version()).isEqualTo(refunded.version());
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).hasSize(1);

        List<StateMove> executed = audit.withAction("secondhand.arbitration-execute");
        assertThat(executed).hasSize(1);
        assertThat(executed.get(0).approvalRef()).isEqualTo(caseId.value());
        assertThat(executed.get(0).operatorRole()).isEqualTo(ActorRole.SCHOOL_ADMIN);
        assertThat(executed.get(0).paymentStateTo()).isEqualTo(PaymentState.REFUND_REQUESTED.name());
        assertThat(events.countOf(EventKind.SECONDHAND_REFUND_FINAL)).isEqualTo(1);
    }

    @Test
    @DisplayName("最近案号单一事实源：无争议为空、立案后指向本案、二案并存指向末件（裁决/举证寻址同口径）")
    void latestArbitrationCaseIdIsTheMostRecentlyFiledCase() {
        SecondhandOrder placed = placed(PRICE);
        assertThat(placed.arbitrations()).isEmpty();
        assertThat(placed.latestArbitrationCaseId()).as("无争议时没有可寻址的案号").isNull();

        SecondhandOrder shipped = service.ship(shipCmd(pay(placed)), seller);
        SecondhandOrder first = service.fileArbitration(new FileArbitration(TENANT, shipped.orderId(),
                sellerId, "商品与描述不符", "t"), buyer);
        PublicId firstCase = first.arbitrations().get(0).caseId();
        assertThat(first.latestArbitrationCaseId()).isEqualTo(firstCase);

        // 首案裁决后不再处于 FILED（hasOpenArbitration 为假）才允许二次立案；
        // 末项即"最近一件"——后台看到的案号必须和当事人举证的案号指向同一个案子。
        service.ruleArbitration(new RuleArbitration(TENANT, first.orderId(), firstCase,
                ArbitrationCase.Ruling.DISMISS_CLAIM, null, "ARBITRATION-2026-9101", "驳回", "t"), admin);
        SecondhandOrder second = service.fileArbitration(new FileArbitration(TENANT, first.orderId(),
                sellerId, "就同一单再次申诉", "t"), buyer);
        PublicId secondCase = second.arbitrations().getLast().caseId();
        assertThat(second.arbitrations()).hasSize(2);
        assertThat(second.latestArbitrationCaseId()).as("末项必须是最近立案的那一件").isEqualTo(secondCase);
        assertThat(second.latestArbitrationCaseId()).isNotEqualTo(firstCase);
    }

    @Test
    @DisplayName("支付超时只认扫描给的截止（2026-11-13 修正）：热值 10 分钟到了就关，不许等静态 30 分钟")
    void paymentTimeoutHonoursScanDeadline() {
        SecondhandOrder unpaid = placed(PRICE);
        Instant hotDeadline = unpaid.createdAt().plus(Duration.ofMinutes(10));
        // 12 分钟：已过热值 10 分钟，但还没到静态窗口 30 分钟——旧代码在这里静默放过，调度器要重试到 30 分钟
        time.advance(Duration.ofMinutes(12));

        Optional<SecondhandOrder> closed = service.applyTimeout(
                new TradeApplicationService.TimeoutTask(unpaid.orderId(), TENANT, TimeoutKind.PAYMENT_TIMEOUT,
                        hotDeadline), "t");
        assertThat(closed).as("扫描已按热值判定到期，apply 必须同源关单").isPresent();
        assertThat(closed.orElseThrow().orderState()).isEqualTo(TradeOrderState.CLOSED);

        // 反向：任务没带截止（热值上下文缺失）时仍回落静态窗口，此刻 30 分钟未到，不得关单
        SecondhandOrder stillOpen = placed(PRICE);
        Optional<SecondhandOrder> untouched = service.applyTimeout(
                new TradeApplicationService.TimeoutTask(stillOpen.orderId(), TENANT, TimeoutKind.PAYMENT_TIMEOUT,
                        null), "t");
        assertThat(untouched).as("deadline 为空才走静态回落，静态窗口未到不该关").isEmpty();
    }

    @Test
    @DisplayName("未收货不得放款；到期自动确认收货后系统才能放款")
    void releaseRequiresReceiptOrTimeoutAutoConfirm() {        SecondhandOrder shipped = service.ship(shipCmd(pay(placed(PRICE))), seller);

        assertDenied(() -> service.releaseEscrow(release(shipped), seller),
                ErrorCode.SETTLEMENT_NOT_ELIGIBLE);
        assertDenied(() -> service.confirmReceipt(receipt(shipped), stranger), ErrorCode.ACCESS_DENIED);
        assertDenied(() -> service.confirmReceipt(new ConfirmReceipt(TENANT, shipped.orderId(), null, null,
                "t"), admin), ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL);

        assertThat(service.dueTimeouts(TimeoutKind.AUTO_CONFIRM, new ScanQuery(null, 50)).items()).isEmpty();

        time.advance(AUTO_CONFIRM.plusSeconds(1));
        CursorPage<TimeoutTask> due = service.dueTimeouts(TimeoutKind.AUTO_CONFIRM, new ScanQuery(null, 50));
        assertThat(due.items()).hasSize(1);
        SecondhandOrder autoConfirmed = service.applyTimeout(due.items().get(0), "t").orElseThrow();
        assertThat(autoConfirmed.shippingState()).isEqualTo(TradeShippingState.RECEIVED);
        assertThat(autoConfirmed.orderState()).isEqualTo(TradeOrderState.COMPLETED);

        SettlementSubmission release = service.releaseEscrow(release(autoConfirmed), seller);
        assertThat(release.outcome()).isEqualTo(Outcome.ACCEPTED);
        assertThat(audit.withAction("secondhand.confirm-receipt")).singleElement().satisfies(move -> {
            assertThat(move.operatorRole()).isEqualTo(ActorRole.FINANCE_OPERATOR);
            assertThat(move.approvalRef()).startsWith("AUTO_CONFIRM:");
            assertThat(move.shippingStateTo()).isEqualTo(TradeShippingState.RECEIVED.name());
        });
    }

    @Test
    @DisplayName("支付超时端到端（2026-11-13）：接线热值 10 分钟后，扫描出任务、apply 就真把单关掉")
    void paymentTimeoutHotWindowEndToEnd() {
        // 只接支付窗口；发货/自动确认两条不接线（走静态），证明"各自独立热读"而不是共用一个开关
        service.setTradeDeadlines(new com.feige.v2.commerce.domain.support.TradeDeadlineSource() {
            @Override
            public java.util.Optional<Duration> paymentWindow() {
                return java.util.Optional.of(Duration.ofMinutes(10));
            }

            @Override
            public java.util.Optional<Duration> shipmentWindow() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<Duration> buyerAutoConfirmWindow() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<Duration> refundApproveWindow() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<Duration> ratingWindow() {
                return java.util.Optional.empty();
            }
        });
        SecondhandOrder unpaid = placed(PRICE);

        // 9 分钟：还在热值内，扫描不得出任务
        time.advance(Duration.ofMinutes(9));
        assertThat(service.dueTimeouts(TimeoutKind.PAYMENT_TIMEOUT, new ScanQuery(null, 50)).items())
                .as("热值 10 分钟内不得到期").isEmpty();

        // 11 分钟：过热值、未到静态 30 分钟。扫描出任务的 deadline 必须是 createdAt + 10m，apply 必须真关单
        time.advance(Duration.ofMinutes(2));
        CursorPage<TimeoutTask> due = service.dueTimeouts(TimeoutKind.PAYMENT_TIMEOUT, new ScanQuery(null, 50));
        assertThat(due.items()).as("过热值必须出任务").hasSize(1);
        assertThat(due.items().get(0).deadline())
                .as("任务截止必须来自热值，而不是静态 30 分钟").isEqualTo(unpaid.createdAt().plus(Duration.ofMinutes(10)));

        SecondhandOrder closed = service.applyTimeout(due.items().get(0), "t").orElseThrow();
        assertThat(closed.orderState()).isEqualTo(TradeOrderState.CLOSED);
    }

    @Test
    @DisplayName("买家自动确认窗口端到端：后台改成 30 天后，静态 10 天的第 11 天也不会替买家确认收货")
    void buyerAutoConfirmWindowEndToEnd() {
        service.setTradeDeadlines(new com.feige.v2.commerce.domain.support.TradeDeadlineSource() {
            @Override
            public java.util.Optional<Duration> paymentWindow() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<Duration> shipmentWindow() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<Duration> buyerAutoConfirmWindow() {
                return java.util.Optional.of(Duration.ofDays(30));
            }

            @Override
            public java.util.Optional<Duration> refundApproveWindow() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<Duration> ratingWindow() {
                return java.util.Optional.empty();
            }
        });
        SecondhandOrder shipped = service.ship(shipCmd(pay(placed(PRICE))), seller);

        // 第 11 天：静态口径（本机夹具 10 天）早该自动确认了，热值 30 天必须还在等买家
        time.advance(Duration.ofDays(11));
        assertThat(service.dueTimeouts(TimeoutKind.AUTO_CONFIRM, new ScanQuery(null, 50)).items())
                .as("设 30 天就 30 天，不能提前替买家确认收货").isEmpty();

        // 第 30 天 + 1 分钟：过热值。任务截止必须是发货时刻 + 30 天
        time.advance(Duration.ofDays(19).plusMinutes(1));
        CursorPage<TimeoutTask> due = service.dueTimeouts(TimeoutKind.AUTO_CONFIRM, new ScanQuery(null, 50));
        assertThat(due.items()).as("过热值必须出任务").hasSize(1);
        assertThat(due.items().get(0).deadline())
                .as("截止必须来自热值，而不是静态 10 天")
                .isEqualTo(shipped.shippedAt().plus(Duration.ofDays(30)));

        SecondhandOrder autoConfirmed = service.applyTimeout(due.items().get(0), "t").orElseThrow();
        assertThat(autoConfirmed.shippingState()).as("apply 必须真的确认收货").isEqualTo(TradeShippingState.RECEIVED);
        assertThat(autoConfirmed.orderState()).isEqualTo(TradeOrderState.COMPLETED);
    }

    @Test
    @DisplayName("退款自动审核窗口端到端（V187）：后台改成 2 小时后，90 分钟不出任务、2 小时才出，apply 真退款")
    void refundApproveWindowEndToEnd() {
        service.setTradeDeadlines(new com.feige.v2.commerce.domain.support.TradeDeadlineSource() {
            @Override
            public java.util.Optional<Duration> paymentWindow() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<Duration> shipmentWindow() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<Duration> buyerAutoConfirmWindow() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<Duration> refundApproveWindow() {
                return java.util.Optional.of(Duration.ofHours(2));
            }

            @Override
            public java.util.Optional<Duration> ratingWindow() {
                return java.util.Optional.empty();
            }
        });
        SecondhandOrder paid = pay(placed(PRICE));
        SecondhandOrder requested = service.requestRefund(new RequestRefund(TENANT, paid.orderId(),
                PublicId.random(), PRICE, "不想要了", null, "t-refund-window"), buyer);

        // 90 分钟：旧口径（静态 10 分钟）早该通过了，新口径必须还在等卖家
        time.advance(Duration.ofMinutes(90));
        assertThat(service.dueTimeouts(TimeoutKind.REFUND_AUTO_APPROVAL, new ScanQuery(null, 10)).items())
                .as("热值 2 小时内不得自动通过").isEmpty();

        // 121 分钟：过热值。任务截止必须是申请时刻 + 2h，而不是静态 10 分钟
        time.advance(Duration.ofMinutes(31));
        CursorPage<TimeoutTask> due = service.dueTimeouts(TimeoutKind.REFUND_AUTO_APPROVAL, new ScanQuery(null, 10));
        assertThat(due.items()).as("过热值必须出任务").hasSize(1);
        assertThat(due.items().get(0).deadline())
                .as("任务截止必须来自热值").isEqualTo(requested.cancelledAt().plus(Duration.ofHours(2)));

        SecondhandOrder refunded = service.applyTimeout(due.items().get(0), "t").orElseThrow();
        assertThat(settlements.submissionCount(SettlementKind.ESCROW_REFUND))
                .as("apply 必须真的投出退款命令，而不是只挑出任务").isEqualTo(1);
        assertThat(refunded.refundInFlight()).as("聚合进入退款在途").isTrue();
    }

    @Test
    @DisplayName("退款自动审核设 0：不自动通过，扫描空页（卖家的单不会被系统替他退款）")
    void refundApproveWindowZeroDisablesAutoApproval() {
        service.setTradeDeadlines(new com.feige.v2.commerce.domain.support.TradeDeadlineSource() {
            @Override
            public java.util.Optional<Duration> paymentWindow() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<Duration> shipmentWindow() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<Duration> buyerAutoConfirmWindow() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<Duration> refundApproveWindow() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<Duration> ratingWindow() {
                return java.util.Optional.empty();
            }
        });
        SecondhandOrder paid = pay(placed(PRICE));
        service.requestRefund(new RequestRefund(TENANT, paid.orderId(), PublicId.random(), PRICE, "不想要了", null,
                "t-refund-off"), buyer);

        time.advance(Duration.ofHours(3));
        assertThat(service.dueTimeouts(TimeoutKind.REFUND_AUTO_APPROVAL, new ScanQuery(null, 10)).items())
                .as("设 0 = 不自动通过：3 小时后仍不得替卖家退款").isEmpty();
    }

    @Test
    @DisplayName("有未执行完毕的仲裁案不得申请放款（D-FA-011）：钱去向未定，先让裁决收敛")
    void releaseDeniedWhileArbitrationFiled() {
        SecondhandOrder shipped = service.ship(shipCmd(pay(placed(PRICE))), seller);
        service.fileArbitration(new FileArbitration(TENANT, shipped.orderId(), sellerId,
                "描述不符，走仲裁", "t"), buyer);
        SecondhandOrder received = service.confirmReceipt(receipt(shipped), buyer);

        assertDenied(() -> service.releaseEscrow(release(received), seller), ErrorCode.SETTLEMENT_NOT_ELIGIBLE);
    }

    @Test
    @DisplayName("已裁决未执行的仲裁案同样拦放款（D-FA-011）：放款后再执行裁决=两头出账")
    void releaseDeniedWhileRulingNotYetExecuted() {
        SecondhandOrder shipped = service.ship(shipCmd(pay(placed(PRICE))), seller);
        SecondhandOrder filed = service.fileArbitration(new FileArbitration(TENANT, shipped.orderId(), sellerId,
                "部分破损，走仲裁", "t"), buyer);
        PublicId caseId = filed.arbitrations().get(0).caseId();
        SecondhandOrder ruled = service.ruleArbitration(new RuleArbitration(TENANT, filed.orderId(), caseId,
                ArbitrationCase.Ruling.REFUND_PARTIAL, Money.ofCnyMinor(3_000L), "ARBITRATION-2026-0044",
                "部分支持", "t"), admin);
        assertThat(ruled.arbitration(caseId).orElseThrow().executed()).isFalse();
        SecondhandOrder received = service.confirmReceipt(receipt(shipped), buyer);

        assertDenied(() -> service.releaseEscrow(release(received), seller), ErrorCode.SETTLEMENT_NOT_ELIGIBLE);
    }

    @Test
    @DisplayName("已放款订单缺少有效售后窗口时不得退款；领域层仍拒绝错误指定担保池出款（D-FA-011 深防御）")
    void ruledRefundDeniedAfterSettlement() {
        // 直构聚合（模拟遗留形态/库内直改的行）：订单已 COMPLETED+SETTLED+RELEASED，但还挂着一个
        // FILED 的仲裁案。应用层因没有有效冻结台账而拒绝退款裁决；领域层独立拒绝把 RELEASED
        // 订单的退款错误指定到共享担保池，防止调用方绕过卖家钱包资金源。
        PublicId caseId = PublicId.random();
        Instant t0 = Instant.parse("2026-09-18T08:00:00Z");
        SecondhandOrder settledWithCase = new SecondhandOrder(PublicId.random(), TENANT, "NO-DFA011-1",
                PublicId.random(), sellerId, buyerId, "仲裁与放款赛跑的订单", PRICE, PRICE,
                Money.ofCnyMinor(0L), PublicId.random(), PublicId.random(), TradeOrderState.COMPLETED,
                PaymentState.PAID, TradeShippingState.RECEIVED, TradeEscrowState.RELEASED,
                SettlementState.SETTLED, t0, t0, t0, t0, t0, null, null, 1L,
                List.of(new ArbitrationCase(caseId, buyerId, sellerId, "收货后才发现质量问题",
                        ArbitrationCase.State.FILED, null, null, t0, t0.plus(Duration.ofDays(7)),
                        null, null, null, List.of(), 1L)), null, null, null, null, null, null, null, null, null);
        orders.put(settledWithCase);

        Supervision arbitrator = Supervision.bySystem(policy.systemOperatorId(), "部分支持",
                "ARBITRATION-2026-0045", t0);
        SecondhandOrder ruled = settledWithCase.ruleArbitration(caseId, ArbitrationCase.Ruling.REFUND_PARTIAL,
                Money.ofCnyMinor(3_000L), arbitrator, TradeOrderState.COMPLETED, settledWithCase.version());
        Supervision executor = Supervision.bySystem(policy.systemOperatorId(), "执行裁决退款", caseId.value(), t0);
        assertDenied(() -> ruled.executeArbitration(caseId,
                        new SecondhandOrder.RefundTicket(caseId, Money.ofCnyMinor(3_000L), "执行裁决退款"),
                        executor, ruled.orderState(), ruled.version(), false),
                ErrorCode.SETTLEMENT_ALREADY_DONE);

        assertDenied(() -> service.ruleArbitration(new RuleArbitration(TENANT, settledWithCase.orderId(), caseId,
                        ArbitrationCase.Ruling.REFUND_PARTIAL, Money.ofCnyMinor(3_000L), "ARBITRATION-2026-0045",
                        "部分支持", "t"), admin),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).isEmpty();
    }

    @Test
    @DisplayName("重复完成与已终态再迁移一律被拒绝，终态唯一")
    void terminalOrderRejectsEveryFurtherTransition() {
        SecondhandOrder settled = settle();
        assertThat(settled.orderState()).isEqualTo(TradeOrderState.COMPLETED);
        assertThat(settled.terminal()).isTrue();

        assertDenied(() -> service.ship(shipCmd(settled), seller), ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertDenied(() -> service.confirmReceipt(receipt(settled), buyer),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertDenied(() -> service.requestRefund(new RequestRefund(TENANT, settled.orderId(),
                PublicId.random(), Money.ofCnyMinor(1L), "还想退", null, "t"), buyer),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertDenied(() -> service.cancel(new CancelOrder(TENANT, settled.orderId(), null, "取消", "t"), buyer),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertDenied(() -> service.close(new CloseOrder(TENANT, settled.orderId(), "AP-CLOSE", "关闭", "t"), admin),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertDenied(() -> service.reprice(new Reprice(TENANT, settled.orderId(), Money.ofCnyMinor(1L), "t"),
                seller), ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        // V179 起终态唯一仍成立，但"再吵一次"是售后台账的合法动作（到账期内=售后投诉，到账期外=调解申请），
        // 它不改订单事实，所以不再列入"终态再迁移"；退款与否由裁决/执行两处的到账期闸判。

        SecondhandOrder stillSettled = orders.findById(settled.orderId()).orElseThrow();
        assertThat(stillSettled.settlementState()).isEqualTo(SettlementState.SETTLED);
        assertThat(stillSettled.escrowState()).isEqualTo(TradeEscrowState.RELEASED);
        assertThat(stillSettled.version()).isEqualTo(settled.version());

        // 退货登记不再属于"终态再迁移"（V176）：放款后裁决全额退款的前置事实就是"货已退回"，
        // 它只推进物流轴，完成事实与担保/结算事实原封不动。
        SecondhandOrder returned = service.returnGoods(new ReturnGoods(TENANT, settled.orderId(), null, "t"),
                seller);
        assertThat(returned.shippingState()).isEqualTo(TradeShippingState.RETURNED);
        assertThat(returned.orderState()).isEqualTo(TradeOrderState.COMPLETED);
        assertThat(returned.escrowState()).isEqualTo(TradeEscrowState.RELEASED);
        assertThat(returned.settlementState()).isEqualTo(SettlementState.SETTLED);
    }

    @Test
    @DisplayName("退款累计不得超过实付；全额退款后进入唯一终态")
    void refundsCannotExceedPaidAmount() {
        SecondhandOrder paid = pay(placed(PRICE));

        assertDenied(() -> service.requestRefund(new RequestRefund(TENANT, paid.orderId(), PublicId.random(),
                PRICE.add(Money.ofCnyMinor(1L)), "超退", null, "t"), buyer), ErrorCode.REFUND_EXCEEDS_PAID);

        PublicId firstTicket = PublicId.random();
        service.requestRefund(new RequestRefund(TENANT, paid.orderId(), firstTicket, Money.ofCnyMinor(6_000L),
                "尺码不合适", null, "t"), buyer);
        service.approveRefund(new ApproveRefund(TENANT, paid.orderId(), firstTicket, Money.ofCnyMinor(6_000L),
                null, "卖家同意", "t"), seller);
        SecondhandOrder partial = service.confirmRefund(new RefundReceipt(TENANT, paid.orderId(), firstTicket,
                Money.ofCnyMinor(6_000L), "refund-1", "t"));
        assertThat(partial.paymentState()).isEqualTo(PaymentState.REFUNDED_PARTIAL);
        assertThat(partial.refundable()).isEqualTo(Money.ofCnyMinor(4_000L));
        assertThat(partial.escrowState()).isEqualTo(TradeEscrowState.HELD);

        assertDenied(() -> service.requestRefund(new RequestRefund(TENANT, paid.orderId(), PublicId.random(),
                Money.ofCnyMinor(4_001L), "还想多退", null, "t"), buyer), ErrorCode.REFUND_EXCEEDS_PAID);

        PublicId secondTicket = PublicId.random();
        service.requestRefund(new RequestRefund(TENANT, paid.orderId(), secondTicket,
                Money.ofCnyMinor(4_000L), "剩余部分", null, "t"), buyer);
        service.approveRefund(new ApproveRefund(TENANT, paid.orderId(), secondTicket,
                Money.ofCnyMinor(4_000L), null, "卖家同意", "t"), seller);
        SecondhandOrder full = service.confirmRefund(new RefundReceipt(TENANT, paid.orderId(), secondTicket,
                Money.ofCnyMinor(4_000L), "refund-2", "t"));
        assertThat(full.paymentState()).isEqualTo(PaymentState.REFUNDED_FULL);
        assertThat(full.escrowState()).isEqualTo(TradeEscrowState.REFUNDED);
        assertThat(full.refundable()).isEqualTo(Money.ZERO_CNY);

        assertDenied(() -> service.requestRefund(new RequestRefund(TENANT, paid.orderId(), PublicId.random(),
                Money.ofCnyMinor(1L), "第三笔", null, "t"), buyer), ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertDenied(() -> service.releaseEscrow(release(full), seller), ErrorCode.SETTLEMENT_NOT_ELIGIBLE);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).hasSize(2);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_RELEASE)).isEmpty();
    }

    @Test
    @DisplayName("0 元免费送：终态一致，且既不能放款也不能退款")
    void freeGiftOrderNeverTouchesMoney() {
        SecondhandOrder placed = placed(Money.ZERO_CNY);
        assertDenied(() -> service.ship(new ShipOrder(TENANT, placed.orderId(), "EXPRESS", "SF123",
                null, null, "t"), seller), ErrorCode.VALIDATION_FAILED);
        assertDenied(() -> service.ship(new ShipOrder(TENANT, placed.orderId(), "ERRAND", null,
                null, null, "t"), seller), ErrorCode.VALIDATION_FAILED);
        SecondhandOrder shipped = service.ship(new ShipOrder(TENANT, placed.orderId(), "CAMPUS_PICKUP", null,
                null, null, "t"), seller);
        SecondhandOrder completed = service.confirmReceipt(receipt(shipped), buyer);

        assertThat(completed.orderState()).isEqualTo(TradeOrderState.COMPLETED);
        assertThat(completed.paymentState()).isEqualTo(PaymentState.UNPAID);
        assertThat(completed.escrowState()).isEqualTo(TradeEscrowState.NONE);
        assertThat(completed.settlementState()).isEqualTo(SettlementState.NOT_SETTLED);

        assertDenied(() -> service.releaseEscrow(release(completed), seller),
                ErrorCode.SETTLEMENT_NOT_ELIGIBLE);
        assertDenied(() -> service.requestRefund(new RequestRefund(TENANT, completed.orderId(),
                PublicId.random(), Money.ofCnyMinor(1L), "想退款", null, "t"), buyer),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertThat(settlements.accepted()).isEmpty();

        Supervision system = Supervision.bySystem(policy.systemOperatorId(), "回执", "r", time.now());
        assertDenied(() -> completed.confirmPayment(new SecondhandOrder.PaymentConfirmation(PublicId.random(),
                Money.ofCnyMinor(1L), payerAccount, holdingAccount, time.now()), system,
                TradeOrderState.COMPLETED, completed.version()), ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        // 状态组合不变量：0 元订单不可能持有担保资金
        assertDenied(() -> new SecondhandOrder(completed.orderId(), TENANT, completed.orderNo(), listingId, sellerId,
                buyerId, "免费送", Money.ZERO_CNY, Money.ZERO_CNY, Money.ZERO_CNY, null, null,
                TradeOrderState.RESERVED, PaymentState.UNPAID, TradeShippingState.NOT_SHIPPED,
                TradeEscrowState.HELD, SettlementState.NOT_SETTLED, T0, null, null, null, null, null, null, 1L,
                List.of(), null, null, null, null, null, null, null, null, null), ErrorCode.TRADE_STATE_TRANSITION_DENIED);
    }

    @Test
    @DisplayName("全额专题补贴不会把原本收费的商品识别为免费赠送")
    void fullySubsidizedPaidListingIsNotAFreeGift() {
        SecondhandOrder order = SecondhandOrder.open(new SecondhandOrder.NewOrder(
                PublicId.random(), TENANT, "SH-FULL-SUBSIDY", listingId, sellerId, buyerId,
                "全额补贴商品", Money.ZERO_CNY, T0, null, null, false, null));

        assertThat(order.price()).isEqualTo(Money.ZERO_CNY);
        assertThat(order.paymentRequired()).isFalse();
        assertThat(order.freeGift()).isFalse();
        assertThat(order.giftClaimDeadlineAt()).isNull();

        SecondhandOrder reserved = order.reserve(TradeOrderState.CREATED, order.version(), T0);
        SecondhandOrder shipped = reserved.markShipped(
                new SecondhandOrder.ShipmentProof("CAMPUS_PICKUP", null, null, T0),
                Supervision.byParty(sellerId, ActorRole.STUDENT, "卖家交付", T0),
                TradeOrderState.RESERVED, reserved.version());
        SecondhandOrder completed = shipped.confirmReceipt(
                Supervision.byParty(buyerId, ActorRole.STUDENT, "买家确认收货", T0),
                TradeOrderState.SHIPPED, shipped.version());
        SecondhandOrder settled = completed.confirmSubsidySettlement(
                completed.orderId().value() + ":SECONDHAND_SUBSIDY_PAYOUT",
                Supervision.bySystem(adminId, "内部补贴拨付", "subsidy-payout", T0),
                TradeOrderState.COMPLETED, completed.version());

        assertThat(settled.orderState()).isEqualTo(TradeOrderState.COMPLETED);
        assertThat(settled.escrowState()).isEqualTo(TradeEscrowState.NONE);
        assertThat(settled.settlementState()).isEqualTo(SettlementState.SETTLED);
    }

    @Test
    @DisplayName("赠送领取超时使用独立配置，到期关闭并释放库存，重复投递保持幂等")
    void freeGiftClaimTimeoutClosesAndReleasesReservation() {
        SecondhandTradeNodeSettingsService nodes = nodeSettings(7, 2);
        service.setTradeNodeSettings(nodes);
        orders.giftClaimHours(TENANT, 2);
        SecondhandOrder gift = placed(Money.ZERO_CNY);
        assertThat(gift.freeGift()).isTrue();
        assertThat(reservations.available(listingId)).isZero();

        time.advance(Duration.ofHours(2));
        List<TimeoutTask> due = service.dueTimeouts(TimeoutKind.FREE_GIFT_CLAIM_TIMEOUT,
                new ScanQuery(null, 50)).items();
        assertThat(due).hasSize(1);
        assertThat(due.getFirst().deadline()).isEqualTo(gift.createdAt().plus(Duration.ofHours(2)));
        assertThat(service.dueTimeouts(TimeoutKind.PAYMENT_TIMEOUT, new ScanQuery(null, 50)).items())
                .as("赠送单不能进入普通付款超时队列").isEmpty();

        SecondhandOrder closed = service.applyTimeout(due.getFirst(), "gift-timeout").orElseThrow();
        assertThat(closed.orderState()).isEqualTo(TradeOrderState.CLOSED);
        assertThat(reservations.available(listingId)).isEqualTo(1);
        assertThat(service.applyTimeout(due.getFirst(), "gift-timeout-replay")).isEmpty();
        assertThat(reservations.available(listingId)).isEqualTo(1);
    }

    @Test
    @DisplayName("条件迁移：版本或期望状态不符一律拒绝；并发写只有 CAS 成功者生效")
    void conditionalMoveAndVersionCasAreEnforced() {
        SecondhandOrder placed = placed(PRICE);
        Supervision sellerSupervision = Supervision.byParty(sellerId, ActorRole.STUDENT, "发货", time.now());
        SecondhandOrder.ShipmentProof proof = new SecondhandOrder.ShipmentProof("SF", "SF-0", null, time.now());

        assertDenied(() -> placed.markShipped(proof, sellerSupervision, TradeOrderState.PAID, placed.version()),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertDenied(() -> placed.markShipped(proof, sellerSupervision, TradeOrderState.RESERVED,
                placed.version() + 7), ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        // 未付款不得发货
        assertDenied(() -> placed.markShipped(proof, sellerSupervision, TradeOrderState.RESERVED, placed.version()),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);

        // 并发抢写：两个写入者基于同一快照迁移，只有 CAS 成功者能落库
        SecondhandOrder paid = pay(placed);
        SecondhandOrder winner = paid.markShipped(new SecondhandOrder.ShipmentProof("SF", "SF-win", null, time.now()),
                sellerSupervision, TradeOrderState.PAID, paid.version());
        assertThat(orders.compareAndSet(winner, TradeOrderState.PAID, paid.version())).isTrue();
        SecondhandOrder loser = paid.markShipped(new SecondhandOrder.ShipmentProof("SF", "SF-lose", null, time.now()),
                sellerSupervision, TradeOrderState.PAID, paid.version());
        assertThat(orders.compareAndSet(loser, TradeOrderState.PAID, paid.version())).isFalse();
        assertDenied(() -> service.ship(new ShipOrder(TENANT, paid.orderId(), "SF", "SF-late", null, null, "t"),
                seller),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);

        SecondhandOrder stored = orders.findById(paid.orderId()).orElseThrow();
        assertThat(stored.orderState()).isEqualTo(TradeOrderState.SHIPPED);
        assertThat(stored.version()).isEqualTo(winner.version());
        assertThat(audit.withAction("secondhand.ship")).isEmpty();
    }

    @Test
    @DisplayName("下单与支付回执都受幂等键保护；与支付事实不符的通知不得推进状态")
    void placementAndPaymentAreIdempotent() {
        reservations.stock(listingId, 3);
        PlaceSecondhandOrder command = new PlaceSecondhandOrder(TENANT, listingId, sellerId, buyerId, "考研资料",
                PRICE, 1, "t", null, null);
        IdempotencyKey key = IdempotencyKey.of("place-key-0001");
        SecondhandOrder first = service.placeOrder(command, buyer, key);
        SecondhandOrder replay = service.placeOrder(command, buyer, key);

        assertThat(replay.orderId()).isEqualTo(first.orderId());
        assertThat(orders.all()).hasSize(1);
        assertThat(audit.withAction("secondhand.place")).hasSize(1);
        assertThat(reservations.available(listingId)).isEqualTo(2);

        PublicId paymentId = PublicId.random();
        payments.recordPayment(paymentId, first.orderId(), TENANT, PRICE, payerAccount, holdingAccount, time.now());
        String messageId = "payment-msg-1";
        SecondhandOrder paid = service.consumePaymentSucceeded(new PaymentSucceededNotice(TENANT,
                first.orderId(), paymentId, PRICE, messageId, "t"));
        SecondhandOrder replayed = service.consumePaymentSucceeded(new PaymentSucceededNotice(TENANT,
                first.orderId(), paymentId, PRICE, messageId, "t"));

        assertThat(paid.paymentState()).isEqualTo(PaymentState.PAID);
        assertThat(replayed.version()).isEqualTo(paid.version());
        assertThat(audit.withAction("secondhand.payment-consumed")).hasSize(1);

        // 金额与支付事实不符、或事实根本不存在的通知，一律不得推进状态
        SecondhandOrder waiting = placed(PRICE);
        PublicId forged = PublicId.random();
        payments.recordPayment(forged, waiting.orderId(), TENANT, PRICE.add(Money.ofCnyMinor(100L)), payerAccount,
                holdingAccount, time.now());
        assertDenied(() -> service.consumePaymentSucceeded(new PaymentSucceededNotice(TENANT,
                waiting.orderId(), forged, PRICE, "payment-msg-forged", "t")),
                ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH);
        assertDenied(() -> service.consumePaymentSucceeded(new PaymentSucceededNotice(TENANT,
                waiting.orderId(), PublicId.random(), PRICE, "payment-msg-unknown", "t")),
                ErrorCode.PAYMENT_CALLBACK_UNKNOWN_ORDER);
        assertThat(orders.findById(waiting.orderId())).map(SecondhandOrder::paymentState)
                .contains(PaymentState.UNPAID);
        assertThat(pay(waiting).paymentState()).isEqualTo(PaymentState.PAID);
    }

    @Test
    @DisplayName("管理员强制迁移必须带审批引用并落审计；跨租户口径被拒绝")
    void adminForcedMovesAreApprovedAndAudited() {
        SecondhandOrder shipped = service.ship(shipCmd(pay(placed(PRICE))), seller);
        assertDenied(() -> service.confirmReceipt(new ConfirmReceipt(TENANT, shipped.orderId(), null,
                "运营判断已收货", "t"), admin), ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL);

        SecondhandOrder forced = service.confirmReceipt(new ConfirmReceipt(TENANT, shipped.orderId(),
                "TICKET-9527", "运营判断已收货", "t"), admin);
        StateMove move = audit.withAction("secondhand.confirm-receipt").get(0);
        assertThat(move.operatorRole()).isEqualTo(ActorRole.SCHOOL_ADMIN);
        assertThat(move.operatorId()).isEqualTo(adminId);
        assertThat(move.approvalRef()).isEqualTo("TICKET-9527");
        assertThat(move.orderStateTo()).isEqualTo(TradeOrderState.COMPLETED.name());
        assertThat(move.escrowStateTo()).isEqualTo(TradeEscrowState.RELEASE_READY.name());
        assertThat(forced.orderState()).isEqualTo(TradeOrderState.COMPLETED);

        assertDenied(() -> service.approveRefund(new ApproveRefund(TENANT, forced.orderId(),
                PublicId.random(), PRICE, "TICKET-9528", "直接退", "t"), admin), ErrorCode.TRADE_ALREADY_SHIPPED);

        assertDenied(() -> service.ship(new ShipOrder(43L, forced.orderId(), "SF", "SF9", null, "AP", "t"), admin),
                ErrorCode.RESOURCE_NOT_FOUND);
        assertThat(orders.findByIdInTenant(forced.orderId(), 43L))
                .as("跨校与不存在统一返回空，写入口不得泄露订单是否存在").isEmpty();
    }

    @Test
    @DisplayName("未付款可关闭并释放库存；已付款只能取消并立刻投递退款命令")
    void unpaidClosesAndPaidCancelsWithRefundIntent() {
        SecondhandOrder placed = placed(PRICE);
        SecondhandOrder closed = service.close(new CloseOrder(TENANT, placed.orderId(), null, "买家不要了", "t"),
                buyer);
        assertThat(closed.orderState()).isEqualTo(TradeOrderState.CLOSED);
        assertThat(closed.paymentState()).isEqualTo(PaymentState.UNPAID);
        assertThat(reservations.available(listingId)).isEqualTo(1);
        assertDenied(() -> service.cancel(new CancelOrder(TENANT, placed.orderId(), null, "再取消", "t"), buyer),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);

        SecondhandOrder paid = pay(placed(PRICE));
        SecondhandOrder cancelled = service.cancel(new CancelOrder(TENANT, paid.orderId(), null, "拍错了", "t"),
                buyer);
        assertThat(cancelled.orderState()).isEqualTo(TradeOrderState.CANCELLED);
        assertThat(cancelled.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).hasSize(1);
        assertDenied(() -> service.close(new CloseOrder(TENANT, cancelled.orderId(), "AP-CLOSE", "改成关闭", "t"),
                admin), ErrorCode.TRADE_STATE_TRANSITION_DENIED);
    }

    @Test
    @DisplayName("改价只影响未捕获资金的订单，降价后支付金额必须与订单一致")
    void repriceOnlyBeforeFundsAreCaptured() {
        SecondhandOrder placed = placed(PRICE);
        SecondhandOrder reprised = service.reprice(new Reprice(TENANT, placed.orderId(),
                Money.ofCnyMinor(8_000L), "t"), seller).order();
        assertThat(reprised.price()).isEqualTo(Money.ofCnyMinor(8_000L));
        assertDenied(() -> service.reprice(new Reprice(TENANT, placed.orderId(),
                PRICE.add(Money.ofCnyMinor(1L)), "t"), seller), ErrorCode.TRADE_STATE_TRANSITION_DENIED);

        PublicId paymentId = PublicId.random();
        payments.recordPayment(paymentId, placed.orderId(), TENANT, Money.ofCnyMinor(8_000L), payerAccount,
                holdingAccount, time.now());
        SecondhandOrder paid = service.consumePaymentSucceeded(new PaymentSucceededNotice(TENANT,
                placed.orderId(), paymentId, Money.ofCnyMinor(8_000L), "payment-reprised", "t"));
        assertDenied(() -> service.reprice(new Reprice(TENANT, placed.orderId(), Money.ofCnyMinor(7_000L),
                "t"), seller), ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertThat(paid.paymentState()).isEqualTo(PaymentState.PAID);
    }

    @Test
    @DisplayName("放款被资金上下文拒绝时退回可重试态，重投使用同一幂等键且只成功一次")
    void rejectedReleaseRetriesWithTheSameIdempotencyKey() {
        SecondhandOrder received = service.confirmReceipt(
                receipt(service.ship(shipCmd(pay(placed(PRICE))), seller)), buyer);
        String eventId = received.orderId().value() + ":ESCROW_RELEASE";
        settlements.reject(eventId);

        SettlementSubmission rejected = service.releaseEscrow(release(received), seller);
        assertThat(rejected.outcome()).isEqualTo(Outcome.REJECTED);
        SecondhandOrder failed = orders.findById(received.orderId()).orElseThrow();
        assertThat(failed.settlementState()).isEqualTo(SettlementState.SETTLEMENT_FAILED);
        assertThat(failed.escrowState().holdsFunds()).isTrue();

        settlements.allow(eventId);
        time.advance(Duration.ofMinutes(30));
        CursorPage<TimeoutTask> due = service.dueTimeouts(TimeoutKind.SETTLEMENT_SUBMIT,
                new ScanQuery(null, 10));
        assertThat(due.items()).hasSize(1);
        service.applyTimeout(due.items().get(0), "t");

        assertThat(settlements.submissionCount(SettlementKind.ESCROW_RELEASE)).isEqualTo(2);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_RELEASE)).hasSize(1);
        assertThat(events.countOf(EventKind.SETTLEMENT_REQUESTED)).isEqualTo(1);
        SecondhandOrder afterRetry = orders.findById(received.orderId()).orElseThrow();
        assertThat(afterRetry.settlementState()).isEqualTo(SettlementState.SETTLEMENT_REQUESTED);
    }

    @Test
    @DisplayName("退款在途仍不得走\"未成交关闭\"：主流程轴 PAID→CLOSED 本来就非法")
    void ruledRefundInFlightOrderCannotBeClosedInsteadOfRefunded() {
        // close() 的"没捕获资金才让关"这条判据不认 REFUND_REQUESTED，真正兜住它的是轴迁移表；
        // 本例把这条兜底钉成事实，避免以后有人以为改一处判据就能关掉在途退款的单。
        SecondhandOrder paid = pay(placed(PRICE));
        SecondhandOrder filed = service.fileArbitration(new FileArbitration(TENANT, paid.orderId(), sellerId,
                "商品与描述不符", "t"), buyer);
        PublicId caseId = filed.arbitrations().get(0).caseId();
        service.ruleArbitration(new RuleArbitration(TENANT, paid.orderId(), caseId,
                ArbitrationCase.Ruling.REFUND_PARTIAL, Money.ofCnyMinor(3_000L), "ARBITRATION-2026-0003",
                "部分退款", "t"), admin);
        service.executeArbitration(new ExecuteArbitration(TENANT, paid.orderId(), caseId, "按裁决退款", "t"), admin)
                .orElseThrow();
        SecondhandOrder inFlight = orders.findById(paid.orderId()).orElseThrow();
        assertThat(inFlight.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);

        assertDenied(() -> service.close(new CloseOrder(TENANT, paid.orderId(), null, "不想卖了", "t"), buyer),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertThat(orders.findById(paid.orderId()).orElseThrow().orderState()).isEqualTo(TradeOrderState.PAID);
    }

    @Test
    @DisplayName("未发货就被裁决部分退款：订单留在 PAID + 退款在途，重复的支付到账通知按重放处理")
    void duplicatePaymentNoticeCannotWipeRuledRefundInFlight() {
        SecondhandOrder paid = pay(placed(PRICE));
        PublicId replayedPayment = PublicId.random();
        payments.recordPayment(replayedPayment, paid.orderId(), TENANT, paid.price(), payerAccount, holdingAccount,
                time.now());

        SecondhandOrder filed = service.fileArbitration(new FileArbitration(TENANT, paid.orderId(), sellerId,
                "商品与描述不符，要求部分退款", "t"), buyer);
        PublicId caseId = filed.arbitrations().get(0).caseId();
        service.ruleArbitration(new RuleArbitration(TENANT, paid.orderId(), caseId,
                ArbitrationCase.Ruling.REFUND_PARTIAL, Money.ofCnyMinor(3_000L), "ARBITRATION-2026-0002",
                "部分退款", "t"), admin);
        SettlementSubmission refund = service.executeArbitration(new ExecuteArbitration(TENANT, paid.orderId(),
                caseId, "按裁决退款", "t"), admin).orElseThrow();
        assertThat(refund.command().amount()).isEqualTo(Money.ofCnyMinor(3_000L));

        SecondhandOrder inFlight = orders.findById(paid.orderId()).orElseThrow();
        assertThat(inFlight.orderState()).as("部分退款裁决刻意把订单留在履约态").isEqualTo(TradeOrderState.PAID);
        assertThat(inFlight.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);

        // 渠道按新 messageId 重投同一条支付事实：那是一次重放，不是第二笔钱。
        SecondhandOrder replayed = service.consumePaymentSucceeded(new PaymentSucceededNotice(TENANT,
                paid.orderId(), replayedPayment, paid.price(), "payment-duplicate", "t"));
        assertThat(replayed.orderState())
                .as("重投不得把还在履约的订单推到 CANCELLED")
                .isEqualTo(TradeOrderState.PAID);
        assertThat(replayed.paymentState())
                .as("在途退款标记不得被支付回执的重放覆盖")
                .isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(audit.withAction("secondhand.payment-consumed"))
                .as("一笔订单只该有一条支付到账事实").hasSize(1);

        // 在途标记还在，回执才落得下来。
        SecondhandOrder refunded = service.confirmRefund(new RefundReceipt(TENANT, paid.orderId(), caseId,
                Money.ofCnyMinor(3_000L), "refund-msg-duplicate", "t"));
        assertThat(refunded.paymentState()).isEqualTo(PaymentState.REFUNDED_PARTIAL);
        assertThat(refunded.refundedAmount()).isEqualTo(Money.ofCnyMinor(3_000L));
    }

    @Test
    @DisplayName("买家申请退款后又由仲裁裁决部分退款：审核通道（人工/自动）不得把同一笔余额再退一遍")
    void ruledRefundMustNotBeAutoApprovedAgainBySellerTimeout() {
        SecondhandOrder paid = pay(placed(PRICE));
        PublicId ticket = PublicId.random();
        service.requestRefund(new RequestRefund(TENANT, paid.orderId(), ticket, PRICE, "尺码不合", null, "t"), buyer);
        SecondhandOrder filed = service.fileArbitration(new FileArbitration(TENANT, paid.orderId(), buyerId,
                "双方就退款金额争执不下", "t"), seller);
        PublicId caseId = filed.arbitrations().get(0).caseId();
        service.ruleArbitration(new RuleArbitration(TENANT, paid.orderId(), caseId,
                ArbitrationCase.Ruling.REFUND_PARTIAL, Money.ofCnyMinor(3_000L), "ARBITRATION-2026-0004",
                "部分退款", "t"), admin);
        service.executeArbitration(new ExecuteArbitration(TENANT, paid.orderId(), caseId, "按裁决退款", "t"), admin)
                .orElseThrow();
        assertThat(settlements.submissionCount(SettlementKind.ESCROW_REFUND)).isEqualTo(1);

        time.advance(Duration.ofMinutes(30));
        CursorPage<TimeoutTask> due = service.dueTimeouts(TimeoutKind.REFUND_AUTO_APPROVAL, new ScanQuery(null, 10));
        assertThat(due.items()).as("先证明这条单确实进了卖家超时扫描，否则下面的断言是同义反复").hasSize(1);
        for (TimeoutTask task : due.items()) {
            service.applyTimeout(task, "t");
        }
        assertThat(settlements.submissionCount(SettlementKind.ESCROW_REFUND))
                .as("裁决已把这笔退款接走：自动审核不得对同一余额再投一条退款命令")
                .isEqualTo(1);
        // 让路还必须是"干净跳过"：只留领域守卫、去掉超时判据，调度器每个周期拿到的是异常而不是空结论。
        for (TimeoutTask task : due.items()) {
            assertThat(service.applyTimeout(task, "t")).as("超时自动审核对裁决在途让路").isEmpty();
        }

        // 管理员/卖家在后台点"同意退款"（V2AdminOrderController 的审核入口）同样不得重复出账。
        assertDenied(() -> service.approveRefund(new ApproveRefund(TENANT, paid.orderId(), ticket, PRICE,
                null, "卖家同意", "t"), seller), ErrorCode.TRADE_STATE_TRANSITION_DENIED);

        // 让路不等于卡死：裁决那条退款的回执照样落得下来，余额随之收敛。
        SecondhandOrder refunded = service.confirmRefund(new RefundReceipt(TENANT, paid.orderId(), caseId,
                Money.ofCnyMinor(3_000L), "refund-after-ruling", "t"));
        assertThat(refunded.paymentState()).isEqualTo(PaymentState.REFUNDED_PARTIAL);
        assertThat(refunded.refundable()).isEqualTo(Money.ofCnyMinor(7_000L));
    }

    @Test
    @DisplayName("仲裁还在举证中就到期：自动审核不得先投全额，否则裁决执行时同一笔钱退两遍")
    void autoApprovalMustWaitForAnOpenArbitrationCase() {
        SecondhandOrder paid = pay(placed(PRICE));
        service.requestRefund(new RequestRefund(TENANT, paid.orderId(), PublicId.random(), PRICE, "尺码不合", null,
                "t"), buyer);
        SecondhandOrder filed = service.fileArbitration(new FileArbitration(TENANT, paid.orderId(), sellerId,
                "卖家拒绝退款，买家申请仲裁", "t"), buyer);
        PublicId caseId = filed.arbitrations().get(0).caseId();
        assertThat(filed.arbitrations().get(0).state()).isEqualTo(ArbitrationCase.State.FILED);

        time.advance(Duration.ofMinutes(30));
        List<TimeoutTask> due = service.dueTimeouts(TimeoutKind.REFUND_AUTO_APPROVAL, new ScanQuery(null, 10))
                .items();
        assertThat(due).as("这条单确实到了自动审核的时限").hasSize(1);
        for (TimeoutTask task : due) {
            service.applyTimeout(task, "t");
        }
        assertThat(settlements.submissionCount(SettlementKind.ESCROW_REFUND))
                .as("案件未结就自动审核，等于在裁决之前先把毛额 100.00 退掉")
                .isZero();
        for (TimeoutTask task : due) {
            assertThat(service.applyTimeout(task, "t")).as("仲裁案没结，超时任务只能是干净跳过").isEmpty();
        }

        // 后台人工审核也不能抢在裁决之前把毛额退掉：这条打的是 approveRefund 自己的仲裁守卫，
        // 与"已有在途命令"那道守卫是两件事（此时 pending 还是空）。
        assertDenied(() -> service.approveRefund(new ApproveRefund(TENANT, paid.orderId(), PublicId.random(),
                PRICE, null, "卖家反悔，直接同意", "t"), seller), ErrorCode.TRADE_STATE_TRANSITION_DENIED);

        // 裁决落地后走仲裁通道出账：一条命令，金额是裁决金额而不是毛额。
        service.ruleArbitration(new RuleArbitration(TENANT, paid.orderId(), caseId,
                ArbitrationCase.Ruling.REFUND_PARTIAL, Money.ofCnyMinor(3_000L), "ARBITRATION-2026-0005",
                "部分退款", "t"), admin);
        SettlementSubmission ruled = service.executeArbitration(new ExecuteArbitration(TENANT, paid.orderId(),
                caseId, "按裁决退款", "t"), admin).orElseThrow();
        assertThat(ruled.command().amount()).isEqualTo(Money.ofCnyMinor(3_000L));
        assertThat(settlements.submissionCount(SettlementKind.ESCROW_REFUND))
                .as("全程只有裁决那一条退款命令")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("P0-F：同一笔在途退款不能换个工单号再审一次；同工单号只是补投，回执必须对上")
    void inFlightRefundCannotBeApprovedAgainUnderAnotherTicket() {
        // 工单号原本是调用方给的关联 id（后台"强制退款"把审批引用直接当工单号用），服务端不留痕；
        // refundedAmount 又只在渠道回执时推进 ⇒ 审核通道对同一笔在途退款可以反复通过。
        // 现在"这笔退款已投命令、在等回执"是聚合里的一条事实 pending_refund_ticket，精确到笔。
        SecondhandOrder paid = pay(placed(PRICE));
        PublicId ticket = PublicId.random();
        service.requestRefund(new RequestRefund(TENANT, paid.orderId(), ticket, PRICE, "尺码不合", null, "t"), buyer);
        SettlementSubmission approved = service.approveRefund(new ApproveRefund(TENANT, paid.orderId(), ticket,
                PRICE, null, "卖家同意", "t"), seller);
        assertThat(approved.outcome()).isEqualTo(Outcome.ACCEPTED);
        assertThat(orders.findById(paid.orderId()).orElseThrow().pendingRefundTicket()).isEqualTo(ticket);

        assertDenied(() -> service.approveRefund(new ApproveRefund(TENANT, paid.orderId(), PublicId.random(),
                PRICE, null, "换个工单号再审一次", "t"), seller), ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND))
                .as("换工单号被拒之后，队列里仍只有那一条退款命令")
                .hasSize(1);

        // 同工单号重放是"审核已提交、命令未投递"崩溃窗口的人工补偿路径：幂等键相同 ⇒ 队列去重。
        SettlementSubmission replay = service.approveRefund(new ApproveRefund(TENANT, paid.orderId(), ticket,
                PRICE, null, "重放补投", "t"), seller);
        assertThat(replay.outcome()).as("重放拿到 DUPLICATE，而不是第二次受理").isEqualTo(Outcome.DUPLICATE);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).hasSize(1);

        // 对不上号的回执同样进不来：否则一条无关回执能把在途标记洗掉，等于替别人认了账。
        assertDenied(() -> service.confirmRefund(new RefundReceipt(TENANT, paid.orderId(), PublicId.random(),
                PRICE, "refund-wrong-ticket", "t")), ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        // 出账咽喉：命令只认聚合登记的那张工单，任何调用方换个 id 都拿不到第二条命令。
        SecondhandOrder inFlight = orders.findById(paid.orderId()).orElseThrow();
        assertDenied(() -> inFlight.escrowRefundCommand(PublicId.random(), PRICE, inFlight.paidAt(), "t"),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        SecondhandOrder refunded = service.confirmRefund(new RefundReceipt(TENANT, paid.orderId(), ticket,
                PRICE, "refund-right-ticket", "t"));
        assertThat(refunded.paymentState()).isEqualTo(PaymentState.REFUNDED_FULL);
        assertThat(refunded.pendingRefundTicket()).as("回执落地即在途标记释放，才有资格退下一笔").isNull();
    }

    /**
     * 共用前置：已发货单经仲裁裁决部分退款并执行 ⇒ 钱处于"命令已投、回执未落"，
     * 且工单号就是案号（这条状态是 P0-G 两条缺陷的共同触发条件）。
     */
    private SecondhandOrder partialRefundInFlightByRuling() {
        SecondhandOrder shipped = service.ship(shipCmd(pay(placed(PRICE))), seller);
        SecondhandOrder filed = service.fileArbitration(new FileArbitration(TENANT, shipped.orderId(), sellerId,
                "商品与描述不符", "t"), buyer);
        PublicId caseOne = filed.arbitrations().get(0).caseId();
        service.ruleArbitration(new RuleArbitration(TENANT, shipped.orderId(), caseOne,
                ArbitrationCase.Ruling.REFUND_PARTIAL, Money.ofCnyMinor(3_000L), "ARBITRATION-2026-9001",
                "部分退款", "t"), admin);
        service.executeArbitration(new ExecuteArbitration(TENANT, shipped.orderId(), caseOne, "按裁决退款", "t"),
                admin).orElseThrow();
        SecondhandOrder inFlight = orders.findById(shipped.orderId()).orElseThrow();
        assertThat(inFlight.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(inFlight.pendingRefundTicket()).isNotNull();
        return inFlight;
    }

    /** 在已有一笔执行完毕的裁决之后，再立一案并裁决成 {@code ruling}。 */
    private PublicId secondCaseRuled(SecondhandOrder order, ArbitrationCase.Ruling ruling) {
        SecondhandOrder filed = service.fileArbitration(new FileArbitration(TENANT, order.orderId(), buyerId,
                "卖家就同一单再次申诉", "t"), seller);
        PublicId caseId = filed.arbitrations().get(filed.arbitrations().size() - 1).caseId();
        service.ruleArbitration(new RuleArbitration(TENANT, order.orderId(), caseId, ruling, null,
                "ARBITRATION-2026-9002", ruling.name(), "t"), admin);
        return caseId;
    }

    @Test
    @DisplayName("P0-G：退款在途时裁决放款，放款超时只能干净跳过；退款回执落地后同一超时按净额放款")
    void settlementSubmitTimeoutSkipsWhileRefundInFlightAndReleasesNetAfterReceipt() {
        SecondhandOrder inFlight = partialRefundInFlightByRuling();
        PublicId releaseCase = secondCaseRuled(inFlight, ArbitrationCase.Ruling.RELEASE_ESCROW);
        service.executeArbitration(new ExecuteArbitration(TENANT, inFlight.orderId(), releaseCase, "执行放款裁决",
                "t"), admin);
        SecondhandOrder requested = orders.findById(inFlight.orderId()).orElseThrow();
        // 裁决放款＝强制完成：订单一步进到"申请放款"，而那 30.00 还在退回买家的路上。
        assertThat(requested.orderState()).isEqualTo(TradeOrderState.COMPLETED);
        assertThat(requested.settlementState()).isEqualTo(SettlementState.SETTLEMENT_REQUESTED);
        assertThat(requested.refundInFlight()).as("在途标记必须活着跨过放款裁决").isTrue();
        assertDenied(() -> service.releaseEscrow(release(requested), seller), ErrorCode.SETTLEMENT_NOT_ELIGIBLE);

        time.advance(Duration.ofMinutes(30));
        List<TimeoutTask> due = service.dueTimeouts(TimeoutKind.SETTLEMENT_SUBMIT, new ScanQuery(null, 10)).items();
        assertThat(due).as("这条单确实到了放款重投时限，否则下面的断言是同义反复").hasSize(1);
        for (TimeoutTask task : due) {
            assertThat(service.applyTimeout(task, "t"))
                    .as("放款命令必然被领域层拒：调度器只能跳过，抛出去就是每个周期一条异常")
                    .isEmpty();
        }
        assertThat(settlements.submissionCount(SettlementKind.ESCROW_RELEASE)).isZero();
        assertThat(settlements.submissionCount(SettlementKind.ESCROW_REFUND))
                .as("跳过放款不得顺手把退款命令补投第二条").isEqualTo(1);

        // 退款回执落地 ⇒ 在途标记释放 ⇒ 同一个超时任务把扣佣后的净额放给卖家。
        service.confirmRefund(new RefundReceipt(TENANT, inFlight.orderId(), requested.pendingRefundTicket(),
                Money.ofCnyMinor(3_000L), "refund-net", "t"));
        time.advance(Duration.ofMinutes(30));
        List<TimeoutTask> dueAgain = service.dueTimeouts(TimeoutKind.SETTLEMENT_SUBMIT, new ScanQuery(null, 10))
                .items();
        assertThat(dueAgain).as("跳过之后任务不能丢失：这条单仍在放款重投队列里").hasSize(1);
        assertThat(service.applyTimeout(dueAgain.get(0), "t")).isPresent();
        List<SettlementCommand> releases = settlements.acceptedOf(SettlementKind.ESCROW_RELEASE);
        assertThat(releases).hasSize(1);
        assertThat(releases.get(0).amount())
                .as("放款基数是已落账之后的余额：(100.00 − 30.00) × 98% = 68.60")
                .isEqualTo(Money.ofCnyMinor(6_860L));
        SecondhandOrder released = orders.findById(inFlight.orderId()).orElseThrow();
        assertThat(released.pendingRefundTicket()).isNull();
        assertThat(released.paymentState()).isEqualTo(PaymentState.REFUNDED_PARTIAL);
        // 两头出账的总额核对：退给买家 30.00 + 放给卖家 68.60 ≤ 买家实付 100.00（差额是平台佣金）。
        assertThat(Money.ofCnyMinor(3_000L).add(releases.get(0).amount()).isLessThan(PRICE)).isTrue();
    }

    @Test
    @DisplayName("P0-G：退款命令已投出时，驳回/继续履行的裁决不得撤回在途标记；回执落地后同一裁决仍可执行")
    void dismissRulingCannotWithdrawAnInFlightRefundCommand() {
        SecondhandOrder inFlight = partialRefundInFlightByRuling();
        PublicId dismissCase = secondCaseRuled(inFlight, ArbitrationCase.Ruling.DISMISS_CLAIM);
        PublicId ticket = inFlight.pendingRefundTicket();

        // 只断错误码不够：抽掉领域守卫后，构造期不变量抛的是同一个 TRADE_STATE_TRANSITION_DENIED。
        // 这条断言要的是"运维看得懂该等什么"，所以消息里必须点出那张在途工单。
        Throwable dismissed = catchThrowable(() -> service.executeArbitration(new ExecuteArbitration(TENANT,
                inFlight.orderId(), dismissCase, "按裁决继续履行", "t"), admin));
        assertThat(dismissed).isInstanceOfSatisfying(V2Exception.class, ex -> assertThat(ex.errorCode())
                .isEqualTo(ErrorCode.TRADE_STATE_TRANSITION_DENIED));
        assertThat(dismissed).hasMessageContaining(ticket.toString());
        SecondhandOrder untouched = orders.findById(inFlight.orderId()).orElseThrow();
        assertThat(untouched.pendingRefundTicket()).as("被拒的执行不得洗掉在途工单").isEqualTo(ticket);
        assertThat(untouched.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(settlements.submissionCount(SettlementKind.ESCROW_REFUND)).isEqualTo(1);

        // 撤回在途标记的唯一正路是等回执；回执落地后这条驳回裁决依然可以补执行，不会被永久卡死。
        service.confirmRefund(new RefundReceipt(TENANT, inFlight.orderId(), ticket, Money.ofCnyMinor(3_000L),
                "refund-msg", "t"));
        assertThat(service.executeArbitration(new ExecuteArbitration(TENANT, inFlight.orderId(), dismissCase,
                "回执之后再执行驳回", "t"), admin))
                .as("驳回类裁决不产生结算命令").isEmpty();
        SecondhandOrder after = orders.findById(inFlight.orderId()).orElseThrow();
        assertThat(after.arbitration(dismissCase).orElseThrow().executed()).isTrue();
        assertThat(after.paymentState()).isEqualTo(PaymentState.REFUNDED_PARTIAL);
    }

    @Test
    @DisplayName("外币的退款申请与退款命令都在领域层按非法请求拒，不冒成 500")
    void foreignCurrencyRefundAmountsFailAsInvalidRequests() {
        SecondhandOrder paid = pay(placed(PRICE));
        // requestRefund → requireRefundable 是第一道碰到金额的判据。
        assertDenied(() -> service.requestRefund(new RequestRefund(TENANT, paid.orderId(), PublicId.random(),
                Money.ofMinor(10_000L, "USD"), "币种填错了", null, "t"), buyer), ErrorCode.VALIDATION_FAILED);
        assertThat(orders.findById(paid.orderId()).orElseThrow().paymentState())
                .as("被拒的申请不得把订单推进退款在途").isEqualTo(PaymentState.PAID);

        PublicId ticket = PublicId.random();
        service.requestRefund(new RequestRefund(TENANT, paid.orderId(), ticket, PRICE, "尺码不合", null, "t"), buyer);
        service.approveRefund(new ApproveRefund(TENANT, paid.orderId(), ticket, PRICE, null, "卖家同意", "t"), seller);
        SecondhandOrder inFlight = orders.findById(paid.orderId()).orElseThrow();
        // 出账咽喉单独打一次：拿着正确的工单号、但金额是外币 ⇒ 400 而不是 IllegalArgumentException。
        assertDenied(() -> inFlight.escrowRefundCommand(ticket, Money.ofMinor(10_000L, "EUR"),
                inFlight.paidAt(), "t"), ErrorCode.VALIDATION_FAILED);
        assertThat(settlements.acceptedOf(SettlementKind.ESCROW_REFUND)).hasSize(1);
    }

    @Test
    @DisplayName("订单关闭后又收到支付成功通知：不迁移状态，但落一条可捞的孤儿到账审计；同 messageId 重投不刷第二条")
    void paymentArrivingAfterTerminalOrderIsRecordedNotSwallowed() {
        SecondhandOrder unpaid = placed(PRICE);
        SecondhandOrder closed = service.close(new CloseOrder(TENANT, unpaid.orderId(), null, "买家不要了", "t"),
                buyer);
        assertThat(closed.terminal()).isTrue();

        PublicId paymentId = PublicId.random();
        payments.recordPayment(paymentId, closed.orderId(), TENANT, closed.price(), payerAccount, holdingAccount,
                time.now());
        int auditBefore = audit.all().size();

        SecondhandOrder after = service.consumePaymentSucceeded(new PaymentSucceededNotice(TENANT,
                closed.orderId(), paymentId, closed.price(), "payment-orphan-1", "t"));

        assertThat(after.orderState()).as("孤儿到账不得偷偷把订单改回待履约").isEqualTo(TradeOrderState.CLOSED);
        assertThat(after.paymentState().fundsArrived()).as("钱没被担保确认，付款轴保持未到账").isFalse();

        var moves = audit.all().subList(auditBefore, audit.all().size());
        assertThat(moves).extracting(StateMove::action)
                .as("动作名是运营捞单的检索键，名单必须与实现同字面").containsExactly("secondhand.payment-orphan");
        StateMove orphan = moves.get(0);
        assertThat(orphan.aggregateId()).isEqualTo(closed.orderId());
        assertThat(orphan.tenantId()).isEqualTo(TENANT);
        assertThat(orphan.orderStateTo()).as("只登记事实：前后值必须相同，本用例不改状态")
                .isEqualTo(orphan.orderStateFrom());

        // 同一 messageId 再投：按 messageId 占键，不得刷出第二条审计
        service.consumePaymentSucceeded(new PaymentSucceededNotice(TENANT, closed.orderId(), paymentId,
                closed.price(), "payment-orphan-1", "t"));
        assertThat(audit.all()).as("重投不放大成审计噪声").hasSize(auditBefore + 1);
    }

    // ------------------------------------------------------------------ 夹具

    private SecondhandOrder placed(Money amount) {
        reservations.stock(listingId, 1);
        return service.placeOrder(new PlaceSecondhandOrder(TENANT, listingId, sellerId, buyerId, "九成新材料",
                amount, 1, "t", null, null), buyer, IdempotencyKey.of(String.format("place-%06d", sequence.incrementAndGet())));
    }

    private SecondhandOrder pay(SecondhandOrder order) {
        PublicId paymentId = PublicId.random();
        payments.recordPayment(paymentId, order.orderId(), TENANT, order.price(), payerAccount, holdingAccount,
                time.now());
        return service.consumePaymentSucceeded(new PaymentSucceededNotice(TENANT, order.orderId(), paymentId,
                order.price(), "payment-" + sequence.incrementAndGet(), "t"));
    }

    private SecondhandOrder settle() {
        SecondhandOrder received = service.confirmReceipt(
                receipt(service.ship(shipCmd(pay(placed(PRICE))), seller)), buyer);
        SettlementSubmission release = service.releaseEscrow(release(received), seller);
        return service.recordSettlementResult(settlementReceipt(received,
                release.command().businessEventId(), true));
    }

    private ShipOrder shipCmd(SecondhandOrder order) {
        return new ShipOrder(TENANT, order.orderId(), "SF", "SF-" + sequence.incrementAndGet(), null, null, "t");
    }

    @Test
    @DisplayName("无运单交付（V73）：当面交付/校内自取无需运单号即可发货，交付事实随 CAS 冻结；EXPRESS 缺单号 400")
    void untrackedDeliveryShipsWithoutTrackingNumber() {
        SecondhandOrder paid = pay(placed(PRICE));

        // EXPRESS 缺运单号：客户端缺陷，400 且订单不迁移
        assertDenied(() -> service.ship(new ShipOrder(TENANT, paid.orderId(), "EXPRESS", "  ", null, null, "t"),
                seller),
                ErrorCode.VALIDATION_FAILED);
        assertThat(service.findForActor(seller, paid.orderId()).shippingState())
                .as("被拒的发货不得推进物流轴")
                .isEqualTo(TradeShippingState.NOT_SHIPPED);

        // 当面交付：无运单号发货成功，交付事实（方式 + 空单号）留在聚合上
        SecondhandOrder shipped = service.ship(
                new ShipOrder(TENANT, paid.orderId(), "IN_PERSON", null, null, null, "t"), seller);
        assertThat(shipped.shippingState()).isEqualTo(TradeShippingState.SHIPPED);
        assertThat(shipped.carrierCode()).isEqualTo("IN_PERSON");
        assertThat(shipped.trackingNo()).as("无运单交付如实存 NULL").isNull();
    }

    @Test
    @DisplayName("快递发货：运单号随发货冻结，视图/事件口径与聚合一致")
    void expressShipFreezesTrackingNumber() {
        SecondhandOrder paid = pay(placed(PRICE));
        SecondhandOrder shipped = service.ship(
                new ShipOrder(TENANT, paid.orderId(), "EXPRESS", "SF-77", null, null, "t"), seller);
        assertThat(shipped.carrierCode()).isEqualTo("EXPRESS");
        assertThat(shipped.trackingNo()).isEqualTo("SF-77");
    }

    @Test
    @DisplayName("兜底放款按订单租户精判：设 10 天时第 2 天拒绝、第 11 天才放（读侧过滤之外的第二道闸）")
    void autoReleaseHonoursPerTenantGrace() {
        SecondhandOrder received = service.confirmReceipt(
                receipt(service.ship(shipCmd(pay(placed(PRICE))), seller)), buyer);
        assertThat(received.receivedAt()).isEqualTo(T0);
        service.setTradeNodeSettings(nodeSettings(10));

        TimeoutTask task = new TimeoutTask(received.orderId(), TENANT, TimeoutKind.AUTO_RELEASE,
                received.receivedAt().plus(Duration.ofDays(10)));

        time.advance(Duration.ofDays(2));
        assertThat(service.applyTimeout(task, "t")).as("租户设 10 天：第 2 天不得兜底放款").isEmpty();
        assertThat(orders.findById(received.orderId())).map(SecondhandOrder::settlementState)
                .contains(SettlementState.NOT_SETTLED);

        time.advance(Duration.ofDays(9));
        assertThat(service.applyTimeout(task, "t")).as("第 11 天已过租户配置的 10 天").isPresent();
        assertThat(orders.findById(received.orderId())).map(SecondhandOrder::settlementState)
                .contains(SettlementState.SETTLEMENT_REQUESTED);
    }

    @Test
    @DisplayName("兜底放款未接线回落 7 天：第 2 天拒绝、第 8 天放（既有装配行为不变）")
    void autoReleaseFallsBackToSevenDaysWithoutSettings() {
        SecondhandOrder received = service.confirmReceipt(
                receipt(service.ship(shipCmd(pay(placed(PRICE))), seller)), buyer);
        TimeoutTask task = new TimeoutTask(received.orderId(), TENANT, TimeoutKind.AUTO_RELEASE,
                received.receivedAt().plus(Duration.ofDays(7)));

        time.advance(Duration.ofDays(2));
        assertThat(service.applyTimeout(task, "t")).as("未接线时仍是 7 天").isEmpty();

        time.advance(Duration.ofDays(6));
        assertThat(service.applyTimeout(task, "t")).isPresent();
        assertThat(orders.findById(received.orderId())).map(SecondhandOrder::settlementState)
                .contains(SettlementState.SETTLEMENT_REQUESTED);
    }

    private static SecondhandTradeNodeSettingsService nodeSettings(int autoReleaseGraceDays) {
        return nodeSettings(autoReleaseGraceDays, 48);
    }

    private static SecondhandTradeNodeSettingsService nodeSettings(int autoReleaseGraceDays, int giftClaimHours) {
        SecondhandTradeNodeSettings settings = SecondhandTradeNodeSettings.of(autoReleaseGraceDays, 48,
                giftClaimHours);
        return new SecondhandTradeNodeSettingsService(new SecondhandTradeNodeSettingsRepository() {
            @Override
            public Optional<SecondhandTradeNodeSettings> find(long tenantId) {
                return tenantId == TENANT ? Optional.of(settings) : Optional.empty();
            }

            @Override
            public void save(long tenantId, SecondhandTradeNodeSettings next, PublicId updatedBy, Instant at) {
                throw new UnsupportedOperationException("只读用例");
            }
        });
    }

    /**
     * 兜底放款"两段一致"（2026-11-13）：扫描侧（候选窗取 MIN=1 天的超集 + 按租户 deadline 过滤）
     * 与 apply 侧（releaseGrace(tenantId) 第二道闸）必须逐点认同一个截止时刻。
     *
     * <p>为什么值得单独钉：这两处是**两套算法**，各自都有用例、各自都能绿，但哪天一宽一严就会漏单或多放——
     * 机构上完全合法，行为上却错。这里把两者绑在同一组断言上：租户配 1/7/30 天，都在"到点前 1 小时"两侧
     * 都不许动、在"到点那一刻"两侧都必须动，且扫出来的 deadline 必须就是 receivedAt + 配置天数。
     */
    @Test
    @DisplayName("兜底放款两段一致：租户设 1/7/30 天时，扫描挑出与 apply 放行落在同一刻，且 deadline == 收货时刻 + 配置天数")
    void autoReleaseScanAndApplyAgreeOnEveryTenantWindow() {
        SecondhandListingReadService reads = new SecondhandListingReadService(orders, policy, time);
        for (int graceDays : new int[] {1, 7, 30}) {
            assertScanAndApplyAgree(reads, graceDays);
        }
    }

    private void assertScanAndApplyAgree(SecondhandListingReadService reads, int graceDays) {
        SecondhandOrder received = service.confirmReceipt(
                receipt(service.ship(shipCmd(pay(placed(PRICE))), seller)), buyer);
        Instant deadline = received.receivedAt().plus(Duration.ofDays(graceDays));
        SecondhandTradeNodeSettingsService settings = nodeSettings(graceDays);
        service.setTradeNodeSettings(settings);
        reads.setTradeNodeSettings(settings);

        time.advance(Duration.between(time.now(), deadline.minus(Duration.ofHours(1))));

        assertThat(reads.dueTimeouts(TradeApplicationService.TimeoutKind.AUTO_RELEASE,
                new TradeApplicationService.ScanQuery(null, 50)).items())
                .as("配 %d 天、还差 1 小时：扫描不得把该单挑进队列", graceDays)
                .extracting(TradeApplicationService.TimeoutTask::orderId)
                .doesNotContain(received.orderId());
        // 即便调度器拿了一条陈旧的、deadline 还在未来的任务过来，apply 也必须自己挡住
        assertThat(service.applyTimeout(new TimeoutTask(received.orderId(), TENANT,
                TimeoutKind.AUTO_RELEASE, deadline), "t"))
                .as("配 %d 天：apply 的第二道闸不得提前放款", graceDays)
                .isEmpty();

        time.advance(Duration.ofHours(1));

        List<TradeApplicationService.TimeoutTask> due = reads.dueTimeouts(
                TradeApplicationService.TimeoutKind.AUTO_RELEASE,
                new TradeApplicationService.ScanQuery(null, 50)).items();
        TradeApplicationService.TimeoutTask task = due.stream()
                .filter(candidate -> candidate.orderId().equals(received.orderId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("配 " + graceDays + " 天、已过点：扫描必须挑出该单"));
        assertThat(task.deadline())
                .as("扫描给出的截止时刻必须是「收货时刻 + 租户配置天数」，不是平台默认值")
                .isEqualTo(deadline);
        assertThat(service.applyTimeout(task, "t"))
                .as("扫描挑出的单，apply 必须真的放行——两段算法得认同一个截止")
                .isPresent();
        assertThat(orders.findById(received.orderId())).map(SecondhandOrder::settlementState)
                .contains(SettlementState.SETTLEMENT_REQUESTED);
    }

    private ConfirmReceipt receipt(SecondhandOrder order) {
        return new ConfirmReceipt(TENANT, order.orderId(), null, null, "t");
    }

    private ReleaseEscrow release(SecondhandOrder order) {
        return new ReleaseEscrow(TENANT, order.orderId(), null, "t");
    }

    private SettlementReceipt settlementReceipt(SecondhandOrder order, SettlementCommand command, boolean success) {
        return new SettlementReceipt(TENANT, order.orderId(), command.businessEventId(), success, "结算回执", "t",
                command.amount(), command.payeeAccountId());
    }

    private SettlementReceipt settlementReceipt(SecondhandOrder order, String businessEventId, boolean success) {
        return new SettlementReceipt(TENANT, order.orderId(), businessEventId, success, "结算回执", "t");
    }

    private ActiveTenant tenant(PublicId actorId, ActorRole role) {
        return new ActiveTenant(actorId, TENANT, TENANT, role, 1L, Set.of());
    }

    private static void assertDenied(ThrowingCallable call, ErrorCode expected) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).as("错误码：%s", thrown.getMessage()).isEqualTo(expected);
    }
}
