package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import com.feige.v2.commerce.application.ErrandEvidenceService;
import com.feige.v2.commerce.application.ErrandEvidenceService.EvidenceSubmission;
import com.feige.v2.commerce.domain.errand.ErrandEvidence;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStage;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStatus;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.port.ErrandEvidenceMediaPort;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.commerce.JooqErrandEvidenceRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqIdempotentCommandRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** 真 MySQL 证明不同幂等键并发上传时，订单快照照片上限仍只有一个胜者。 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("跑腿阶段证据并发上限（真 MySQL）")
class ErrandEvidenceSubmissionAtomicityIT {

    private static final long TENANT = 9621L;
    private static final PublicId RIDER = PublicId.random();
    private static final PublicId PUBLISHER = PublicId.random();
    private static final PublicId CAMPUS = PublicId.random();
    private static final PublicId SYSTEM = PublicId.random();
    private static final Money FEE = Money.ofCnyMinor(1_000L);
    private static final ErrandFulfillmentPolicy POLICY = new ErrandFulfillmentPolicy(1,
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 2),
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.DISABLED, 0, 0),
            30, 48, 5, 180, 7, false);

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("feige_campus_v2")
            .withUsername("feige")
            .withPassword("feige")
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00",
                    "--log-bin-trust-function-creators=1");

    private JdbcTemplate jdbc;
    private TimeProvider time;
    private org.jooq.DSLContext dsl;
    private JooqErrandOrderRepository orders;
    private JooqErrandEvidenceRepository evidence;
    private JooqUnitOfWork unitOfWork;
    private ErrandEvidenceService service;

    @BeforeAll
    void migrateAndWire() {
        assertThat(V2TestSchemas.migrate(V2TestSchemas.dataSource(MYSQL))).isPositive();
        jdbc = new JdbcTemplate(V2TestSchemas.dataSource(MYSQL));
        DataSource dataSource = V2TestSchemas.pooledDataSource(MYSQL);
        var configuration = new org.jooq.impl.DefaultConfiguration();
        configuration.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(dataSource));
        configuration.setTransactionProvider(new org.jooq.impl.ThreadLocalTransactionProvider(
                configuration.connectionProvider()));
        configuration.set(SQLDialect.MYSQL);
        dsl = DSL.using(configuration);
        time = TimeProvider.system();
        orders = new JooqErrandOrderRepository(dsl);
        evidence = new JooqErrandEvidenceRepository(dsl);
        unitOfWork = new JooqUnitOfWork(dsl);
    }

    @BeforeEach
    void clearRows() {
        jdbc.update("DELETE FROM errand_evidence WHERE tenant_id = ?", TENANT);
        jdbc.update("DELETE FROM errand_order WHERE tenant_id = ?", TENANT);
    }

    @Test
    @DisplayName("一张 PENDING 已占 1/2 槽；两个并发提交只有一个能成为第二张")
    void serializesConcurrentSubmissionsAgainstPendingEvidence() throws Exception {
        ErrandOrder order = insertAcceptedOrder();
        PublicId pendingMedia = PublicId.random();
        Instant now = time.now();
        assertThat(evidence.insert(new ErrandEvidence(PublicId.random(), TENANT, order.orderId(),
                ErrandEvidenceStage.PICKUP, pendingMedia, RIDER, now, "sha256-pending",
                ErrandEvidenceStatus.PENDING, null, ErrandEvidence.VISIBILITY_PARTICIPANTS,
                now.plus(Duration.ofDays(180)), 1L, now, now))).isTrue();

        CountDownLatch firstMediaRead = new CountDownLatch(1);
        CountDownLatch releaseFirstMediaRead = new CountDownLatch(1);
        CountDownLatch secondInvoked = new CountDownLatch(1);
        CountDownLatch secondMediaRead = new CountDownLatch(1);
        AtomicInteger mediaReads = new AtomicInteger();
        ErrandEvidenceMediaPort media = new ErrandEvidenceMediaPort() {
            @Override
            public MediaFacts requireUsableEvidence(long tenantId, PublicId mediaId, PublicId uploaderId) {
                if (mediaReads.incrementAndGet() == 1) {
                    firstMediaRead.countDown();
                    try {
                        if (!releaseFirstMediaRead.await(10, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("test media barrier timed out");
                        }
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("test media barrier interrupted", interrupted);
                    }
                } else {
                    secondMediaRead.countDown();
                }
                return new MediaFacts(mediaId, uploaderId, "sha256-" + mediaId.value(), true, false, false);
            }

            @Override
            public Optional<MediaFacts> findFacts(long tenantId, PublicId mediaId) {
                return Optional.empty();
            }
        };
        service = new ErrandEvidenceService(orders, evidence, media,
                new JooqIdempotentCommandRepository(dsl),
                new OrderNumberGenerator() {
                    @Override
                    public String nextOrderNo(long tenantId, Channel channel, Instant at) {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public PublicId nextPublicId() {
                        return PublicId.random();
                    }
                }, time, unitOfWork);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            PublicId firstMedia = PublicId.random();
            PublicId secondMedia = PublicId.random();
            ActiveTenant rider = new ActiveTenant(RIDER, TENANT, TENANT, ActorRole.STUDENT, 1L, Set.of());
            Future<Throwable> first = pool.submit(() -> submit(firstMedia, "evidence-first", order, rider));
            assertThat(firstMediaRead.await(10, TimeUnit.SECONDS)).isTrue();
            Future<Throwable> second = pool.submit(() -> {
                secondInvoked.countDown();
                return submit(secondMedia, "evidence-second", order, rider);
            });
            assertThat(secondInvoked.await(10, TimeUnit.SECONDS)).isTrue();

            // 没有订单行锁时，第二个事务会在第一事务提交前读旧计数并进入媒体校验。
            assertThat(secondMediaRead.await(2, TimeUnit.SECONDS))
                    .as("第二个写事务必须在订单行锁后重读上限，不能越过首个未提交证据")
                    .isFalse();
            releaseFirstMediaRead.countDown();

            Throwable firstFailure = first.get(15, TimeUnit.SECONDS);
            Throwable secondFailure = second.get(15, TimeUnit.SECONDS);
            assertThat((firstFailure == null) ^ (secondFailure == null)).isTrue();
            Throwable rejected = firstFailure == null ? secondFailure : firstFailure;
            assertThat(rejected).isInstanceOf(V2Exception.class);
            assertThat(((V2Exception) rejected).errorCode()).isEqualTo(ErrorCode.ERRAND_EVIDENCE_POLICY_VIOLATED);
            assertThat(evidence.countPendingOrAccepted(TENANT, order.orderId(), ErrandEvidenceStage.PICKUP, RIDER))
                    .isEqualTo(2);
            assertThat(evidence.findByOrder(TENANT, order.orderId(), ErrandEvidenceStage.PICKUP)).hasSize(2);
        } finally {
            releaseFirstMediaRead.countDown();
            pool.shutdownNow();
        }
    }

    private Throwable submit(PublicId mediaId, String key, ErrandOrder order, ActiveTenant rider) {
        try {
            service.submit(new EvidenceSubmission(TENANT, order.orderId(), ErrandEvidenceStage.PICKUP,
                    java.util.List.of(mediaId), time.now(), "it"), rider, IdempotencyKey.of(key));
            return null;
        } catch (Throwable failure) {
            return failure;
        }
    }

    private ErrandOrder insertAcceptedOrder() {
        Instant now = time.now();
        PublicId orderId = PublicId.random();
        ErrandOrder open = ErrandOrder.open(new ErrandOrder.NewErrandOrder(orderId, TENANT,
                "E" + orderId.value().substring(0, 13), PUBLISHER, CAMPUS, 1, 500,
                now.minusSeconds(3_600), now.plusSeconds(21_600), "宿舍", "图书馆", "DOCUMENT",
                null, null, FEE, POLICY, now, null));
        assertThat(orders.insert(open)).isTrue();
        ErrandOrder paid = open.confirmPayment(new ErrandOrder.PaymentConfirmation(
                PublicId.random(), FEE, PublicId.random(), PublicId.random(), now),
                Supervision.bySystem(SYSTEM, "evidence-it", "payment", now), ErrandOrderState.UNPAID, 1L);
        assertThat(orders.compareAndSet(paid, ErrandOrderState.UNPAID, open.version())).isTrue();
        ErrandOrder accepted = paid.accept(new ErrandOrder.RiderAcceptance(RIDER, now),
                new RiderEligibility(RIDER, orderId, TENANT, CAMPUS, 3, 1, 500, 5_000,
                        now.minusSeconds(3_600), now.plusSeconds(21_600), now, now,
                        RiderEligibility.Decision.ELIGIBLE, null),
                new ErrandOrder.LocationConsent(1, "rider-location-consent-v1", now,
                        30.65D, 104.06D, 20, now),
                Supervision.byParty(RIDER, ActorRole.STUDENT, "evidence-it", now), ErrandOrderState.PAID, 2L);
        assertThat(orders.compareAndSet(accepted, ErrandOrderState.PAID, paid.version())).isTrue();
        return accepted;
    }
}
