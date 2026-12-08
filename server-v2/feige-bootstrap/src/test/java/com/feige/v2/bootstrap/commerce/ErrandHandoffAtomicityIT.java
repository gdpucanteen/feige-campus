package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.feige.v2.commerce.application.ErrandHandoffService;
import com.feige.v2.commerce.application.ErrandCampusZoneService;
import com.feige.v2.commerce.application.ErrandCampusZoneService.CampusPolicyChange;
import com.feige.v2.commerce.application.ErrandLocationService;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.RiderStanding;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.commerce.JooqErrandHandoffRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandLocationRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandCampusPolicyRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandCampusZoneRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** 真 MySQL 验证交接确认与取货、撤回并发时订单骑手/定位轨迹/交接行保持同一事务事实。 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ErrandHandoffAtomicityIT {

    private static final long TENANT = 9611L;
    private static final PublicId PUBLISHER = PublicId.random();
    private static final PublicId RIDER_A = PublicId.random();
    private static final PublicId RIDER_B = PublicId.random();
    private static final PublicId RIDER_C = PublicId.random();
    private static final PublicId CAMPUS = PublicId.random();
    private static final PublicId SYSTEM = PublicId.random();
    private static final byte[] CIPHER_KEY = "handoff-atomicity-it-key-0123456".getBytes();
    private static final Money FEE = Money.ofCnyMinor(2_000L);
    private static final ErrandFulfillmentPolicy POLICY = new ErrandFulfillmentPolicy(1,
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.DISABLED, 0, 0),
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.DISABLED, 0, 0),
            30, 48, 5, 180, 7, false);

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private JdbcTemplate jdbc;
    private com.zaxxer.hikari.HikariDataSource transactionalDataSource;
    private org.jooq.DSLContext dsl;
    private TimeProvider time;
    private JooqUnitOfWork unitOfWork;
    private JooqErrandOrderRepository orders;
    private JooqErrandHandoffRepository handoffRows;
    private JooqErrandLocationRepository locationRows;
    private ErrandLocationService locations;
    private com.feige.v2.commerce.application.ErrandCampusZoneService campusZones;
    private ErrandHandoffService handoffs;

    @BeforeAll
    void migrateAndWire() {
        DriverManagerDataSource source = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(source)).isPositive();
        jdbc = new JdbcTemplate(source);
        com.zaxxer.hikari.HikariConfig hikari = new com.zaxxer.hikari.HikariConfig();
        hikari.setJdbcUrl(MYSQL.getJdbcUrl());
        hikari.setUsername(MYSQL.getUsername());
        hikari.setPassword(MYSQL.getPassword());
        hikari.setTransactionIsolation("TRANSACTION_READ_COMMITTED");
        hikari.setMaximumPoolSize(8);
        transactionalDataSource = new com.zaxxer.hikari.HikariDataSource(hikari);
        var configuration = new org.jooq.impl.DefaultConfiguration();
        configuration.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(transactionalDataSource));
        configuration.setTransactionProvider(new org.jooq.impl.ThreadLocalTransactionProvider(
                configuration.connectionProvider()));
        configuration.set(SQLDialect.MYSQL);
        dsl = DSL.using(configuration);
        time = TimeProvider.system();
        unitOfWork = new JooqUnitOfWork(dsl);
        orders = new JooqErrandOrderRepository(dsl);
        locationRows = new JooqErrandLocationRepository(dsl, time);
        campusZones = new com.feige.v2.commerce.application.ErrandCampusZoneService(
                new com.feige.v2.infrastructure.db.commerce.JooqErrandCampusZoneRepository(dsl), time, unitOfWork);
        var idempotency = new com.feige.v2.infrastructure.db.commerce.JooqIdempotentCommandRepository(dsl);
        locations = new ErrandLocationService(orders, locationRows, idempotency, time, unitOfWork,
                ErrandLocationService.LocationThresholds.defaults());
        RiderEligibilityPort eligibility = new RiderEligibilityPort() {
            @Override
            public void lockForAccept(PublicId riderId) {
            }

            @Override
            public RiderEligibility evaluate(Request request) {
                Instant evaluatedAt = time.now();
                return new RiderEligibility(request.riderId(), request.orderId(), request.tenantId(),
                        request.campusId(), 3, request.requiredTier(), request.distanceMeters(), 5_000,
                        request.serviceWindowStart(), request.serviceWindowEnd(), request.serviceAt(), evaluatedAt,
                        RiderEligibility.Decision.ELIGIBLE, null);
            }

            @Override
            public RiderStanding evaluateStanding(StandingRequest request) {
                throw new UnsupportedOperationException();
            }
        };
        handoffRows = new JooqErrandHandoffRepository(dsl);
        handoffs = new ErrandHandoffService(handoffRows, orders, move -> { }, SYSTEM,
                time, unitOfWork, eligibility, locations, campusZones, notice -> { });
    }

    @AfterAll
    void closeTransactionalDataSource() {
        if (transactionalDataSource != null) transactionalDataSource.close();
    }

    @BeforeEach
    void clearRows() {
        jdbc.update("INSERT INTO school (id, aggregate_id, code, name, status, student_verification_enabled, "
                        + "access_policy_mode, policy_version, created_at, updated_at) "
                        + "VALUES (?, UNHEX(REPLACE(?, '-', '')), ?, ?, 'ACTIVE', 0, 'OFF', 1, "
                        + "UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)) ON DUPLICATE KEY UPDATE name = VALUES(name)",
                TENANT, PublicId.random().value(), "errand-it-" + TENANT, "跑腿集成测试学校");
        jdbc.update("DELETE FROM errand_handoff_location_fact WHERE tenant_id = ?", TENANT);
        jdbc.update("DELETE FROM errand_handoff WHERE tenant_id = ?", TENANT);
        jdbc.update("DELETE FROM errand_location_track WHERE tenant_id = ?", TENANT);
        jdbc.update("DELETE FROM errand_campus_zone WHERE tenant_id = ?", TENANT);
        jdbc.update("DELETE FROM errand_school_policy_audit WHERE tenant_id = ?", TENANT);
        jdbc.update("DELETE FROM errand_school_policy WHERE tenant_id = ?", TENANT);
        jdbc.update("DELETE FROM errand_order WHERE tenant_id = ?", TENANT);
    }

    @Test
    void campusPolicyPersistsAuditAndUsesSchoolLocalZoneWithoutChangingStoredMinutes() {
        var zoneRows = new JooqErrandCampusZoneRepository(dsl);
        var policyRows = new JooqErrandCampusPolicyRepository(dsl);
        ErrandCampusZoneService service = new ErrandCampusZoneService(zoneRows, policyRows, time, unitOfWork);
        var zone = service.upsert(TENANT, null, CAMPUS, "东区", 480, 600, true, SYSTEM);
        var preview = service.previewTimeZoneChange(TENANT, "Asia/Shanghai");

        var saved = service.updateSchoolPolicy(TENANT,
                new CampusPolicyChange(false, false, "Asia/Shanghai", 0, "切换本校营业时区", preview.checksum()),
                SYSTEM);

        assertThat(saved.version()).isEqualTo(1);
        assertThat(saved.publishEnabled()).isFalse();
        assertThat(saved.acceptEnabled()).isFalse();
        assertThat(saved.timeZoneId()).isEqualTo("Asia/Shanghai");
        assertThat(service.find(TENANT, zone.id()).orElseThrow())
                .extracting(com.feige.v2.commerce.port.ErrandCampusZoneRepository.ZoneRow::openMinute,
                        com.feige.v2.commerce.port.ErrandCampusZoneRepository.ZoneRow::closeMinute)
                .containsExactly(480, 600);
        assertThatCode(() -> service.assertServiceableAt(TENANT, CAMPUS, Instant.parse("2026-09-30T00:30:00Z")))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-09-30T08:30:00Z")))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM errand_school_policy_audit WHERE tenant_id = ?",
                Integer.class, TENANT)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT before_time_zone_id FROM errand_school_policy_audit "
                + "WHERE tenant_id = ?", String.class, TENANT)).isEqualTo("UTC");

        assertThatThrownBy(() -> service.updateSchoolPolicy(TENANT,
                new CampusPolicyChange(true, true, "Asia/Shanghai", 0, "使用旧版本", preview.checksum()), SYSTEM))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(policyRows.find(TENANT).orElseThrow().version()).isEqualTo(1);
    }

    @Test
    void pickupAndHandoffConfirmationRaceKeepCustodyAndLocationAtomic() throws Exception {
        ErrandOrder accepted = insertAcceptedOrder(RIDER_A, null);
        locations.persistConsent(TENANT, accepted.orderId(), RIDER_A, consent(time.now()));
        var offered = handoffs.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), accepted.orderId(), RIDER_B, null, "it");
        RaceOutcome outcome = race(() -> handoffs.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B), accepted.orderId(), buildConsent(accepted), "it"),
                () -> unitOfWork.inTransaction(() -> {
                    ErrandOrder current = orders.findByIdInTenant(accepted.orderId(), TENANT).orElseThrow();
                    ErrandOrder picked = current.markPickedUp(
                            new ErrandOrder.DeliveryProof("pickup-proof", "picked up", time.now()),
                            rider(RIDER_A), ErrandOrderState.ACCEPTED, current.version());
                    if (!orders.compareAndSet(picked, ErrandOrderState.ACCEPTED, current.version())) {
                        throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("pickup lost the handoff race");
                    }
                    return picked;
                }));

        ErrandOrder actual = orders.findByIdInTenant(accepted.orderId(), TENANT).orElseThrow();
        var track = locationRows.find(TENANT, accepted.orderId()).orElseThrow();
        var handoff = handoffRows.find(TENANT, offered.id()).orElseThrow();
        // Pickup may commit before confirmation reads the order. Handoff supports both
        // ACCEPTED and PICKED_UP, so that serial ordering validly lets both operations win.
        assertThat(outcome.firstSucceeded() || outcome.secondSucceeded()).isTrue();
        if (!outcome.firstSucceeded()) {
            assertThat(outcome.secondSucceeded()).isTrue();
            assertThat(actual.orderState()).isEqualTo(ErrandOrderState.PICKED_UP);
            assertThat(actual.riderId()).isEqualTo(RIDER_A);
            assertThat(track.riderId()).isEqualTo(RIDER_A);
            assertThat(handoff.status()).isEqualTo(
                    com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffStatus.OFFERED);
        } else {
            assertThat(actual.orderState()).isEqualTo(outcome.secondSucceeded()
                    ? ErrandOrderState.PICKED_UP : ErrandOrderState.ACCEPTED);
            assertThat(actual.riderId()).isEqualTo(RIDER_B);
            assertThat(track.riderId()).isEqualTo(RIDER_B);
            assertThat(track.consentedAt()).isAfter(accepted.acceptedAt());
            assertThat(track.firstPoint().capturedAt()).isAfter(accepted.acceptedAt());
            var segments = handoffRows.findLocationFacts(TENANT, accepted.orderId());
            assertThat(segments).hasSize(1);
            assertThat(segments.get(0).fromRider()).isEqualTo(RIDER_A);
            assertThat(segments.get(0).toRider()).isEqualTo(RIDER_B);
            assertThat(segments.get(0).fromFirstPoint()).isNotNull();
            assertThat(segments.get(0).toFirstPoint()).isNotNull();
            assertThat(segments.get(0).coordinatesExpiresAt()).isAfter(segments.get(0).handoffAt());
            assertThat(handoff.status()).isEqualTo(
                    com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffStatus.CONFIRMED);
            assertThat(handoffs.openFor(TENANT, accepted.orderId())).isEmpty();
        }
    }

    @Test
    void pickupCommittedBeforeHandoffConfirmationAllowsBothAndTransfersPickedUpCustody() {
        ErrandOrder accepted = insertAcceptedOrder(RIDER_A, null);
        locations.persistConsent(TENANT, accepted.orderId(), RIDER_A, consent(time.now()));
        var offered = handoffs.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A),
                accepted.orderId(), RIDER_B, null, "it");
        ErrandOrder picked = accepted.markPickedUp(
                new ErrandOrder.DeliveryProof("pickup-proof", "picked up before confirmation", time.now()),
                rider(RIDER_A), ErrandOrderState.ACCEPTED, accepted.version());
        assertThat(orders.compareAndSet(picked, ErrandOrderState.ACCEPTED, accepted.version())).isTrue();

        handoffs.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B),
                accepted.orderId(), buildConsent(accepted), "it");

        ErrandOrder actual = orders.findByIdInTenant(accepted.orderId(), TENANT).orElseThrow();
        assertThat(actual.orderState()).isEqualTo(ErrandOrderState.PICKED_UP);
        assertThat(actual.riderId()).isEqualTo(RIDER_B);
        assertThat(actual.version()).isEqualTo(accepted.version() + 2);
        assertThat(locationRows.find(TENANT, accepted.orderId()).orElseThrow().riderId()).isEqualTo(RIDER_B);
        var segment = handoffRows.findLocationFacts(TENANT, accepted.orderId());
        assertThat(segment).hasSize(1);
        assertThat(segment.get(0).fromRider()).isEqualTo(RIDER_A);
        assertThat(segment.get(0).toRider()).isEqualTo(RIDER_B);
        assertThat(handoffRows.find(TENANT, offered.id()).orElseThrow().status()).isEqualTo(
                com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffStatus.CONFIRMED);
        assertThat(handoffs.openFor(TENANT, accepted.orderId())).isEmpty();
    }

    @Test
    void handoffLocationCoordinatesExpireWhileConsentAndSegmentMetadataRemain() {
        ErrandOrder accepted = insertAcceptedOrder(RIDER_A, null);
        locations.persistConsent(TENANT, accepted.orderId(), RIDER_A, consent(time.now()));
        handoffs.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), accepted.orderId(), RIDER_B, null, "it");
        handoffs.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B), accepted.orderId(), buildConsent(accepted), "it");

        jdbc.update("UPDATE errand_handoff_location_fact "
                        + "SET coordinates_expires_at = DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 1 SECOND) "
                        + "WHERE tenant_id = ?", TENANT);
        assertThat(handoffRows.eraseExpiredLocationCoordinates(time.now(), 100)).isEqualTo(1);

        var segment = handoffRows.findLocationFacts(TENANT, accepted.orderId()).get(0);
        assertThat(segment.fromFirstPoint()).isNull();
        assertThat(segment.fromLastPoint()).isNull();
        assertThat(segment.toFirstPoint()).isNull();
        assertThat(segment.fromConsentVersion()).isEqualTo(1);
        assertThat(segment.toConsentVersion()).isEqualTo(2);
        assertThat(segment.fromConsentedAt()).isNotNull();
        assertThat(segment.toConsentedAt()).isNotNull();
    }

    @Test
    void cancellationAndConfirmationRaceKeepHandoffAndOrderInOneOutcome() throws Exception {
        ErrandOrder accepted = insertAcceptedOrder(RIDER_A, null);
        locations.persistConsent(TENANT, accepted.orderId(), RIDER_A, consent(time.now()));
        handoffs.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), accepted.orderId(), RIDER_B, null, "it");
        RaceOutcome outcome = race(() -> handoffs.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B), accepted.orderId(), buildConsent(accepted), "it"),
                () -> handoffs.cancel(TENANT, accepted.orderId(), RIDER_A, "it"));
        assertThat(outcome.firstSucceeded() ^ outcome.secondSucceeded()).isTrue();

        ErrandOrder actual = orders.findByIdInTenant(accepted.orderId(), TENANT).orElseThrow();
        var handoff = handoffRows.page(TENANT, null, null, 10).items().get(0);
        var track = locationRows.find(TENANT, accepted.orderId()).orElseThrow();
        if (handoff.status() == com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffStatus.CONFIRMED) {
            assertThat(actual.riderId()).isEqualTo(RIDER_B);
            assertThat(track.riderId()).isEqualTo(RIDER_B);
        } else {
            assertThat(handoff.status()).isEqualTo(
                    com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffStatus.CANCELLED);
            assertThat(actual.riderId()).isEqualTo(RIDER_A);
            assertThat(track.riderId()).isEqualTo(RIDER_A);
        }
    }

    @Test
    void pausedSchoolBlocksNewHandoffWhileExistingRiderCanStillPickup() {
        ErrandOrder pausedOrder = insertAcceptedOrder(RIDER_A, null);
        campusZones.upsert(TENANT, null, CAMPUS, "暂停服务区域", 0, 0, false, SYSTEM);
        handoffs.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), pausedOrder.orderId(), RIDER_B, null, "it");
        assertThatThrownBy(() -> handoffs.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B), pausedOrder.orderId(),
                buildConsent(pausedOrder), "it"))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        ErrandOrder stillInFlight = orders.findByIdInTenant(pausedOrder.orderId(), TENANT).orElseThrow();
        assertThat(stillInFlight.riderId()).isEqualTo(RIDER_A);
        ErrandOrder picked = stillInFlight.markPickedUp(
                new ErrandOrder.DeliveryProof("pickup-proof", "service pause does not stop in-flight work", time.now()),
                rider(RIDER_A), ErrandOrderState.ACCEPTED, stillInFlight.version());
        assertThat(orders.compareAndSet(picked, ErrandOrderState.ACCEPTED, stillInFlight.version())).isTrue();
    }

    @Test
    void sourceTradeCounterpartyCannotReceiveHandoff() {
        ErrandOrder sourceOrder = insertAcceptedOrder(RIDER_A, RIDER_C);
        handoffs.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), sourceOrder.orderId(), RIDER_C, null, "it");
        assertThatThrownBy(() -> handoffs.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_C), sourceOrder.orderId(),
                buildConsent(sourceOrder), "it"))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE));
        assertThat(orders.findByIdInTenant(sourceOrder.orderId(), TENANT).orElseThrow().riderId())
                .isEqualTo(RIDER_A);
    }

    private record RaceOutcome(boolean firstSucceeded, boolean secondSucceeded) { }

    private RaceOutcome race(ThrowingAction first, ThrowingAction second) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> left = pool.submit(() -> invokeAfterBarrier(first, ready, start));
            Future<Boolean> right = pool.submit(() -> invokeAfterBarrier(second, ready, start));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            return new RaceOutcome(left.get(20, TimeUnit.SECONDS), right.get(20, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    private static boolean invokeAfterBarrier(ThrowingAction action, CountDownLatch ready, CountDownLatch start)
            throws Exception {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("concurrency barrier timed out");
        }
        try {
            action.run();
            return true;
        } catch (V2Exception expectedRaceLoss) {
            return false;
        }
    }

    private ErrandOrder insertAcceptedOrder(PublicId riderId, PublicId sourceCounterparty) {
        Instant now = time.now();
        PublicId orderId = PublicId.random();
        ErrandOrder.ErrandSource source = sourceCounterparty == null ? null
                : new ErrandOrder.ErrandSource(ErrandOrder.ErrandSource.SECONDHAND_ORDER,
                        PublicId.random(), sourceCounterparty);
        ErrandOrder open = ErrandOrder.open(new ErrandOrder.NewErrandOrder(orderId, TENANT,
                "H" + orderId.value().substring(0, 13), PUBLISHER, CAMPUS, 1, 800,
                now.minusSeconds(3_600), now.plusSeconds(21_600), "宿舍", "图书馆", "CATERING",
                null, null, FEE, POLICY, now, source));
        assertThat(orders.insert(open)).isTrue();
        ErrandOrder paid = open.confirmPayment(new ErrandOrder.PaymentConfirmation(PublicId.random(), FEE,
                PublicId.random(), PublicId.random(), now), system(), ErrandOrderState.UNPAID, 1);
        assertThat(orders.compareAndSet(paid, ErrandOrderState.UNPAID, open.version())).isTrue();
        ErrandOrder accepted = paid.accept(new ErrandOrder.RiderAcceptance(riderId, now),
                eligibility(orderId, riderId, now), consent(now), rider(riderId), ErrandOrderState.PAID, 2);
        assertThat(orders.compareAndSet(accepted, ErrandOrderState.PAID, paid.version())).isTrue();
        return accepted;
    }

    private ErrandOrder.LocationConsent buildConsent(ErrandOrder order) {
        Instant captured = time.now();
        return handoffs.buildLocationConsent(TENANT, order.orderId(), 2, "rider-location-consent-v1",
                30.6590D, 104.0640D, 25, captured);
    }

    private static RiderEligibility eligibility(PublicId orderId, PublicId rider, Instant now) {
        return new RiderEligibility(rider, orderId, TENANT, CAMPUS, 3, 1, 800, 5_000,
                now.minusSeconds(3_600), now.plusSeconds(21_600), now, now,
                RiderEligibility.Decision.ELIGIBLE, null);
    }

    private static ErrandOrder.LocationConsent consent(Instant at) {
        return new ErrandOrder.LocationConsent(1, "rider-location-consent-v1", at,
                30.6586D, 104.0634D, 20, at);
    }

    private static Supervision rider(PublicId riderId) {
        return Supervision.byParty(riderId, com.feige.v2.contracts.tenant.ActorRole.STUDENT, "交接 IT", Instant.now());
    }

    private static Supervision system() {
        return Supervision.bySystem(SYSTEM, "IT payment", "payment-it", Instant.now());
    }

    @FunctionalInterface
    private interface ThrowingAction {
        Object run() throws Exception;
    }
}
