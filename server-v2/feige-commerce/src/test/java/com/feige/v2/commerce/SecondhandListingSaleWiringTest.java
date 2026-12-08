package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService.CancelOrder;
import com.feige.v2.commerce.application.TradeApplicationService.ConfirmReceipt;
import com.feige.v2.commerce.application.TradeApplicationService.PaymentSucceededNotice;
import com.feige.v2.commerce.application.TradeApplicationService.PlaceSecondhandOrder;
import com.feige.v2.commerce.application.TradeApplicationService.ShipOrder;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 商品成交态的<b>接线</b>：聚合层（{@code SecondhandListingSaleStateTest}）证明迁移规则本身，
 * 这里证明订单用例真的在正确的时机调用了它们——下单锁定、取消释放、确认收货售出。
 *
 * <p>少一条接线的后果都不是"少个字段"：没锁定 → 第二个买家能在同一秒下单同一件；
 * 没释放 → 取消后商品永远从校内列表消失；没售出 → 成交商品继续挂在在售列表里。
 */
class SecondhandListingSaleWiringTest {

    private static final long TENANT = 42L;
    private static final Instant T0 = Instant.parse("2026-10-23T02:00:00Z");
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
    private final CommerceFakes.SecondhandListings listings = new CommerceFakes.SecondhandListings();

    private final PublicId buyerId = PublicId.random();
    private final PublicId sellerId = PublicId.random();
    private final PublicId listingId = PublicId.random();
    private final PublicId payerAccount = PublicId.random();
    private final PublicId holdingAccount = PublicId.random();
    private int sequence;

    private final TradeApplicationService service = new TradeApplicationService(orders, reservations, settlements,
            payments, notifications, idempotency, events, audit, identifiers, time,
            new CommercePolicy(new com.feige.v2.commerce.domain.support.OrderTimeoutPolicy(
                    Duration.ofMinutes(15), Duration.ofMinutes(15), Duration.ofDays(3), Duration.ofMinutes(30),
                    Duration.ofDays(10), Duration.ofHours(2), Duration.ofMinutes(30), Duration.ofHours(2)),
                    200, 300, 100, Duration.ofHours(6), Duration.ofMinutes(10), PublicId.random()),
            UnitOfWork.passthrough(),
            (accountId, tenantId) -> new com.feige.v2.commerce.port.StudentVerificationSnapshotPort.Snapshot(
                    com.feige.v2.contracts.access.VerificationStatus.VERIFIED, tenantId, true),
            null, null, null, listings);

    private final ActiveTenant buyer = new ActiveTenant(buyerId, TENANT, TENANT, ActorRole.STUDENT, 1L, null);
    private final ActiveTenant seller = new ActiveTenant(sellerId, TENANT, TENANT, ActorRole.STUDENT, 1L, null);

    @Test
    @DisplayName("下单即锁定商品（ON_SALE→LOCKED），取消即放回在售")
    void placingLocksAndCancellingReleases() {
        seedOnSale();
        TradeApplicationService.PlaceSecondhandOrder command = new PlaceSecondhandOrder(TENANT, listingId,
                sellerId, buyerId, "服务接线用例商品", PRICE, 1, "t", null, null);

        var placed = service.placeOrder(command, buyer, IdempotencyKey.of("wire-place-" + ++sequence));
        assertThat(state()).as("下单成功就必须把商品收起，否则第二个买家能同时下单同一件")
                .isEqualTo(SecondhandListing.State.LOCKED);
        assertThat(version()).as("锁定走条件更新，版本必须推进").isEqualTo(2L);

        service.cancel(new CancelOrder(TENANT, placed.orderId(), null, "买家反悔", "t"), buyer);
        assertThat(state()).as("取消后商品必须回到在售，不能永久消失")
                .isEqualTo(SecondhandListing.State.ON_SALE);
        assertThat(version()).isEqualTo(3L);
    }

    @Test
    @DisplayName("确认收货即售出（LOCKED→SOLD），商品不再占在线额度")
    void confirmingReceiptMarksSold() {
        seedOnSale();
        var placed = service.placeOrder(new PlaceSecondhandOrder(TENANT, listingId, sellerId, buyerId,
                "服务接线用例商品", PRICE, 1, "t", null, null), buyer, IdempotencyKey.of("wire-sold-1"));
        PublicId paymentId = PublicId.random();
        payments.recordPayment(paymentId, placed.orderId(), TENANT, PRICE, payerAccount, holdingAccount,
                time.now());
        service.consumePaymentSucceeded(new PaymentSucceededNotice(TENANT, placed.orderId(), paymentId, PRICE,
                "wire-pay-1", "t"));
        service.ship(new ShipOrder(TENANT, placed.orderId(), "SF", "SF-WIRE-1", null, null, "t"), seller);

        service.confirmReceipt(new ConfirmReceipt(TENANT, placed.orderId(), null, null, "t"), buyer);

        assertThat(state()).as("成交后商品必须是 SOLD，否则会继续出现在在售列表里")
                .isEqualTo(SecondhandListing.State.SOLD);
        assertThat(SecondhandListing.State.SOLD.countsTowardQuota()).isFalse();
    }

    @Test
    @DisplayName("历史匿名商品即使仍标为在售，也不能通过订单用例直接预占")
    void legacyAnonymousListingCannotBeReserved() {
        reservations.stock(listingId, 1);
        listings.insert(new SecondhandListing(listingId, TENANT, sellerId, "历史匿名商品", "描述正文",
                ConditionLevel.GOOD, PRICE, "books", List.of(), ContactPolicy.DM_ONLY, true,
                SecondhandListing.State.ON_SALE, 0L, T0, T0, 1L, null, null, null));
        var command = new PlaceSecondhandOrder(TENANT, listingId, sellerId, buyerId,
                "历史匿名商品", PRICE, 1, "t", null, null);

        assertThatThrownBy(() -> service.placeOrder(command, buyer, IdempotencyKey.of("anon-place-1")))
                .isInstanceOf(V2Exception.class);
        assertThat(state()).isEqualTo(SecondhandListing.State.ON_SALE);
        assertThat(version()).isEqualTo(1L);
        assertThat(orders.orderStatsFor(TENANT, sellerId).sellerTotal()).isZero();
    }

    // ------------------------------------------------------------------ 夹具

    private void seedOnSale() {
        reservations.stock(listingId, 1);
        listings.insert(new SecondhandListing(listingId, TENANT, sellerId, "服务接线用例商品", "描述正文",
                ConditionLevel.GOOD, PRICE, "books", List.of(), ContactPolicy.DM_ONLY, false,
                SecondhandListing.State.ON_SALE, 0L, T0, T0, 1L, null, null, null));
    }

    private SecondhandListing.State state() {
        return listings.findById(listingId).orElseThrow().state();
    }

    private long version() {
        return listings.findById(listingId).orElseThrow().version();
    }
}
