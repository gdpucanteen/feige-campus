package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.commerce.application.SettlementSubmission;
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
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeEscrowState;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.domain.trade.TradeShippingState;
import com.feige.v2.commerce.fakes.CommerceFakes;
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
                filed.orderId(), caseId, "oss://evidence/1.jpg", "实物照片", "t"), buyer);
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
    @DisplayName("担保资金已放款后执行裁决退款被拒（D-FA-011 深防御）：卖家净额+买家裁决=两头出账")
    void ruledRefundDeniedAfterSettlement() {
        // 直构聚合（模拟遗留形态/库内直改的行）：订单已 COMPLETED+SETTLED+RELEASED，但还挂着一个
        // FILED 的仲裁案。守卫落在这个形态的"裁决执行"出账咽喉上。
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

        service.ruleArbitration(new RuleArbitration(TENANT, settledWithCase.orderId(), caseId,
                ArbitrationCase.Ruling.REFUND_PARTIAL, Money.ofCnyMinor(3_000L), "ARBITRATION-2026-0045",
                "部分支持", "t"), admin);

        assertDenied(() -> service.executeArbitration(new ExecuteArbitration(TENANT,
                settledWithCase.orderId(), caseId, "执行裁决退款", "t"), admin),
                ErrorCode.SETTLEMENT_ALREADY_DONE);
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
        assertDenied(() -> service.fileArbitration(new FileArbitration(TENANT, settled.orderId(), sellerId,
                "再吵一次", "t"), buyer), ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertDenied(() -> service.returnGoods(new ReturnGoods(TENANT, settled.orderId(), null, "t"), seller),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);

        SecondhandOrder stillSettled = orders.findById(settled.orderId()).orElseThrow();
        assertThat(stillSettled.settlementState()).isEqualTo(SettlementState.SETTLED);
        assertThat(stillSettled.escrowState()).isEqualTo(TradeEscrowState.RELEASED);
        assertThat(stillSettled.version()).isEqualTo(settled.version());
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
        SecondhandOrder shipped = service.ship(shipCmd(placed), seller);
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
                ErrorCode.TENANT_MISMATCH);
        assertDenied(() -> orders.findByIdInTenant(forced.orderId(), 43L).orElseThrow(), ErrorCode.TENANT_MISMATCH);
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

    private ConfirmReceipt receipt(SecondhandOrder order) {
        return new ConfirmReceipt(TENANT, order.orderId(), null, null, "t");
    }

    private ReleaseEscrow release(SecondhandOrder order) {
        return new ReleaseEscrow(TENANT, order.orderId(), null, "t");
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
