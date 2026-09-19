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
            AUTO_CONFIRM, Duration.ofDays(2), 200, 300, 100, Duration.ofHours(6), Duration.ofMinutes(10),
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
    @DisplayName("未收货不得放款；到期自动确认收货后系统才能放款")
    void releaseRequiresReceiptOrTimeoutAutoConfirm() {
        SecondhandOrder shipped = service.ship(shipCmd(pay(placed(PRICE))), seller);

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
                List.of()), ErrorCode.TRADE_STATE_TRANSITION_DENIED);
    }

    @Test
    @DisplayName("条件迁移：版本或期望状态不符一律拒绝；并发写只有 CAS 成功者生效")
    void conditionalMoveAndVersionCasAreEnforced() {
        SecondhandOrder placed = placed(PRICE);
        Supervision sellerSupervision = Supervision.byParty(sellerId, ActorRole.STUDENT, "发货", time.now());
        SecondhandOrder.ShipmentProof proof = new SecondhandOrder.ShipmentProof("SF", "SF-0", time.now());

        assertDenied(() -> placed.markShipped(proof, sellerSupervision, TradeOrderState.PAID, placed.version()),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        assertDenied(() -> placed.markShipped(proof, sellerSupervision, TradeOrderState.RESERVED,
                placed.version() + 7), ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        // 未付款不得发货
        assertDenied(() -> placed.markShipped(proof, sellerSupervision, TradeOrderState.RESERVED, placed.version()),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED);

        // 并发抢写：两个写入者基于同一快照迁移，只有 CAS 成功者能落库
        SecondhandOrder paid = pay(placed);
        SecondhandOrder winner = paid.markShipped(new SecondhandOrder.ShipmentProof("SF", "SF-win", time.now()),
                sellerSupervision, TradeOrderState.PAID, paid.version());
        assertThat(orders.compareAndSet(winner, TradeOrderState.PAID, paid.version())).isTrue();
        SecondhandOrder loser = paid.markShipped(new SecondhandOrder.ShipmentProof("SF", "SF-lose", time.now()),
                sellerSupervision, TradeOrderState.PAID, paid.version());
        assertThat(orders.compareAndSet(loser, TradeOrderState.PAID, paid.version())).isFalse();
        assertDenied(() -> service.ship(new ShipOrder(TENANT, paid.orderId(), "SF", "SF-late", null, "t"), seller),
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
                PRICE, 1, "t");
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

        assertDenied(() -> service.ship(new ShipOrder(43L, forced.orderId(), "SF", "SF9", "AP", "t"), admin),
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

    // ------------------------------------------------------------------ 夹具

    private SecondhandOrder placed(Money amount) {
        reservations.stock(listingId, 1);
        return service.placeOrder(new PlaceSecondhandOrder(TENANT, listingId, sellerId, buyerId, "九成新材料",
                amount, 1, "t"), buyer, IdempotencyKey.of(String.format("place-%06d", sequence.incrementAndGet())));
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
        return new ShipOrder(TENANT, order.orderId(), "SF", "SF-" + sequence.incrementAndGet(), null, "t");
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
