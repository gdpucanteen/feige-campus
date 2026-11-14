package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.SecondhandFeeSnapshotRepository;
import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository;
import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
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
        settings.put(1, new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(), defaults.expiryHandling(),
                defaults.notificationTemplates(), new SecondhandGlobalSettings.FeePolicy(500, 1_000, 0, 0)));

        TradeApplicationService service = new TradeApplicationService(orders, reservations, settlements, payments,
                notifications, idempotency, events, audit, identifiers, time, commercePolicy(), UnitOfWork.passthrough(),
                verified(), settings, memberships, snapshots);

        // 商品 100 元 + 买家服务费 5 元 + 跑腿费 3 元 = 一次付 108 元（owner 口述的"五十块 + 五块运费一起付"）
        TradeApplicationService.PlaceSecondhandOrder command = new TradeApplicationService.PlaceSecondhandOrder(
                TENANT, listing, seller, buyer, "二手教材", Money.ofCnyMinor(10_000), 1, "merge-pay", null, null,
                Money.ofCnyMinor(300));
        var placed = service.placeOrder(command, tenant(buyer), IdempotencyKey.of("merge-pay-key"));

        assertThat(placed.price())
                .as("订单价就是支付意图金额 = 商品款 + 买家服务费 + 跑腿费")
                .isEqualTo(Money.ofCnyMinor(10_800));
        SecondhandFeeSnapshot snapshot = snapshots.find(TENANT, placed.orderId()).orElseThrow();
        assertThat(snapshot.errandFee()).isEqualTo(Money.ofCnyMinor(300));
        assertThat(snapshot.buyerTotal()).isEqualTo(Money.ofCnyMinor(10_800));
        assertThat(snapshot.sellerNet())
                .as("跑腿费一分都不进卖家结算款")
                .isEqualTo(Money.ofCnyMinor(9_000));
        assertThat(snapshot.platformRevenue())
                .as("跑腿费是代收不是平台佣金：平台收入仍只是买家服务费 + 卖家佣金")
                .isEqualTo(Money.ofCnyMinor(1_500));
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
