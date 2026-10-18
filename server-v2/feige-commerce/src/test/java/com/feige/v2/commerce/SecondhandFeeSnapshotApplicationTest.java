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
    }
}
