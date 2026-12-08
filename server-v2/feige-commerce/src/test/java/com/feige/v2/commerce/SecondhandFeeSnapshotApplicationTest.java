package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import com.feige.v2.commerce.application.SecondhandPayoutHoldService;
import com.feige.v2.commerce.application.SecondhandCheckoutQuoteSigner;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.fakes.PayoutHoldFakes;
import com.feige.v2.commerce.port.SecondhandFeeSnapshotRepository;
import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository;
import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.Test;

class SecondhandFeeSnapshotApplicationTest {

    private static final long TENANT = 42L;
    private static final Instant T0 = Instant.parse("2026-09-18T10:00:00Z");

    @Test
    void expiredCheckoutQuoteLeavesStockAvailableAndSuccessfulRequestsCanStillReplay() {
        var time = TimeProvider.mutable(T0);
        var orders = new CommerceFakes.SecondhandOrders();
        var reservations = new CommerceFakes.Reservations();
        var listings = new CommerceFakes.SecondhandListings();
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId listingId = PublicId.random();
        Money price = Money.ofCnyMinor(2_000);
        var listing = SecondhandListing.publish(new SecondhandListing.NewListing(listingId, TENANT, seller,
                "报价有效期", "二手教材", SecondhandListing.ConditionLevel.GOOD, price, null, List.of(),
                SecondhandListing.ContactPolicy.DM_ONLY, false, false, T0, null, null, SecondhandListing.TradeMode.F2F));
        listings.insert(listing);
        reservations.stock(listingId, 1);
        var snapshots = new RecordingFeeSnapshots();
        var service = new TradeApplicationService(orders, reservations, new CommerceFakes.Settlements(),
                new CommerceFakes.Payments(), new CommerceFakes.Notifications(), new CommerceFakes.Idempotency(),
                new CommerceFakes.Events(), new CommerceFakes.Audit(), new CommerceFakes.Identifiers(), time,
                commercePolicy(), UnitOfWork.passthrough(), verified(), new CommerceFakes.SecondhandSettings(),
                new CommerceFakes.MembershipEntitlements(), snapshots, listings);
        service.setCheckoutQuoteSigner(new SecondhandCheckoutQuoteSigner(new byte[32]));
        var quote = service.quoteCheckout(tenant(buyer), listing, null, Money.ZERO_CNY, null);
        assertThat(quote.expiresAt()).isEqualTo(T0.plus(Duration.ofMinutes(10)));
        assertThat(quote.quoteFingerprint()).matches("[0-9a-f]{64}");
        var stale = quotedOrder(listing, buyer, quote.quoteFingerprint());
        time.advance(Duration.ofMinutes(10));

        assertThatThrownBy(() -> service.placeOrder(stale, tenant(buyer), IdempotencyKey.of("expired-quote")))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode())
                                .isEqualTo(com.feige.v2.kernel.error.ErrorCode.OPTIMISTIC_LOCK_CONFLICT));
        assertThat(reservations.availableStock(listingId, TENANT)).isOne();

        var refreshed = service.quoteCheckout(tenant(buyer), listing, null, Money.ZERO_CNY, null);
        String token = refreshed.quoteFingerprint();
        String tampered = token.substring(0, 16) + (token.charAt(16) == '0' ? '1' : '0') + token.substring(17);
        assertThatThrownBy(() -> service.placeOrder(quotedOrder(listing, buyer, tampered), tenant(buyer),
                IdempotencyKey.of("tampered-quote")))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode())
                                .isEqualTo(com.feige.v2.kernel.error.ErrorCode.OPTIMISTIC_LOCK_CONFLICT));
        assertThat(reservations.availableStock(listingId, TENANT)).isOne();
        assertThat(snapshots.store).isEmpty();
        var command = quotedOrder(listing, buyer, token);
        var key = IdempotencyKey.of("refreshed-quote");
        var accepted = service.placeOrder(command, tenant(buyer), key);
        time.advance(Duration.ofMinutes(10));
        assertThat(service.placeOrder(command, tenant(buyer), key).orderId()).isEqualTo(accepted.orderId());
        assertThat(reservations.availableStock(listingId, TENANT)).isZero();
        assertThat(snapshots.store).containsOnlyKeys(accepted.orderId());
    }

    private static TradeApplicationService.PlaceSecondhandOrder quotedOrder(
            SecondhandListing listing, PublicId buyer, String fingerprint) {
        return new TradeApplicationService.PlaceSecondhandOrder(TENANT, listing.listingId(), listing.sellerId(),
                buyer, listing.title(), listing.price(), 1, "quote", null, null, Money.ZERO_CNY,
                null, List.of(), listing.version(), listing.version(), null, fingerprint);
    }

    @Test
    void paymentAdmissionRejectsMissingOrMismatchedFrozenFeeSnapshot() {
        CommerceFakes.SecondhandOrders orders = new CommerceFakes.SecondhandOrders();
        RecordingFeeSnapshots snapshots = new RecordingFeeSnapshots();
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        SecondhandOrder order = SecondhandOrder.open(new SecondhandOrder.NewOrder(PublicId.random(), TENANT,
                "SH-PAYMENT-SNAPSHOT", PublicId.random(), seller, buyer, "二手教材", Money.ofCnyMinor(10_000),
                T0, null, null)).reserve(com.feige.v2.commerce.domain.trade.TradeOrderState.CREATED, 1L, T0);
        orders.put(order);
        UnitOfWork transaction = new UnitOfWork() {
            @Override
            public <T> T inTransaction(Supplier<T> action) {
                return action.get();
            }

            @Override
            public boolean inTransaction() {
                return true;
            }
        };
        TradeApplicationService service = new TradeApplicationService(orders, new CommerceFakes.Reservations(),
                new CommerceFakes.Settlements(), new CommerceFakes.Payments(), new CommerceFakes.Notifications(),
                new CommerceFakes.Idempotency(), new CommerceFakes.Events(), new CommerceFakes.Audit(),
                new CommerceFakes.Identifiers(), TimeProvider.mutable(T0), commercePolicy(), transaction,
                verified(), new CommerceFakes.SecondhandSettings(),
                new CommerceFakes.MembershipEntitlements(), snapshots);

        assertThatThrownBy(() -> service.findForActorForUpdate(tenant(buyer), order.orderId()))
                .hasMessageContaining("费用快照");
        snapshots.insert(new SecondhandFeeSnapshot(TENANT, order.orderId(), Money.ofCnyMinor(9_000),
                Money.ZERO_CNY, Money.ZERO_CNY, Money.ofCnyMinor(9_000), Money.ofCnyMinor(9_000),
                Money.ZERO_CNY, T0));
        assertThatThrownBy(() -> service.findForActorForUpdate(tenant(buyer), order.orderId()))
                .hasMessageContaining("费用快照");
        snapshots.update(new SecondhandFeeSnapshot(TENANT, order.orderId(), Money.ofCnyMinor(10_000),
                Money.ZERO_CNY, Money.ZERO_CNY, Money.ofCnyMinor(10_000), Money.ofCnyMinor(10_000),
                Money.ZERO_CNY, T0));
        assertThat(service.findForActorForUpdate(tenant(buyer), order.orderId()).price())
                .isEqualTo(Money.ofCnyMinor(10_000));
    }

    @Test
    void activePaymentIntentPreventsRepricingEvenBeforePaymentEventArrives() {
        CommerceFakes.SecondhandOrders orders = new CommerceFakes.SecondhandOrders();
        CommerceFakes.Payments payments = new CommerceFakes.Payments();
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        SecondhandOrder order = SecondhandOrder.open(new SecondhandOrder.NewOrder(PublicId.random(), TENANT,
                "SH-LIVE-PAYMENT", PublicId.random(), seller, buyer, "二手教材", Money.ofCnyMinor(10_000),
                T0, null, null)).reserve(com.feige.v2.commerce.domain.trade.TradeOrderState.CREATED, 1L, T0);
        orders.put(order);
        payments.markLiveSecondhand(TENANT, order.orderId());
        TradeApplicationService service = new TradeApplicationService(orders, new CommerceFakes.Reservations(),
                new CommerceFakes.Settlements(), payments, new CommerceFakes.Notifications(),
                new CommerceFakes.Idempotency(), new CommerceFakes.Events(), new CommerceFakes.Audit(),
                new CommerceFakes.Identifiers(), TimeProvider.mutable(T0), commercePolicy(),
                UnitOfWork.passthrough());

        assertThatThrownBy(() -> service.reprice(new TradeApplicationService.Reprice(TENANT, order.orderId(),
                Money.ofCnyMinor(9_000), "live-payment-reprice"), tenant(seller)))
                .hasMessageContaining("支付单");
        assertThat(orders.findByIdInTenant(order.orderId(), TENANT).orElseThrow().price())
                .isEqualTo(Money.ofCnyMinor(10_000));
    }

    @Test
    void placeOrderFreezesBuyerTotalAndFeeSnapshotFromGlobalPolicy() {
        TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
        CommerceFakes.SecondhandOrders orders = new CommerceFakes.SecondhandOrders();
        CommerceFakes.Reservations reservations = new CommerceFakes.Reservations();
        CommerceFakes.Settlements settlements = new CommerceFakes.Settlements();
        CommerceFakes.Payments payments = new CommerceFakes.Payments();
        CommerceFakes.Notifications notifications = new CommerceFakes.Notifications();
        CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
        CommerceFakes.Events events = new CommerceFakes.Events();
        CommerceFakes.Audit audit = new CommerceFakes.Audit();
        CommerceFakes.Identifiers identifiers = new CommerceFakes.Identifiers();
        CommerceFakes.SecondhandSettings settings = new CommerceFakes.SecondhandSettings();
        CommerceFakes.MembershipEntitlements memberships = new CommerceFakes.MembershipEntitlements();
        RecordingFeeSnapshots snapshots = new RecordingFeeSnapshots();
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId listing = PublicId.random();
        reservations.stock(listing, 1);
        SecondhandGlobalSettings defaults = SecondhandGlobalSettings.defaults();
        SecondhandGlobalSettings configured = new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(), defaults.expiryHandling(),
                defaults.notificationTemplates(), new SecondhandGlobalSettings.FeePolicy(500, 1_000, 0, 0));
        settings.put(1, configured);

        TradeApplicationService service = new TradeApplicationService(orders, reservations, settlements, payments,
                notifications, idempotency, events, audit, identifiers, time, commercePolicy(), UnitOfWork.passthrough(),
                verified(), settings, memberships, snapshots);

        TradeApplicationService.PlaceSecondhandOrder command = new TradeApplicationService.PlaceSecondhandOrder(
                TENANT, listing, seller, buyer, "二手教材", Money.ofCnyMinor(10_000), 1, "fee-freeze", null, null);
        var placed = service.placeOrder(command, tenant(buyer), IdempotencyKey.of("fee-freeze-key"));

        assertThat(placed.price()).isEqualTo(Money.ofCnyMinor(10_500));
        SecondhandFeeSnapshot snapshot = snapshots.find(TENANT, placed.orderId()).orElseThrow();
        assertThat(snapshot.itemAmount()).isEqualTo(Money.ofCnyMinor(10_000));
        assertThat(snapshot.buyerServiceFee()).isEqualTo(Money.ofCnyMinor(500));
        assertThat(snapshot.sellerCommission()).isEqualTo(Money.ofCnyMinor(1_000));
        assertThat(snapshot.buyerTotal()).isEqualTo(Money.ofCnyMinor(10_500));
        assertThat(snapshot.sellerNet()).isEqualTo(Money.ofCnyMinor(9_000));
        assertThat(snapshot.platformRevenue()).isEqualTo(Money.ofCnyMinor(1_500));
    }

    @Test
    void placeOrderMergesBuyerPaidErrandFeeIntoOneTicket() {
        TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
        CommerceFakes.SecondhandOrders orders = new CommerceFakes.SecondhandOrders();
        CommerceFakes.Reservations reservations = new CommerceFakes.Reservations();
        CommerceFakes.Settlements settlements = new CommerceFakes.Settlements();
        CommerceFakes.Payments payments = new CommerceFakes.Payments();
        CommerceFakes.Notifications notifications = new CommerceFakes.Notifications();
        CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
        CommerceFakes.Events events = new CommerceFakes.Events();
        CommerceFakes.Audit audit = new CommerceFakes.Audit();
        CommerceFakes.Identifiers identifiers = new CommerceFakes.Identifiers();
        CommerceFakes.SecondhandSettings settings = new CommerceFakes.SecondhandSettings();
        CommerceFakes.MembershipEntitlements memberships = new CommerceFakes.MembershipEntitlements();
        RecordingFeeSnapshots snapshots = new RecordingFeeSnapshots();
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId listing = PublicId.random();
        reservations.stock(listing, 1);
        SecondhandGlobalSettings defaults = SecondhandGlobalSettings.defaults();
        SecondhandGlobalSettings configured = new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(), defaults.expiryHandling(),
                defaults.notificationTemplates(), new SecondhandGlobalSettings.FeePolicy(500, 1_000, 0, 0));
        settings.put(1, configured);

        TradeApplicationService service = new TradeApplicationService(orders, reservations, settlements, payments,
                notifications, idempotency, events, audit, identifiers, time, commercePolicy(), UnitOfWork.passthrough(),
                verified(), settings, memberships, snapshots);

        // 商品 100 元 + 买家服务费 5 元 + 跑腿费 3 元 = 一次付 108 元（owner 口述的"五十块 + 五块运费一起付"）
        TradeApplicationService.PlaceSecondhandOrder command = new TradeApplicationService.PlaceSecondhandOrder(
                TENANT, listing, seller, buyer, "二手教材", Money.ofCnyMinor(10_000), 1, "merge-pay", null, null,
                Money.ofCnyMinor(300), 5);
        var placed = service.placeOrder(command, tenant(buyer), IdempotencyKey.of("merge-pay-key"));

        assertThat(placed.price())
                .as("订单价就是支付意图金额 = 商品款 + 买家服务费 + 跑腿费")
                .isEqualTo(Money.ofCnyMinor(10_800));
        SecondhandFeeSnapshot snapshot = snapshots.find(TENANT, placed.orderId()).orElseThrow();
        assertThat(snapshot.errandFee()).isEqualTo(Money.ofCnyMinor(300));
        assertThat(snapshot.errandPricingRevision()).isEqualTo(5);
        assertThat(snapshot.buyerTotal()).isEqualTo(Money.ofCnyMinor(10_800));
        assertThat(snapshot.sellerNet())
                .as("跑腿费一分都不进卖家结算款")
                .isEqualTo(Money.ofCnyMinor(9_000));
        assertThat(snapshot.platformRevenue())
                .as("跑腿费是代收不是平台佣金：平台收入仍只是买家服务费 + 卖家佣金")
                .isEqualTo(Money.ofCnyMinor(1_500));

        settings.put(2, new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(), defaults.expiryHandling(),
                defaults.notificationTemplates(), SecondhandGlobalSettings.FeePolicy.defaults()));
        assertThatThrownBy(() -> service.reprice(new TradeApplicationService.Reprice(TENANT, placed.orderId(),
                Money.ofCnyMinor(10_100), "item-price-increase"), tenant(seller)))
                .hasMessageContaining("商品价只允许下调");
        settings.put(3, configured);

        var repriced = service.reprice(new TradeApplicationService.Reprice(TENANT, placed.orderId(),
                Money.ofCnyMinor(9_000), "merge-pay-reprice"), tenant(seller));
        SecondhandFeeSnapshot repricedSnapshot = snapshots.find(TENANT, placed.orderId()).orElseThrow();
        assertThat(repricedSnapshot.itemAmount()).isEqualTo(Money.ofCnyMinor(9_000));
        assertThat(repricedSnapshot.buyerTotal()).isEqualTo(Money.ofCnyMinor(9_750));
        assertThat(repriced.order().price())
                .as("降价后的订单支付金额必须等于同事务重算的费用快照")
                .isEqualTo(repricedSnapshot.buyerTotal());
        assertThat(repricedSnapshot.sellerNet()).isEqualTo(Money.ofCnyMinor(8_100));
        assertThat(repricedSnapshot.errandFee()).isEqualTo(Money.ofCnyMinor(300));
        assertThat(repricedSnapshot.errandPricingRevision())
                .as("商品降价重算分账时保留已付款运费采用的价目版本")
                .isEqualTo(5);
        PublicId paymentId = PublicId.random();
        payments.recordPayment(paymentId, placed.orderId(), TENANT, repricedSnapshot.buyerTotal(),
                PublicId.random(), PublicId.random(), T0);
        SecondhandOrder paid = service.consumePaymentSucceeded(new TradeApplicationService.PaymentSucceededNotice(
                TENANT, placed.orderId(), paymentId, repricedSnapshot.buyerTotal(),
                "reprice-payment", "reprice-payment-trace"));
        assertThat(paid.paidAmount()).isEqualTo(repricedSnapshot.buyerTotal());
    }

    @Test
    void placeOrderAsActiveMemberFreezesDiscountedFeeSnapshot() {
        TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
        CommerceFakes.SecondhandOrders orders = new CommerceFakes.SecondhandOrders();
        CommerceFakes.Reservations reservations = new CommerceFakes.Reservations();
        CommerceFakes.Settlements settlements = new CommerceFakes.Settlements();
        CommerceFakes.Payments payments = new CommerceFakes.Payments();
        CommerceFakes.Notifications notifications = new CommerceFakes.Notifications();
        CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
        CommerceFakes.Events events = new CommerceFakes.Events();
        CommerceFakes.Audit audit = new CommerceFakes.Audit();
        CommerceFakes.Identifiers identifiers = new CommerceFakes.Identifiers();
        CommerceFakes.SecondhandSettings settings = new CommerceFakes.SecondhandSettings();
        CommerceFakes.MembershipEntitlements memberships = new CommerceFakes.MembershipEntitlements();
        RecordingFeeSnapshots snapshots = new RecordingFeeSnapshots();
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId listing = PublicId.random();
        reservations.stock(listing, 1);

        // 5% 买家服务费 / 10% 卖家佣金，会员各减免 20%（2000 bps）。
        SecondhandGlobalSettings defaults = SecondhandGlobalSettings.defaults();
        SecondhandGlobalSettings configured = new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(), defaults.expiryHandling(),
                defaults.notificationTemplates(), new SecondhandGlobalSettings.FeePolicy(500, 1_000, 2_000, 2_000));
        settings.put(TENANT, configured);

        // 给买家种一份已激活且未到期的会员权益。
        var pending = com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository.Entitlement
                .pending(PublicId.random(), TENANT, buyer,
                        new com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository.Entitlement.Plan(
                                SecondhandGlobalSettings.PlanCode.MONTHLY, 30),
                        800, "CNY", 10, T0);
        memberships.insert(pending);
        var activated = pending.activate(PublicId.random(), T0.minusSeconds(60), null);
        memberships.compareAndSet(activated,
                com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository.Entitlement.State.PENDING, 1L);

        TradeApplicationService service = new TradeApplicationService(orders, reservations, settlements, payments,
                notifications, idempotency, events, audit, identifiers, time, commercePolicy(), UnitOfWork.passthrough(),
                verified(), settings, memberships, snapshots);

        TradeApplicationService.PlaceSecondhandOrder command = new TradeApplicationService.PlaceSecondhandOrder(
                TENANT, listing, seller, buyer, "二手教材会员单", Money.ofCnyMinor(10_000), 1, "member-discount", null, null);
        var placed = service.placeOrder(command, tenant(buyer), IdempotencyKey.of("member-discount-key"));

        // 会员：买家服务费 500*(1-20%)=400，卖家佣金 1000*(1-20%)=800。
        assertThat(placed.price()).isEqualTo(Money.ofCnyMinor(10_400));
        SecondhandFeeSnapshot snapshot = snapshots.find(TENANT, placed.orderId()).orElseThrow();
        assertThat(snapshot.buyerServiceFee()).isEqualTo(Money.ofCnyMinor(400));
        assertThat(snapshot.sellerCommission()).isEqualTo(Money.ofCnyMinor(800));
        assertThat(snapshot.buyerTotal()).isEqualTo(Money.ofCnyMinor(10_400));
        assertThat(snapshot.sellerNet()).isEqualTo(Money.ofCnyMinor(9_200));
        assertThat(snapshot.platformRevenue()).isEqualTo(Money.ofCnyMinor(1_200));
    }

    @Test
    void commissionAndPayoutMustBothArriveBeforeSettlementCompletes() {
        PaidOrder fixture = paidOrder(500, 1_000, 1);
        var release = fixture.service.releaseEscrow(new TradeApplicationService.ReleaseEscrow(
                        TENANT, fixture.order.orderId(), "release-two-legs", "trace-release-two-legs"),
                tenant(fixture.seller));
        var fee = fixture.settlements.acceptedOf(
                com.feige.v2.contracts.money.SettlementCommand.SettlementKind.SECONDHAND_PLATFORM_FEE).get(0);
        var payout = fixture.settlements.acceptedOf(
                com.feige.v2.contracts.money.SettlementCommand.SettlementKind.ESCROW_RELEASE).get(0);

        SecondhandOrder afterFee = fixture.service.recordSettlementResult(receipt(fee, true));
        assertThat(afterFee.settlementState())
                .as("只到佣金不能把卖家的放款腿当作已完成")
                .isEqualTo(com.feige.v2.commerce.domain.support.SettlementState.SETTLEMENT_REQUESTED);

        SecondhandOrder settled = fixture.service.recordSettlementResult(receipt(payout, true));
        assertThat(settled.settlementState())
                .isEqualTo(com.feige.v2.commerce.domain.support.SettlementState.SETTLED);
        assertThat(release.outcome()).isEqualTo(com.feige.v2.commerce.port.SettlementCommandPort.Outcome.ACCEPTED);
    }

    @Test
    void failedPayoutCanRetryWithoutLosingSuccessfulCommissionLeg() {
        PaidOrder fixture = paidOrder(500, 1_000, 1);
        String payoutEvent = fixture.order.orderId().value() + ":ESCROW_RELEASE";
        fixture.settlements.reject(payoutEvent);
        var first = fixture.service.releaseEscrow(new TradeApplicationService.ReleaseEscrow(
                        TENANT, fixture.order.orderId(), "release-retry", "trace-release-retry"),
                tenant(fixture.seller));
        assertThat(first.outcome()).isEqualTo(com.feige.v2.commerce.port.SettlementCommandPort.Outcome.REJECTED);
        var fee = fixture.settlements.acceptedOf(
                com.feige.v2.contracts.money.SettlementCommand.SettlementKind.SECONDHAND_PLATFORM_FEE).get(0);
        fixture.service.recordSettlementResult(receipt(fee, true));

        fixture.settlements.allow(payoutEvent);
        fixture.service.releaseEscrow(new TradeApplicationService.ReleaseEscrow(
                        TENANT, fixture.order.orderId(), "release-retry", "trace-release-retry"),
                tenant(fixture.seller));
        SettlementCommand payout = fixture.settlements.acceptedOf(
                com.feige.v2.contracts.money.SettlementCommand.SettlementKind.ESCROW_RELEASE).get(0);
        SecondhandOrder settled = fixture.service.recordSettlementResult(receipt(payout, true));

        assertThat(settled.settlementState())
                .isEqualTo(com.feige.v2.commerce.domain.support.SettlementState.SETTLED);
        assertThat(fixture.settlements.submissionCount(
                com.feige.v2.contracts.money.SettlementCommand.SettlementKind.SECONDHAND_PLATFORM_FEE)).isEqualTo(2);
    }

    @Test
    void payoutHoldStartsOnlyWhenFundsActuallyArrive() {
        PaidOrder fixture = paidOrder(0, 0, 1);
        fixture.service.releaseEscrow(new TradeApplicationService.ReleaseEscrow(
                        TENANT, fixture.order.orderId(), "release-hold", "trace-release-hold"),
                tenant(fixture.seller));
        SettlementCommand payout = fixture.settlements.acceptedOf(
                com.feige.v2.contracts.money.SettlementCommand.SettlementKind.ESCROW_RELEASE).get(0);

        assertThat(fixture.holds.find(TENANT, fixture.order.orderId()))
                .as("命令 ACCEPTED 只是排队，不得提前占用冻结额度或启动计时")
                .isEmpty();
        fixture.time.advance(java.time.Duration.ofHours(2));
        fixture.service.recordSettlementResult(receipt(payout, true));

        var hold = fixture.holds.find(TENANT, fixture.order.orderId()).orElseThrow();
        assertThat(hold.holdUntil()).isEqualTo(T0.plus(java.time.Duration.ofHours(2)).plus(java.time.Duration.ofDays(1)));
        assertThat(hold.amount()).isEqualTo(payout.amount());
        assertThat(hold.walletAccountId()).isEqualTo(payout.payeeAccountId());
    }

    private static TradeApplicationService.SettlementReceipt receipt(
            com.feige.v2.contracts.money.SettlementCommand command, boolean success) {
        return new TradeApplicationService.SettlementReceipt(TENANT, command.aggregateId(),
                command.businessEventId(), success, success ? "APPLIED" : "REJECTED", command.traceId(),
                command.amount(), command.payeeAccountId());
    }

    private record PaidOrder(TradeApplicationService service, SecondhandOrder order, PublicId seller,
                             TimeProvider.MutableTimeProvider time, CommerceFakes.Settlements settlements,
                             PayoutHoldFakes.Holds holds) {
    }

    private static PaidOrder paidOrder(int buyerFeeBps, int sellerFeeBps, int holdDays) {
        TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
        CommerceFakes.SecondhandOrders orders = new CommerceFakes.SecondhandOrders();
        CommerceFakes.Reservations reservations = new CommerceFakes.Reservations();
        CommerceFakes.Settlements settlements = new CommerceFakes.Settlements();
        CommerceFakes.Payments payments = new CommerceFakes.Payments();
        CommerceFakes.Notifications notifications = new CommerceFakes.Notifications();
        CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
        CommerceFakes.Events events = new CommerceFakes.Events();
        CommerceFakes.Audit audit = new CommerceFakes.Audit();
        CommerceFakes.Identifiers identifiers = new CommerceFakes.Identifiers();
        CommerceFakes.SecondhandSettings settings = new CommerceFakes.SecondhandSettings();
        CommerceFakes.MembershipEntitlements memberships = new CommerceFakes.MembershipEntitlements();
        RecordingFeeSnapshots snapshots = new RecordingFeeSnapshots();
        PayoutHoldFakes.Holds holds = new PayoutHoldFakes.Holds();
        PayoutHoldFakes.Settings holdSettings = new PayoutHoldFakes.Settings();
        holdSettings.save(TENANT, com.feige.v2.commerce.domain.policy.SecondhandPayoutHoldSettings.of(holdDays),
                PublicId.random(), T0);
        SecondhandPayoutHoldService payoutHolds = new SecondhandPayoutHoldService(
                holdSettings, holds, (tenantId, orderId) -> false);
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId listing = PublicId.random();
        Money price = Money.ofCnyMinor(10_000);
        var listings = new CommerceFakes.SecondhandListings();
        listings.insert(SecondhandListing.publish(new SecondhandListing.NewListing(listing, TENANT, seller,
                "结算回归", "结算回归商品", SecondhandListing.ConditionLevel.GOOD, price, null, List.of(),
                SecondhandListing.ContactPolicy.DM_ONLY, false, false, T0, null, null,
                SecondhandListing.TradeMode.F2F)));
        reservations.stock(listing, 1);
        SecondhandGlobalSettings defaults = SecondhandGlobalSettings.defaults();
        settings.put(TENANT, new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(), defaults.expiryHandling(),
                defaults.notificationTemplates(), new SecondhandGlobalSettings.FeePolicy(
                        buyerFeeBps, sellerFeeBps, 0, 0)));
        TradeApplicationService service = new TradeApplicationService(orders, reservations, settlements, payments,
                notifications, idempotency, events, audit, identifiers, time, commercePolicy(), UnitOfWork.passthrough(),
                verified(), settings, memberships, snapshots, listings);
        service.setPayoutHolds(payoutHolds);
        SecondhandOrder placed = service.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(
                        TENANT, listing, seller, buyer, "结算回归", price, 1, "settlement", null, null),
                tenant(buyer), IdempotencyKey.of("settlement-place"));
        PublicId paymentId = PublicId.random();
        payments.recordPayment(paymentId, placed.orderId(), TENANT, placed.price(), PublicId.random(),
                PublicId.random(), T0);
        service.consumePaymentSucceeded(new TradeApplicationService.PaymentSucceededNotice(
                TENANT, placed.orderId(), paymentId, placed.price(), "payment-settlement", "trace-settlement"));
        service.ship(new TradeApplicationService.ShipOrder(TENANT, placed.orderId(), "SF", "track", "ship", null, "trace-ship"),
                tenant(seller));
        service.confirmReceipt(new TradeApplicationService.ConfirmReceipt(TENANT, placed.orderId(), "confirm", "received", "trace-confirm"),
                tenant(buyer));
        return new PaidOrder(service, orders.findById(placed.orderId()).orElseThrow(), seller, time, settlements, holds);
    }

    private static CommercePolicy commercePolicy() {
        return new CommercePolicy(Duration.ofMinutes(15), Duration.ofMinutes(30), Duration.ofDays(3),
                Duration.ofHours(2), Duration.ofDays(10), Duration.ofDays(2), Duration.ofHours(2),
                Duration.ofHours(4), 200, 300, 100,
                Duration.ofHours(6), Duration.ofMinutes(10), PublicId.random());
    }

    private static StudentVerificationSnapshotPort verified() {
        return (accountId, tenantId) -> new StudentVerificationSnapshotPort.Snapshot(
                VerificationStatus.VERIFIED, tenantId, true);
    }

    private static ActiveTenant tenant(PublicId actorId) {
        return new ActiveTenant(actorId, TENANT, TENANT, ActorRole.STUDENT, 1L, null);
    }

    private static final class RecordingFeeSnapshots implements SecondhandFeeSnapshotRepository {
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

        // 并行领域新增的平台营收汇总口：本桩只验证快照读写，不参与营收汇总
        @Override
        public long sumPlatformRevenueMinor(long tenantId) {
            return 0;
        }

        // 并行领域新增的管理端分页口：本桩不参与管理端翻页
        @Override
        public CursorPage<SecondhandFeeSnapshot> listForAdmin(long tenantId, PublicId cursor, int limit) {
            return CursorPage.of(java.util.List.of(), null);
        }
    }
}
