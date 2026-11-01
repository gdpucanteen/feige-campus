package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService.ApproveRefund;
import com.feige.v2.commerce.application.TradeApplicationService.PaymentSucceededNotice;
import com.feige.v2.commerce.application.TradeApplicationService.PlaceSecondhandOrder;
import com.feige.v2.commerce.application.TradeApplicationService.RefundReceipt;
import com.feige.v2.commerce.application.TradeApplicationService.RequestRefund;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * REF-01：全额退款完成后商品必须回到 ON_SALE，否则卖家会永久失去一件已退款商品。
 *
 * <p>回归口径：下单把 ON_SALE 锁成 LOCKED；取消/关闭有回滚，退款路径此前漏了回滚。
 * 这个用例在修复前必须失败（listing 仍为 LOCKED），修复后通过。
 */
class SecondhandRefundRelistsListingTest {

    private static final long TENANT = 77L;
    private static final Instant T0 = Instant.parse("2026-10-31T09:00:00Z");
    private static final Money PRICE = Money.ofCnyMinor(9_900L);

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final CommerceFakes.SecondhandOrders orders = new CommerceFakes.SecondhandOrders();
    private final CommerceFakes.SecondhandListings listings = new CommerceFakes.SecondhandListings();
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
    private final PublicId listingId = PublicId.random();
    private final PublicId payerAccount = PublicId.random();
    private final PublicId holdingAccount = PublicId.random();

    private final ActiveTenant buyer = tenant(buyerId);
    private final ActiveTenant seller = tenant(sellerId);

    private final CommercePolicy policy = new CommercePolicy(
            Duration.ofMinutes(15), Duration.ofMinutes(30), Duration.ofDays(3), Duration.ofHours(2),
            Duration.ofDays(10), Duration.ofDays(2), Duration.ofHours(2), Duration.ofHours(4),
            200, 300, 100, Duration.ofHours(6), Duration.ofMinutes(10), PublicId.random());

    private final StudentVerificationSnapshotPort verifications = (accountId, tenantId) ->
            new StudentVerificationSnapshotPort.Snapshot(VerificationStatus.VERIFIED, tenantId, true);

    private final TradeApplicationService service = new TradeApplicationService(
            orders, reservations, settlements, payments, notifications, idempotency, events, audit,
            identifiers, time, policy, UnitOfWork.passthrough(), verifications, null, null, null, listings);

    @Test
    @DisplayName("全额退款完成后：商品回到 ON_SALE，预占释放，可再次下单")
    void fullRefundReleasesListingToOnSale() {
        listings.insert(SecondhandListing.publish(new SecondhandListing.NewListing(
                listingId, TENANT, sellerId, "退款回滚测试商品", "九成新", SecondhandListing.ConditionLevel.GOOD,
                PRICE, null, List.of(), SecondhandListing.ContactPolicy.DM_ONLY, false, false, T0,
                null, null, SecondhandListing.TradeMode.F2F)));
        reservations.stock(listingId, 1);

        SecondhandOrder placed = service.placeOrder(new PlaceSecondhandOrder(
                        TENANT, listingId, sellerId, buyerId, "退款回滚测试商品", PRICE, 1, "t-refund-relist", null, null),
                buyer, IdempotencyKey.of("refund-relist-place"));
        assertThat(stateOfListing()).isEqualTo(SecondhandListing.State.LOCKED);

        PublicId paymentId = PublicId.random();
        payments.recordPayment(paymentId, placed.orderId(), TENANT, PRICE, payerAccount, holdingAccount, T0);
        SecondhandOrder paid = service.consumePaymentSucceeded(new PaymentSucceededNotice(
                TENANT, placed.orderId(), paymentId, PRICE, "pay-msg-refund-relist", "t-refund-relist"));
        assertThat(paid.paymentState()).isEqualTo(PaymentState.PAID);

        PublicId ticketId = PublicId.random();
        service.requestRefund(new RequestRefund(TENANT, paid.orderId(), ticketId, PRICE,
                "不想要了", null, "t-refund-relist"), buyer);
        SecondhandOrder pending = service.findForActor(seller, paid.orderId());
        assertThat(pending.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(pending.pendingRefundAmount()).isEqualTo(PRICE);
        service.approveSellerRefund(seller, paid.orderId(), "卖家同意", "t-refund-relist");
        PublicId approvedTicket = service.findForActor(seller, paid.orderId()).pendingRefundTicket();
        assertThat(approvedTicket).isNotNull();
        SecondhandOrder refunded = service.confirmRefund(new RefundReceipt(TENANT, paid.orderId(), approvedTicket,
                PRICE, "refund-msg-refund-relist", "t-refund-relist"));

        assertThat(refunded.orderState()).isEqualTo(TradeOrderState.CANCELLED);
        assertThat(refunded.paymentState()).isEqualTo(PaymentState.REFUNDED_FULL);
        assertThat(stateOfListing())
                .as("全额退款后商品必须回到在售，否则卖家永久失去这件商品")
                .isEqualTo(SecondhandListing.State.ON_SALE);
        assertThat(reservations.available(listingId))
                .as("付款时预约已 CONSUMED；退款终态必须把库存一并归还，否则商品在售但库存为 0，下一单必失败")
                .isEqualTo(1);
    }

    private SecondhandListing.State stateOfListing() {
        return listings.findById(listingId).orElseThrow().state();
    }

    private static ActiveTenant tenant(PublicId actorId) {
        return new ActiveTenant(actorId, TENANT, TENANT, ActorRole.STUDENT, 1L, Set.of());
    }
}
