package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService.CancelOrder;
import com.feige.v2.commerce.application.TradeApplicationService.ExecuteArbitration;
import com.feige.v2.commerce.application.TradeApplicationService.FileArbitration;
import com.feige.v2.commerce.application.TradeApplicationService.PaymentSucceededNotice;
import com.feige.v2.commerce.application.TradeApplicationService.PlaceSecondhandOrder;
import com.feige.v2.commerce.application.TradeApplicationService.RequestRefund;
import com.feige.v2.commerce.application.TradeApplicationService.RuleArbitration;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.SecondhandErrandPickupPort;
import com.feige.v2.commerce.port.SecondhandFeeSnapshotRepository;
import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 合票运费按"骑手取货线"切（owner 2026-11-14，规则第 2 条第二、三句）。
 *
 * <p>三句话：抽成只算商品金额不含运费（已由 {@code SecondhandFeeBreakdown} 不变量保证）；
 * 运费单独挂这张票、商品单上可查自己那一份；退款按取货线切——<b>未取货全退、已取货运费不退</b>。
 *
 * <p>这里守的是第三句的两个真实缺口：卖家忘了点发货时"取货事实"不落 shippingState，
 * 取消/退款仍能整票退走运费；仲裁执行不判取货线能让运费随退款一起退空、再让骑手结算对着空担保户。
 */
class SecondhandFreightPickupLineTest {

    private static final long TENANT = 77L;
    private static final Instant T0 = Instant.parse("2026-11-14T02:00:00Z");
    private static final Money ITEM = Money.ofCnyMinor(12_800L);
    private static final Money FREIGHT = Money.ofCnyMinor(500L);
    /** 买家实付 = 商品 12800 + 买家服务费 256（2%）+ 运费 500。 */
    private static final Money PAID = Money.ofCnyMinor(13_556L);
    /** 已取货后的退款上限：实付 − 运费（商品款与服务费都退，运费留下付骑手）。 */
    private static final Money CEILING = PAID.subtract(FREIGHT);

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
    private final FeeSnapshots snapshots = new FeeSnapshots();
    private final CommerceFakes.SecondhandSettings settings = configuredSettings();
    private final CommerceFakes.MembershipEntitlements memberships = new CommerceFakes.MembershipEntitlements();

    private final PublicId buyerId = PublicId.random();
    private final PublicId sellerId = PublicId.random();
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
            identifiers, time, policy, UnitOfWork.passthrough(), verifications, settings, memberships, snapshots,
            listings);

    @Test
    @DisplayName("抽成与卖家净额只按商品金额算：运费整笔挂在票上、不进平台收入、也不进卖家到账")
    void commissionAndSellerNetExcludeFreight() {
        SecondhandOrder paid = paidOrder();

        SecondhandFeeSnapshot snapshot = snapshots.find(TENANT, paid.orderId()).orElseThrow();
        assertThat(snapshot.itemAmount()).isEqualTo(ITEM);
        assertThat(snapshot.errandFee()).as("运费单独记一笔，商品单上可查自己那一份").isEqualTo(FREIGHT);
        assertThat(snapshot.buyerTotal()).as("合票：商品 + 买家服务费 + 运费").isEqualTo(PAID);
        // 本测试把费率钉成买家 2%、卖家 3%：佣金基数只能是商品金额。
        assertThat(snapshot.buyerServiceFee()).isEqualTo(Money.ofCnyMinor(256));
        assertThat(snapshot.sellerCommission()).as("3% × 商品金额，不含运费").isEqualTo(Money.ofCnyMinor(384));
        assertThat(snapshot.sellerNet()).isEqualTo(ITEM.subtract(Money.ofCnyMinor(384)));
        assertThat(snapshot.platformRevenue())
                .as("平台收入 = 买家服务费 + 卖家佣金；运费是替骑手代收，不是平台收入")
                .isEqualTo(Money.ofCnyMinor(640));
    }

    @Test
    @DisplayName("骑手已取货但卖家没点发货：取消订单被拒（不能靠 shippingState 蒙过取货线）")
    void cancelDeniedAfterPickupEvenWithoutShipFlag() {
        SecondhandOrder paid = paidOrder();
        service.setErrandPickup(pickup(true, true));

        assertThat(paid.shippingState()).isEqualTo(com.feige.v2.commerce.domain.trade.TradeShippingState.NOT_SHIPPED);
        assertThatThrownBy(() -> service.cancel(new CancelOrder(TENANT, paid.orderId(), null,
                "不想要了", "t-cancel-picked"), buyer))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode())
                        .isEqualTo(ErrorCode.TRADE_ALREADY_SHIPPED));
    }

    @Test
    @DisplayName("骑手已取货但卖家没点发货：买家退款申请被拒，只能等跑腿结案或走仲裁")
    void refundRequestDeniedAfterPickupEvenWithoutShipFlag() {
        SecondhandOrder paid = paidOrder();
        service.setErrandPickup(pickup(true, true));

        assertThatThrownBy(() -> service.requestRefund(new RequestRefund(TENANT, paid.orderId(),
                PublicId.random(), PAID, "不想要了", null, "t-refund-picked"), buyer))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode())
                        .isEqualTo(ErrorCode.TRADE_ALREADY_SHIPPED));
    }

    @Test
    @DisplayName("未取货：整票取消仍可全额退（含运费），取货线不动旧行为")
    void cancelBeforePickupStillRefundsEverything() {
        SecondhandOrder paid = paidOrder();
        service.setErrandPickup(pickup(true, false));

        SecondhandOrder cancelled = service.cancel(new CancelOrder(TENANT, paid.orderId(), null,
                "不想要了", "t-cancel-unpicked"), buyer);
        assertThat(cancelled.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(settlements.submissions()).hasSize(1);
        assertThat(settlements.submissions().get(0).amount())
                .as("未取货整票取消：商品 + 服务费 + 运费一起退")
                .isEqualTo(PAID);
    }

    @Test
    @DisplayName("已取货：裁全额退款按含运费金额被拒，按商品可退金额通过并只退这一笔")
    void arbitrationRefundCappedToGoodsAfterPickup() {
        SecondhandOrder paid = paidOrder();
        service.setErrandPickup(pickup(true, true));
        PublicId caseId = fileCase(paid);

        assertThatThrownBy(() -> service.ruleArbitration(new RuleArbitration(TENANT, paid.orderId(), caseId,
                com.feige.v2.commerce.domain.support.ArbitrationCase.Ruling.REFUND_FULL, PAID,
                "APPROVAL-ARB", "判全额退款", "t-rule-full"), admin()))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> {
                    assertThat(((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(ex.getMessage()).contains("运费不参与退款").contains("最多可退");
                });

        Money ceiling = CEILING;
        service.ruleArbitration(new RuleArbitration(TENANT, paid.orderId(), caseId,
                com.feige.v2.commerce.domain.support.ArbitrationCase.Ruling.REFUND_PARTIAL, ceiling,
                "APPROVAL-ARB", "按商品款退", "t-rule-goods"), admin());

        var submission = service.executeArbitration(new ExecuteArbitration(TENANT, paid.orderId(), caseId,
                "执行裁决", "t-exec-goods"), admin()).orElseThrow();
        assertThat(submission.command().amount()).as("运费留在担保里等骑手结算").isEqualTo(CEILING);
    }

    // ------------------------------------------------------------------ 装配

    private PublicId fileCase(SecondhandOrder paid) {
        SecondhandOrder filed = service.fileArbitration(new FileArbitration(TENANT, paid.orderId(), sellerId,
                "商品与描述不符，要求退款", "t-file"), buyer);
        return filed.latestArbitrationCaseId();
    }

    private SecondhandOrder paidOrder() {
        PublicId listingId = PublicId.random();
        listings.insert(SecondhandListing.publish(new SecondhandListing.NewListing(
                listingId, TENANT, sellerId, "合票运费测试商品", "九成新", SecondhandListing.ConditionLevel.GOOD,
                ITEM, null, List.of(), SecondhandListing.ContactPolicy.DM_ONLY, false, false, time.now(),
                null, null, SecondhandListing.TradeMode.F2F)));
        reservations.stock(listingId, 1);
        PublicId orderId = PublicId.random();
        SecondhandOrder placed = service.placeOrder(new PlaceSecondhandOrder(
                        TENANT, listingId, sellerId, buyerId, "合票运费测试商品", ITEM, 1,
                        "t-place-" + orderId.value(), null, null, FREIGHT),
                buyer, IdempotencyKey.of("place-freight-" + orderId.value()));
        PublicId paymentId = PublicId.random();
        payments.recordPayment(paymentId, placed.orderId(), TENANT, placed.price(), payerAccount, holdingAccount,
                time.now());
        return service.consumePaymentSucceeded(new PaymentSucceededNotice(TENANT, placed.orderId(), paymentId,
                placed.price(), "pay-freight-" + orderId.value(), "t-place-" + orderId.value()));
    }

    /** 取货线双事实：{@code notYet} = 是否还没取货，{@code picked} = 是否已交骑手。 */
    private static SecondhandErrandPickupPort pickup(boolean notYet, boolean picked) {
        return new SecondhandErrandPickupPort() {
            @Override
            public boolean notYetHandedOver(long tenantId, PublicId secondhandOrderId) {
                return notYet;
            }

            @Override
            public boolean handedOverToRider(long tenantId, PublicId secondhandOrderId) {
                return picked;
            }
        };
    }

    private static ActiveTenant admin() {
        return new ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.PLATFORM_ADMIN, 1L, Set.of());
    }

    private static ActiveTenant tenant(PublicId actorId) {
        return new ActiveTenant(actorId, TENANT, TENANT, ActorRole.STUDENT, 1L, Set.of());
    }

    private static CommerceFakes.SecondhandSettings configuredSettings() {
        CommerceFakes.SecondhandSettings fake = new CommerceFakes.SecondhandSettings();
        SecondhandGlobalSettings defaults = SecondhandGlobalSettings.defaults();
        fake.put(TENANT, new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(), defaults.expiryHandling(),
                defaults.notificationTemplates(), new SecondhandGlobalSettings.FeePolicy(200, 300, 0, 0)));
        return fake;
    }

    private static final class FeeSnapshots implements SecondhandFeeSnapshotRepository {
        private final Map<PublicId, SecondhandFeeSnapshot> store = new ConcurrentHashMap<>();

        @Override
        public boolean insert(SecondhandFeeSnapshot snapshot) {
            return store.putIfAbsent(snapshot.orderId(), snapshot) == null;
        }

        @Override
        public Optional<SecondhandFeeSnapshot> find(long tenantId, PublicId orderId) {
            return Optional.ofNullable(store.get(orderId)).filter(s -> s.tenantId() == tenantId);
        }

        @Override
        public boolean update(SecondhandFeeSnapshot snapshot) {
            return store.replace(snapshot.orderId(), snapshot) != null;
        }

        @Override
        public long sumPlatformRevenueMinor(long tenantId) {
            return store.values().stream().filter(s -> s.tenantId() == tenantId)
                    .mapToLong(s -> s.platformRevenue().minor()).sum();
        }

        @Override
        public com.feige.v2.kernel.pagination.CursorPage<SecondhandFeeSnapshot> listForAdmin(
                long tenantId, PublicId cursor, int limit) {
            return com.feige.v2.kernel.pagination.CursorPage.of(java.util.List.of(), null);
        }
    }
}
