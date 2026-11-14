package com.feige.v2.commerce;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService.ApproveRefund;
import com.feige.v2.commerce.application.TradeApplicationService.PaymentSucceededNotice;
import com.feige.v2.commerce.application.TradeApplicationService.PlaceSecondhandOrder;
import com.feige.v2.commerce.application.TradeApplicationService.RefundReceipt;
import com.feige.v2.commerce.application.TradeApplicationService.RequestRefund;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.ErrandSourceInvalidationPort;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V155 来源失效联动的**交易侧**半边：二手钱退干净的那一刻才通知跑腿侧收口。
 *
 * <p>这里只钉三件事，跑腿侧怎么关单由 {@code ErrandSourceLinkTest} 负责：
 * <ol>
 *   <li>全额退款触发一次通知，且带的是这笔交易的租户 + 单号；</li>
 *   <li>部分退款（钱只退了一半）<b>不</b>触发——买家还在等货，配送仍然要做；</li>
 *   <li>未装配端口时（历史单测/纯交易场景）行为与改造前一致，不抛错。</li>
 * </ol>
 */
@DisplayName("V155 二手全额退款 → 跑腿来源失效通知（交易侧）")
class SecondhandSourceInvalidationHookTest {

    private static final long TENANT = 43L;
    private static final Instant T0 = Instant.parse("2026-11-07T02:00:00Z");
    private static final Money PRICE = Money.ofCnyMinor(10_000L);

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
    private final AtomicInteger sequence = new AtomicInteger();

    private final PublicId buyerId = PublicId.random();
    private final PublicId sellerId = PublicId.random();
    private final PublicId listingId = PublicId.random();
    private final PublicId payerAccount = PublicId.random();
    private final PublicId holdingAccount = PublicId.random();

    private final ActiveTenant buyer = tenant(buyerId);
    private final ActiveTenant seller = tenant(sellerId);

    private final CommercePolicy policy = new CommercePolicy(
            Duration.ofMinutes(15), Duration.ofMinutes(30), Duration.ofDays(3), Duration.ofHours(2),
            Duration.ofDays(10), Duration.ofDays(2), Duration.ofHours(2), Duration.ofHours(4),
            200, 300, 100, Duration.ofHours(6), Duration.ofMinutes(10), PublicId.random());

    private final TradeApplicationService service = new TradeApplicationService(orders, reservations,
            settlements, payments, notifications, idempotency, events, audit, identifiers, time, policy,
            UnitOfWork.passthrough());

    @Test
    @DisplayName("全额退款（退到 REFUNDED_FULL）触发一次收口通知，带租户与来源单号")
    void fullRefundNotifiesErrandSideOnce() {
        Recording rec = new Recording();
        service.setErrandInvalidation(rec);
        SecondhandOrder paid = pay(placed());

        refundFull(paid);

        assertThat(rec.calls).as("只通知一次").hasSize(1);
        assertThat(rec.calls.get(0).tenantId()).isEqualTo(TENANT);
        assertThat(rec.calls.get(0).sourceOrderId()).isEqualTo(paid.orderId());
        assertThat(rec.calls.get(0).traceId()).isEqualTo("refund-1");
    }

    @Test
    @DisplayName("部分退款不触发：钱只退一半说明货还要送，配送不能跟着停")
    void partialRefundDoesNotNotify() {
        Recording rec = new Recording();
        service.setErrandInvalidation(rec);
        SecondhandOrder paid = pay(placed());

        PublicId ticket = PublicId.random();
        service.requestRefund(new RequestRefund(TENANT, paid.orderId(), ticket, Money.ofCnyMinor(3_000L),
                "有点小瑕疵", null, "t"), buyer);
        service.approveRefund(new ApproveRefund(TENANT, paid.orderId(), ticket, Money.ofCnyMinor(3_000L),
                null, "卖家同意", "t"), seller);
        service.confirmRefund(new RefundReceipt(TENANT, paid.orderId(), ticket, Money.ofCnyMinor(3_000L),
                "refund-msg-1", "refund-1"));

        assertThat(rec.calls).isEmpty();
    }

    @Test
    @DisplayName("未装配端口：全额退款照常完成，不因为没人接这条线而失败")
    void defaultPortKeepsTradeBehaviourUnchanged() {
        SecondhandOrder paid = pay(placed());
        PublicId fullTicket = PublicId.random();
        service.requestRefund(new RequestRefund(TENANT, paid.orderId(), fullTicket, PRICE, "不想要了", null,
                "t"), buyer);
        service.approveRefund(new ApproveRefund(TENANT, paid.orderId(), fullTicket, PRICE, null, "卖家同意",
                "t"), seller);
        assertThat(service.confirmRefund(new RefundReceipt(TENANT, paid.orderId(), fullTicket,
                PRICE, "refund-msg-1", "refund-1"))).isNotNull();
    }

    // ------------------------------------------------------------------ 夹具

    private record Call(long tenantId, PublicId sourceOrderId, String traceId) {
    }

    private static final class Recording implements ErrandSourceInvalidationPort {

        private final List<Call> calls = new ArrayList<>();

        @Override
        public int invalidateSource(long tenantId, PublicId sourceOrderId, String traceId) {
            calls.add(new Call(tenantId, sourceOrderId, traceId));
            return 0;
        }
    }

    private SecondhandOrder placed() {
        reservations.stock(listingId, 1);
        return service.placeOrder(new PlaceSecondhandOrder(TENANT, listingId, sellerId, buyerId, "九成新材料",
                PRICE, 1, "t", null, null), buyer,
                IdempotencyKey.of(String.format("place-%06d", sequence.incrementAndGet())));
    }

    private SecondhandOrder pay(SecondhandOrder order) {
        PublicId paymentId = PublicId.random();
        payments.recordPayment(paymentId, order.orderId(), TENANT, order.price(), payerAccount, holdingAccount,
                time.now());
        return service.consumePaymentSucceeded(new PaymentSucceededNotice(TENANT, order.orderId(), paymentId,
                order.price(), "payment-" + sequence.incrementAndGet(), "t"));
    }

    private void refundFull(SecondhandOrder order) {
        PublicId ticket = PublicId.random();
        service.requestRefund(new RequestRefund(TENANT, order.orderId(), ticket, PRICE, "不想要了", null, "t"),
                buyer);
        service.approveRefund(new ApproveRefund(TENANT, order.orderId(), ticket, PRICE, null, "卖家同意", "t"),
                seller);
        service.confirmRefund(new RefundReceipt(TENANT, order.orderId(), ticket, PRICE, "refund-msg-1",
                "refund-1"));
    }

    private ActiveTenant tenant(PublicId actorId) {
        return new ActiveTenant(actorId, TENANT, TENANT, ActorRole.STUDENT, 1L, Set.of());
    }
}
