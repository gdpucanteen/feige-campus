package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.infrastructure.db.commerce.JooqIdempotentCommandRepository;
import com.feige.v2.commerce.application.ErrandRiderInviteService;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.ErrandRiderInvite;
import com.feige.v2.commerce.domain.errand.ErrandRiderInviteEvent;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.port.DomainEventPublisher;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.ErrandRiderInviteEventRepository;
import com.feige.v2.commerce.port.ErrandRiderInviteRepository;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.commerce.JooqErrandRiderInviteEventRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandRiderInviteRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** V193 邀约历史真 MySQL 验收：旧快照、唯一键、租户范围以及投影/事件/Outbox 的事务边界。 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ErrandRiderInviteHistoryIT {

    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql().withLabel("codex.owner", "task-11c");
    private static final long TENANT = 9407L;
    private static final Instant T0 = Instant.parse("2026-11-29T00:00:00Z");
    private static final PublicId ADMIN = PublicId.random();
    private static final PublicId RIDER = PublicId.random();
    private static final PublicId CAMPUS = PublicId.random();
    private static final Money FEE = Money.ofCnyMinor(2_000);
    private static final ErrandFulfillmentPolicy POLICY = new ErrandFulfillmentPolicy(4,
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.OPTIONAL, 0, 0),
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.OPTIONAL, 0, 0), 30, 48, 5, 180, 7, false);

    static {
        MYSQL.start();
    }

    private JdbcTemplate jdbc;
    private DSLContext dsl;
    private JooqUnitOfWork unitOfWork;
    private JooqErrandOrderRepository errandOrders;
    private ErrandRiderInviteRepository invites;
    private ErrandRiderInviteEventRepository inviteEvents;
    private PublicId legacyInviteId;

    @BeforeAll
    void migrateThroughV192SeedLegacyInviteAndApplyV193() {
        DataSource migrationSource = V2TestSchemas.dataSource(MYSQL);
        Flyway beforeHistory = Flyway.configure().dataSource(migrationSource).locations("classpath:db/migration")
                .table("flyway_schema_history").validateOnMigrate(true)
                .target(MigrationVersion.fromVersion("192")).load();
        assertThat(beforeHistory.migrate().migrationsExecuted).isEqualTo(192);
        jdbc = new JdbcTemplate(migrationSource);

        legacyInviteId = PublicId.random();
        PublicId legacyOrderId = PublicId.random();
        PublicId legacyRiderId = PublicId.random();
        Instant createdAt = T0.minus(Duration.ofDays(3));
        Instant updatedAt = T0.minus(Duration.ofHours(2));
        Instant expiresAt = T0.plus(Duration.ofHours(1));
        jdbc.update("INSERT INTO errand_rider_invite (tenant_id, invite_id, order_id, rider_id, status, expires_at, "
                        + "invited_by, created_at, updated_at) VALUES (?, ?, ?, ?, 'PENDING', ?, ?, ?, ?)",
                TENANT, UuidBytes.toBytes(legacyInviteId.uuid()), UuidBytes.toBytes(legacyOrderId.uuid()),
                UuidBytes.toBytes(legacyRiderId.uuid()), java.sql.Timestamp.from(expiresAt),
                UuidBytes.toBytes(ADMIN.uuid()), java.sql.Timestamp.from(createdAt),
                java.sql.Timestamp.from(updatedAt));

        assertThat(Flyway.configure().dataSource(migrationSource).locations("classpath:db/migration")
                .table("flyway_schema_history").validateOnMigrate(true)
                .target(MigrationVersion.fromVersion("193")).load().migrate().migrationsExecuted)
                .isEqualTo(1);
        // 本用例只为验证 V193 的旧邀约快照语义；后续仓库写入已带 V199 的来源取价 revision，
        // 种子与断言完成后必须把同一个库推到最新，否则真实 INSERT 会缺列。
        assertThat(Flyway.configure().dataSource(migrationSource).locations("classpath:db/migration")
                .table("flyway_schema_history").validateOnMigrate(true)
                .target(MigrationVersion.LATEST).load().migrate().migrationsExecuted)
                .isGreaterThan(0);

        DataSource pooled = V2TestSchemas.pooledDataSource(MYSQL);
        dsl = V2TestSchemas.transactionalDsl(pooled);
        unitOfWork = new JooqUnitOfWork(dsl);
        V2TestSchemas.assertUnitOfWorkBoundaryIsLive(pooled, dsl, unitOfWork, "errand_invite_event_it_tx");
        seedCandidate(RIDER, TENANT, "常规骑手");
        errandOrders = new JooqErrandOrderRepository(dsl);
        invites = new JooqErrandRiderInviteRepository(dsl);
        inviteEvents = new JooqErrandRiderInviteEventRepository(dsl);
    }

    @Test
    void candidatePagesSearchAllApprovedRidersWithConstantRoundTrips() {
        var ids = new java.util.ArrayList<PublicId>();
        for (int index = 0; index < 121; index++) {
            ids.add(PublicId.random());
            seedCandidate(ids.getLast(), TENANT, index == 50 ? "批量!%_51" : "批量" + index);
        }
        seedCandidate(PublicId.random(), TENANT + 1, "批量!%_51");
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var listener = new org.jooq.impl.DefaultExecuteListener() {
            @Override public void executeStart(org.jooq.ExecuteContext context) { calls.incrementAndGet(); }
        };
        var measured = dsl.configuration().deriveAppending(listener).dsl();
        var eligibility = new com.feige.v2.infrastructure.db.commerce.JooqRiderEligibility(measured,
                TimeProvider.fixed(T0), 5000, 20);
        var order = paidOrder();
        var first = eligibility.find(order, T0, "批量", null, null, 20);
        assertThat(first).hasSize(20);
        int small = calls.getAndSet(0);
        assertThat(eligibility.find(order, T0, "批量", null, null, 100)).hasSize(100);
        int large = calls.getAndSet(0);
        System.out.println("S15b SQL executeStart: 20=" + small + ", 100=" + large);
        assertThat(large).isEqualTo(small).isEqualTo(2);
        assertThat(eligibility.find(order, T0, "批量", null, ids.get(19), 100).getFirst().riderId())
                .isEqualTo(ids.get(20).value());
        assertThat(eligibility.find(order, T0, "!%_", null, null, 20)).singleElement()
                .satisfies(row -> assertThat(row.riderId()).isEqualTo(ids.get(50).value()));
        jdbc.update("UPDATE errand_rider_profile SET online=0 WHERE account_id=?", UuidBytes.toBytes(ids.get(50).uuid()));
        assertThat(eligibility.find(order, T0, ids.get(50).value(), null, null, 20)).singleElement()
                .satisfies(row -> assertThat(row.reason()).isEqualTo("RIDER_OFFLINE"));
    }

    @Test
    void newKeyRechecksCurrentFactsWhileOldKeyOnlyReplays() {
        var id = PublicId.random();
        seedCandidate(id, TENANT, "复核");
        var order = paidOrder();
        var published = new java.util.concurrent.atomic.AtomicInteger();
        var service = service(order, inviteEvents, event -> published.incrementAndGet());
        var original = new ErrandRiderInviteService.InviteCommand(TENANT, order.orderId(), id, ADMIN,
                120, IdempotencyKey.of("original"), null);
        var invite = service.invite(original);
        jdbc.update("UPDATE errand_rider_profile SET suspended_until=? WHERE account_id=?",
                java.time.LocalDateTime.ofInstant(T0.plusSeconds(3600), java.time.ZoneOffset.UTC), UuidBytes.toBytes(id.uuid()));
        assertThat(service.candidates(TENANT, order.orderId(), id.value(), null, 1).items().getFirst().reason())
                .isEqualTo("RIDER_BANNED");
        assertThat(service.invite(original)).isEqualTo(invite);
        var reissue = new ErrandRiderInviteService.InviteCommand(TENANT, order.orderId(), id, ADMIN,
                120, IdempotencyKey.of("reissue-after-change"), null);
        assertThatThrownBy(() -> service.invite(reissue)).hasMessageContaining("RIDER_BANNED");
        jdbc.update("UPDATE errand_rider_profile SET suspended_until=NULL, active_from='10:00', active_to='11:00' WHERE account_id=?", UuidBytes.toBytes(id.uuid()));
        assertThatThrownBy(() -> service.invite(reissue)).hasMessageContaining("OUT_OF_SERVICE_WINDOW");
        assertThat(inviteEvents.listByInvite(TENANT, invite.inviteId())).hasSize(2);
        assertThat(published.get()).isOne();
    }

    @Test
    void confirmedHandoffCountsOriginalAndIncomingAtTheirOwnTimes() {
        var original = PublicId.random();
        var incoming = PublicId.random();
        seedCandidate(original, TENANT, "交出");
        seedCandidate(incoming, TENANT, "接入");
        var open = openOrder();
        assertThat(errandOrders.insert(open)).isTrue();
        var paid = confirmPayment(open);
        assertThat(errandOrders.compareAndSet(paid, ErrandOrderState.UNPAID, open.version())).isTrue();
        var accepted = acceptedBy(paid, original);
        assertThat(errandOrders.compareAndSet(accepted, ErrandOrderState.PAID, paid.version())).isTrue();
        recordQuotaMove("errand.accept", paid, accepted, original, T0.plusSeconds(30));
        var service = service(errandOrders, inviteEvents, event -> {});
        assertThatThrownBy(() -> service.candidates(TENANT + 1, accepted.orderId(), null, null, 20))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class, ex -> assertThat(ex.errorCode())
                        .isEqualTo(com.feige.v2.kernel.error.ErrorCode.TENANT_MISMATCH));
        assertThatThrownBy(() -> service.candidates(TENANT, accepted.orderId(), null, null, 20))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class, ex -> assertThat(ex.errorCode())
                        .isEqualTo(com.feige.v2.kernel.error.ErrorCode.ERRAND_INVITE_NOT_ALLOWED));
        var handoffAt = java.time.LocalDateTime.ofInstant(T0.plusSeconds(600), java.time.ZoneOffset.UTC);
        jdbc.update("INSERT INTO errand_handoff(id,tenant_id,order_id,from_rider,to_rider,stage,from_confirmed_at,to_confirmed_at,status,created_by,created_at,updated_at) VALUES(?,?,?,?,?,'ACCEPTED',?,?,'CONFIRMED',?,?,?)",
                UuidBytes.toBytes(PublicId.random().uuid()), TENANT, UuidBytes.toBytes(accepted.orderId().uuid()),
                UuidBytes.toBytes(original.uuid()), UuidBytes.toBytes(incoming.uuid()), handoffAt, handoffAt,
                UuidBytes.toBytes(original.uuid()), handoffAt, handoffAt);
        assertThat(errandOrders.countAcceptedBetween(TENANT, original, T0, T0.plusSeconds(600))).isOne();
        assertThat(errandOrders.countAcceptedBetween(TENANT, incoming, T0, T0.plusSeconds(600))).isZero();
        assertThat(errandOrders.countAcceptedBetween(TENANT, incoming, T0.plusSeconds(600), T0.plusSeconds(601))).isOne();
        var eligibility = new com.feige.v2.infrastructure.db.commerce.JooqRiderEligibility(dsl, TimeProvider.fixed(T0), 5000, 1);
        assertThat(eligibility.find(paidOrder(), T0.plusSeconds(601), null, original, null, 1))
                .singleElement().satisfies(row -> assertThat(row.reason()).isEqualTo("DAILY_QUOTA_EXCEEDED"));
    }

    @Test
    @DisplayName("释放回待接池清除当前配额归属，跨 UTC 日重新接单只计新骑手")
    void releaseAndReacceptResetQuotaOwnershipWithoutChangingPriorHandoffFacts() {
        PublicId first = PublicId.random();
        PublicId handedOff = PublicId.random();
        PublicId reaccepted = PublicId.random();
        seedCandidate(first, TENANT, "首次承接");
        seedCandidate(handedOff, TENANT, "交接承接");
        seedCandidate(reaccepted, TENANT, "重新承接");

        var releasedOpen = openOrder();
        assertThat(errandOrders.insert(releasedOpen)).isTrue();
        var releasedOrder = confirmPayment(releasedOpen);
        assertThat(errandOrders.compareAndSet(releasedOrder, ErrandOrderState.UNPAID, releasedOpen.version())).isTrue();
        var firstAcceptance = acceptedBy(releasedOrder, first, T0.plusSeconds(30));
        assertThat(errandOrders.compareAndSet(firstAcceptance, ErrandOrderState.PAID, releasedOrder.version())).isTrue();
        recordQuotaMove("errand.accept", releasedOrder, firstAcceptance, first, T0.plusSeconds(30));
        var released = firstAcceptance.releaseByRider(
                com.feige.v2.commerce.domain.support.Supervision.byParty(first,
                        ActorRole.STUDENT, "误接放弃", T0.plusSeconds(60)),
                ErrandOrderState.ACCEPTED, firstAcceptance.version());
        assertThat(errandOrders.compareAndSet(released, ErrandOrderState.ACCEPTED, firstAcceptance.version())).isTrue();
        recordQuotaMove("errand.released", firstAcceptance, released, first, T0.plusSeconds(60));

        var chainOpen = openOrder();
        assertThat(errandOrders.insert(chainOpen)).isTrue();
        var chainOrder = confirmPayment(chainOpen);
        assertThat(errandOrders.compareAndSet(chainOrder, ErrandOrderState.UNPAID, chainOpen.version())).isTrue();
        var initial = acceptedBy(chainOrder, first, T0.plusSeconds(100));
        assertThat(errandOrders.compareAndSet(initial, ErrandOrderState.PAID, chainOrder.version())).isTrue();
        recordQuotaMove("errand.accept", chainOrder, initial, first, T0.plusSeconds(100));
        var handoffAt = java.time.LocalDateTime.ofInstant(T0.plusSeconds(200), java.time.ZoneOffset.UTC);
        jdbc.update("INSERT INTO errand_handoff(id,tenant_id,order_id,from_rider,to_rider,stage,from_confirmed_at,to_confirmed_at,status,created_by,created_at,updated_at) VALUES(?,?,?,?,?,'ACCEPTED',?,?,'CONFIRMED',?,?,?)",
                UuidBytes.toBytes(PublicId.random().uuid()), TENANT, UuidBytes.toBytes(chainOrder.orderId().uuid()),
                UuidBytes.toBytes(first.uuid()), UuidBytes.toBytes(handedOff.uuid()), handoffAt, handoffAt,
                UuidBytes.toBytes(ADMIN.uuid()), handoffAt, handoffAt);
        var transferred = initial.transferTo(handedOff,
                com.feige.v2.commerce.domain.support.Supervision.bySystem(ADMIN, "中转交接", "it-approval",
                        T0.plusSeconds(200)), ErrandOrderState.ACCEPTED, initial.version());
        assertThat(errandOrders.compareAndSet(transferred, ErrandOrderState.ACCEPTED, initial.version())).isTrue();
        recordQuotaMove("errand.handoff.confirm", initial, transferred, ADMIN, T0.plusSeconds(200));
        var releasedAfterHandoff = transferred.releaseByRider(
                com.feige.v2.commerce.domain.support.Supervision.byParty(handedOff,
                        ActorRole.STUDENT, "交接后放弃", T0.plusSeconds(300)),
                ErrandOrderState.ACCEPTED, transferred.version());
        assertThat(errandOrders.compareAndSet(releasedAfterHandoff, ErrandOrderState.ACCEPTED,
                transferred.version())).isTrue();
        recordQuotaMove("errand.released", transferred, releasedAfterHandoff, handedOff, T0.plusSeconds(300));
        Instant nextUtcDay = T0.plus(Duration.ofDays(1)).plusSeconds(30);
        var reacceptedOrder = acceptedBy(releasedAfterHandoff, reaccepted, nextUtcDay);
        assertThat(errandOrders.compareAndSet(reacceptedOrder, ErrandOrderState.PAID,
                releasedAfterHandoff.version())).isTrue();
        recordQuotaMove("errand.accept", releasedAfterHandoff, reacceptedOrder, reaccepted, nextUtcDay);

        Instant dayEnd = T0.plus(Duration.ofDays(1));
        assertThat(errandOrders.countAcceptedBetween(TENANT, first, T0, dayEnd)).isOne();
        assertThat(errandOrders.countAcceptedBetween(TENANT, handedOff, T0, dayEnd)).isZero();
        assertThat(errandOrders.countAcceptedBetween(TENANT, reaccepted, dayEnd, dayEnd.plus(Duration.ofDays(1))))
                .isOne();
        var eligibility = new com.feige.v2.infrastructure.db.commerce.JooqRiderEligibility(dsl,
                TimeProvider.fixed(nextUtcDay), 5000, 1);
        assertThat(eligibility.find(paidOrder(), nextUtcDay, null, reaccepted, null, 1))
                .singleElement().satisfies(row -> assertThat(row.reason()).isEqualTo("DAILY_QUOTA_EXCEEDED"));
    }

    @Test
    @DisplayName("同一微秒的多轮承接按版本解除配额，不清除更早交出的一轮")
    void releaseOnlyClearsLatestAssignmentAtTheSameInstant() {
        PublicId first = PublicId.random();
        PublicId incoming = PublicId.random();
        Instant at = T0.plusSeconds(100);
        var open = openOrder();
        assertThat(errandOrders.insert(open)).isTrue();
        var paid = confirmPayment(open);
        assertThat(errandOrders.compareAndSet(paid, ErrandOrderState.UNPAID, open.version())).isTrue();
        var initial = acceptedBy(paid, first, at);
        assertThat(errandOrders.compareAndSet(initial, ErrandOrderState.PAID, paid.version())).isTrue();
        recordQuotaMove("errand.accept", paid, initial, first, at);
        var transferred = persistQuotaHandoff(initial, incoming, at, true);
        var released = transferred.releaseByRider(
                com.feige.v2.commerce.domain.support.Supervision.byParty(incoming, ActorRole.STUDENT,
                        "放弃本轮", at), ErrandOrderState.ACCEPTED, transferred.version());
        assertThat(errandOrders.compareAndSet(released, ErrandOrderState.ACCEPTED, transferred.version())).isTrue();
        recordQuotaMove("errand.released", transferred, released, incoming, at);
        var acceptedAgain = acceptedBy(released, first, at);
        assertThat(errandOrders.compareAndSet(acceptedAgain, ErrandOrderState.PAID, released.version())).isTrue();
        recordQuotaMove("errand.accept", released, acceptedAgain, first, at);
        assertThat(errandOrders.countAcceptedBetween(TENANT, first, at, at.plusSeconds(1))).isEqualTo(2);
        assertThat(errandOrders.countAcceptedBetween(TENANT, incoming, at, at.plusSeconds(1))).isZero();
        var releasedAgain = acceptedAgain.releaseByRider(
                com.feige.v2.commerce.domain.support.Supervision.byParty(first, ActorRole.STUDENT,
                        "再次放弃本轮", at), ErrandOrderState.ACCEPTED, acceptedAgain.version());
        assertThat(errandOrders.compareAndSet(releasedAgain, ErrandOrderState.ACCEPTED,
                acceptedAgain.version())).isTrue();
        recordQuotaMove("errand.released", acceptedAgain, releasedAgain, first, at);
        assertThat(errandOrders.countAcceptedBetween(TENANT, first, at, at.plusSeconds(1))).isOne();
        assertThat(errandOrders.countAcceptedBetween(TENANT, incoming, at, at.plusSeconds(1))).isZero();
        assertThat(releasedAgain.acceptedAt()).isEqualTo(initial.acceptedAt());
    }

    @Test
    @DisplayName("旧单缺接受审计仍保留已知交出事实，新释放与重新接单按新事实计量")
    void legacyHandoffWithoutMoveKeepsKnownFactsAfterNewAcceptance() {
        PublicId original = PublicId.random();
        PublicId incoming = PublicId.random();
        PublicId third = PublicId.random();
        var open = openOrder();
        assertThat(errandOrders.insert(open)).isTrue();
        var paid = confirmPayment(open);
        assertThat(errandOrders.compareAndSet(paid, ErrandOrderState.UNPAID, open.version())).isTrue();
        var initial = acceptedBy(paid, original, T0.plusSeconds(100));
        assertThat(errandOrders.compareAndSet(initial, ErrandOrderState.PAID, paid.version())).isTrue();
        var transferred = persistQuotaHandoff(initial, incoming, T0.plusSeconds(200), false);
        assertThat(errandOrders.countAcceptedBetween(TENANT, original, T0, T0.plusSeconds(1000))).isOne();
        assertThat(errandOrders.countAcceptedBetween(TENANT, incoming, T0, T0.plusSeconds(1000))).isOne();
        var released = transferred.releaseByRider(
                com.feige.v2.commerce.domain.support.Supervision.byParty(incoming, ActorRole.STUDENT,
                        "放弃旧单当前轮", T0.plusSeconds(300)), ErrandOrderState.ACCEPTED, transferred.version());
        assertThat(errandOrders.compareAndSet(released, ErrandOrderState.ACCEPTED, transferred.version())).isTrue();
        recordQuotaMove("errand.released", transferred, released, incoming, T0.plusSeconds(300));
        assertThat(errandOrders.countAcceptedBetween(TENANT, original, T0, T0.plusSeconds(1000))).isOne();
        assertThat(errandOrders.countAcceptedBetween(TENANT, incoming, T0, T0.plusSeconds(1000))).isZero();
        var accepted = acceptedBy(released, third, T0.plusSeconds(400));
        assertThat(errandOrders.compareAndSet(accepted, ErrandOrderState.PAID, released.version())).isTrue();
        recordQuotaMove("errand.accept", released, accepted, third, T0.plusSeconds(400));
        assertThat(errandOrders.countAcceptedBetween(TENANT, original, T0, T0.plusSeconds(1000))).isOne();
        assertThat(errandOrders.countAcceptedBetween(TENANT, third, T0, T0.plusSeconds(1000))).isOne();
    }

    private ErrandOrder persistQuotaHandoff(ErrandOrder order, PublicId incoming, Instant at, boolean withAudit) {
        PublicId id = PublicId.random();
        var utc = java.time.LocalDateTime.ofInstant(at, java.time.ZoneOffset.UTC);
        jdbc.update("INSERT INTO errand_handoff(id,tenant_id,order_id,from_rider,to_rider,stage,from_confirmed_at,to_confirmed_at,status,created_by,created_at,updated_at) VALUES(?,?,?,?,?,'ACCEPTED',?,?,'CONFIRMED',?,?,?)",
                UuidBytes.toBytes(id.uuid()), TENANT, UuidBytes.toBytes(order.orderId().uuid()),
                UuidBytes.toBytes(order.riderId().uuid()), UuidBytes.toBytes(incoming.uuid()), utc, utc,
                UuidBytes.toBytes(ADMIN.uuid()), utc, utc);
        var system = com.feige.v2.commerce.domain.support.Supervision.bySystem(ADMIN, "中转交接", id.value(), at);
        var transferred = order.transferTo(incoming, system, ErrandOrderState.ACCEPTED, order.version());
        assertThat(errandOrders.compareAndSet(transferred, ErrandOrderState.ACCEPTED, order.version())).isTrue();
        if (withAudit) {
            new com.feige.v2.infrastructure.db.commerce.JooqStateMoveAudit(dsl).record(
                    com.feige.v2.commerce.domain.support.StateMove.of("errand.handoff.confirm", order,
                            transferred, system, null));
        }
        return transferred;
    }

    private void seedCandidate(PublicId id, long tenant, String displayName) {
        byte[] key = UuidBytes.toBytes(id.uuid());
        jdbc.update("INSERT INTO account (id, home_school_id, display_name, created_at, updated_at) VALUES (?, ?, ?, NOW(), NOW())",
                key, tenant, displayName);
        jdbc.update("INSERT INTO errand_rider_profile (account_id, tenant_id, qualification_level, approved_at, online) VALUES (?, ?, 'PRO', NOW(), 1)", key, tenant);
    }

    private void recordQuotaMove(String action, ErrandOrder before, ErrandOrder after, PublicId actor, Instant at) {
        new com.feige.v2.infrastructure.db.commerce.JooqStateMoveAudit(dsl).record(
                com.feige.v2.commerce.domain.support.StateMove.of(action, before, after,
                        com.feige.v2.commerce.domain.support.Supervision.bySystem(actor, "配额事实集成测试",
                                "quota-it", at), null));
    }

    @Test
    @DisplayName("V193 将旧邀约标记为现状快照，不把旧投影伪装成首次邀约")
    void legacyProjectionIsImportedAsSnapshot() {
        List<ErrandRiderInviteEvent> history = inviteEvents.listByInvite(TENANT, legacyInviteId);

        assertThat(history).hasSize(1);
        assertThat(history.get(0).eventId()).isEqualTo(legacyInviteId);
        assertThat(history.get(0).attemptId()).isEqualTo(legacyInviteId);
        assertThat(history.get(0).type()).isEqualTo(ErrandRiderInviteEvent.Type.LEGACY_SNAPSHOT);
        assertThat(inviteEvents.listByInvite(TENANT + 1, legacyInviteId)).isEmpty();
    }

    @Test
    @DisplayName("轮次事件唯一键折叠重放，保留新事件并按追加序号返回")
    void eventInsertIsIdempotentAndTenantScoped() {
        ErrandOrder order = paidOrder();
        PublicId inviteId = PublicId.random();
        PublicId attemptId = PublicId.random();
        ErrandRiderInviteEvent first = event(inviteId, order, attemptId,
                ErrandRiderInviteEvent.Type.INVITED, T0);
        inviteEvents.append(first);
        inviteEvents.append(event(inviteId, order, attemptId, ErrandRiderInviteEvent.Type.INVITED, T0.plusSeconds(1)));
        inviteEvents.append(event(inviteId, order, attemptId,
                ErrandRiderInviteEvent.Type.NOTIFICATION_QUEUED, T0.plusSeconds(2)));

        List<ErrandRiderInviteEvent> history = inviteEvents.listByInvite(TENANT, inviteId);
        assertThat(history).extracting(ErrandRiderInviteEvent::type)
                .containsExactly(ErrandRiderInviteEvent.Type.INVITED,
                        ErrandRiderInviteEvent.Type.NOTIFICATION_QUEUED);
        assertThat(inviteEvents.listByInvite(TENANT + 1, inviteId)).isEmpty();
    }

    @Test
    @DisplayName("精确有效邀约查询不受 50 条收件箱分页限制，并核对邀约状态/截止时间/订单接单事实")
    void activeInviteLookupFindsTargetBeyondInboxLimitAndRejectsClosedRows() {
        PublicId queryRider = PublicId.random();
        var pendingOrders = new java.util.ArrayList<ErrandOrder>();
        for (int index = 0; index < 52; index++) {
            var open = openOrder();
            assertThat(errandOrders.insert(open)).isTrue();
            var paid = confirmPayment(open);
            assertThat(errandOrders.compareAndSet(paid, ErrandOrderState.UNPAID, open.version())).isTrue();
            pendingOrders.add(paid);
            Instant expiry = T0.plus(Duration.ofHours(index == 51 ? 2 : 1));
            invites.upsert(new ErrandRiderInvite(PublicId.random(), TENANT, paid.orderId(), queryRider,
                    ErrandRiderInvite.State.PENDING, expiry, ADMIN, T0, T0));
        }
        var target = pendingOrders.getLast();
        var inbox = invites.listPendingForRider(TENANT, queryRider, T0, 50);
        assertThat(inbox).hasSize(50);
        assertThat(inbox).noneMatch(row -> row.invite().orderId().equals(target.orderId()));
        assertThat(invites.hasActiveInvite(TENANT, target.orderId(), queryRider, T0)).isTrue();
        assertThat(invites.hasActiveInvite(TENANT + 1, target.orderId(), queryRider, T0)).isFalse();

        var expired = pendingOrders.get(0);
        var expiredInvite = invites.listByOrder(TENANT, expired.orderId()).getFirst();
        invites.upsert(new ErrandRiderInvite(expiredInvite.inviteId(), TENANT, expired.orderId(), RIDER,
                ErrandRiderInvite.State.PENDING, T0, ADMIN, T0, T0));
        assertThat(invites.hasActiveInvite(TENANT, expired.orderId(), queryRider, T0)).isFalse();

        var declined = pendingOrders.get(1);
        var declinedInvite = invites.listByOrder(TENANT, declined.orderId()).getFirst();
        invites.upsert(new ErrandRiderInvite(declinedInvite.inviteId(), TENANT, declined.orderId(), RIDER,
                ErrandRiderInvite.State.DECLINED, T0.plus(Duration.ofHours(1)), ADMIN, T0, T0));
        assertThat(invites.hasActiveInvite(TENANT, declined.orderId(), queryRider, T0)).isFalse();

        var accepted = pendingOrders.get(2);
        var assigned = acceptedBy(accepted, queryRider, T0.plusSeconds(30));
        assertThat(errandOrders.compareAndSet(assigned, ErrandOrderState.PAID, accepted.version())).isTrue();
        assertThat(invites.hasActiveInvite(TENANT, accepted.orderId(), queryRider, T0)).isFalse();
    }

    @Test
    @DisplayName("V201 回滚拒绝截断新 ref_type；无长数据时可回滚并重装")
    void growthReferenceCapacityMigrationRollsBackWithoutTruncatingData() throws Exception {
        assertThat(growthReferenceLength()).isEqualTo(64);
        PublicId account = PublicId.random();
        String reference = "content:" + PublicId.random().value();
        byte[] rowId = UuidBytes.toBytes(PublicId.random().uuid());
        jdbc.update("INSERT INTO user_points_log (id, account_id, delta, reason, ref_type, created_at)"
                        + " VALUES (?, ?, 5, 'POST', ?, UTC_TIMESTAMP(6))",
                rowId, UuidBytes.toBytes(account.uuid()), reference);

        String rollback = migrationSql("db/migration/rollback/U201__growth_ref_type_capacity.sql");
        assertThatThrownBy(() -> jdbc.execute(rollback)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(jdbc.queryForObject("SELECT ref_type FROM user_points_log WHERE id = ?", String.class, rowId))
                .isEqualTo(reference);

        jdbc.update("DELETE FROM user_points_log WHERE id = ?", rowId);
        jdbc.execute(rollback);
        assertThat(growthReferenceLength()).isEqualTo(32);
        jdbc.execute(migrationSql("db/migration/V201__growth_ref_type_capacity.sql"));
        assertThat(growthReferenceLength()).isEqualTo(64);
    }

    private int growthReferenceLength() {
        return jdbc.queryForObject("SELECT CHARACTER_MAXIMUM_LENGTH FROM INFORMATION_SCHEMA.COLUMNS"
                + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user_points_log' AND COLUMN_NAME = 'ref_type'",
                Integer.class);
    }

    private String migrationSql(String resource) throws Exception {
        try (var stream = getClass().getClassLoader().getResourceAsStream(resource)) {
            if (stream == null) throw new IllegalStateException("Missing migration resource " + resource);
            return new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    @Test
    @DisplayName("事件 ID 主键冲突但轮次/类型不同必须失败，不能伪装为重放成功")
    void eventIdCollisionWithDifferentAttemptIsRejected() {
        ErrandOrder order = paidOrder();
        PublicId inviteId = PublicId.random();
        ErrandRiderInviteEvent original = event(inviteId, order, PublicId.random(),
                ErrandRiderInviteEvent.Type.INVITED, T0);
        inviteEvents.append(original);
        ErrandRiderInviteEvent conflicting = new ErrandRiderInviteEvent(original.eventId(), PublicId.random(),
                TENANT, inviteId, order.orderId(), RIDER, ADMIN, ErrandRiderInviteEvent.Type.REINVITED,
                T0.plusSeconds(1), T0.plus(Duration.ofHours(2)));

        assertThatThrownBy(() -> inviteEvents.append(conflicting))
                .isInstanceOf(org.jooq.exception.DataAccessException.class);
        assertThat(inviteEvents.listByInvite(TENANT, inviteId)).containsExactly(original);
    }

    @Test
    @DisplayName("MySQL 并发追加同一轮次/类型时由唯一键仲裁为单条历史且两个请求均可返回")
    void concurrentAppendForSameAttemptAndTypeKeepsOneEvent() throws Exception {
        ErrandOrder order = paidOrder();
        PublicId inviteId = PublicId.random();
        PublicId attemptId = PublicId.random();
        ErrandRiderInviteEvent first = event(inviteId, order, attemptId,
                ErrandRiderInviteEvent.Type.INVITED, T0);
        ErrandRiderInviteEvent replay = event(inviteId, order, attemptId,
                ErrandRiderInviteEvent.Type.INVITED, T0.plusSeconds(1));
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<?> firstWrite = workers.submit(() -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("invite event race start timeout");
                inviteEvents.append(first);
                return null;
            });
            Future<?> replayWrite = workers.submit(() -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("invite event race start timeout");
                inviteEvents.append(replay);
                return null;
            });
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            firstWrite.get(10, TimeUnit.SECONDS);
            replayWrite.get(10, TimeUnit.SECONDS);
        } finally {
            workers.shutdownNow();
        }

        assertThat(inviteEvents.listByInvite(TENANT, inviteId)).hasSize(1)
                .extracting(ErrandRiderInviteEvent::type).containsExactly(ErrandRiderInviteEvent.Type.INVITED);
    }

    @Test
    @DisplayName("真实事务中历史写失败会回滚邀约投影；通知入队失败会提交邀约与失败事件")
    void inviteProjectionAndHistoryShareOneTransactionButOutboxFailureIsIsolated() {
        ErrandOrder rollbackOrder = paidOrder();
        ErrandRiderInviteEventRepository failingHistory = new ErrandRiderInviteEventRepository() {
            @Override
            public void append(ErrandRiderInviteEvent event) {
                throw new IllegalStateException("history store unavailable");
            }

            @Override
            public List<ErrandRiderInviteEvent> listByInvite(long tenantId, PublicId inviteId) {
                return inviteEvents.listByInvite(tenantId, inviteId);
            }
        };
        ErrandRiderInviteService rollbackService = service(rollbackOrder, failingHistory, event -> { });

        assertThatThrownBy(() -> rollbackService.invite(command(rollbackOrder)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("history store unavailable");
        assertThat(countInviteRows(rollbackOrder.orderId())).isZero();

        service(rollbackOrder, inviteEvents, event -> { }).invite(command(rollbackOrder));
        assertThat(countInviteRows(rollbackOrder.orderId())).isOne();

        ErrandOrder publishFailureOrder = paidOrder();
        DomainEventPublisher failingOutbox = event -> {
            throw new IllegalStateException("outbox unavailable");
        };
        ErrandRiderInvite created = service(publishFailureOrder, inviteEvents, failingOutbox)
                .invite(command(publishFailureOrder));

        assertThat(countInviteRows(publishFailureOrder.orderId())).isEqualTo(1);
        assertThat(inviteEvents.listByInvite(TENANT, created.inviteId()))
                .extracting(ErrandRiderInviteEvent::type)
                .containsExactly(ErrandRiderInviteEvent.Type.INVITED,
                        ErrandRiderInviteEvent.Type.NOTIFICATION_PUBLISH_FAILED);
    }

    @Test
    @DisplayName("受邀骑手接受与广场骑手接单竞争同一订单行：两个入口只有一个接受 CAS 成功")
    void invitedAcceptAndSquareAcceptHaveOneDatabaseWinner() throws Exception {
        ErrandOrder open = openOrder();
        assertThat(errandOrders.insert(open)).isTrue();
        ErrandOrder paid = open.confirmPayment(new ErrandOrder.PaymentConfirmation(PublicId.random(), FEE,
                        PublicId.random(), PublicId.random(), T0),
                Supervision.byParty(PublicId.random(), ActorRole.STUDENT, "支付回执", T0),
                ErrandOrderState.UNPAID, open.version());
        assertThat(errandOrders.compareAndSet(paid, ErrandOrderState.UNPAID, open.version())).isTrue();

        ErrandRiderInviteService inviteService = service(errandOrders, inviteEvents, event -> { });
        ErrandRiderInvite invitation = inviteService.invite(new ErrandRiderInviteService.InviteCommand(
                TENANT, paid.orderId(), RIDER, ADMIN, 120, IdempotencyKey.of(paid.orderId().value()), null));
        PublicId plazaRider = PublicId.random();
        assertThat(inviteService.hasActiveInvite(TENANT, paid.orderId(), RIDER)).isTrue();
        assertThat(inviteService.hasActiveInvite(TENANT, paid.orderId(), plazaRider)).isFalse();
        assertThat(inviteService.hasActiveInvite(TENANT + 1, paid.orderId(), RIDER)).isFalse();
        invites.upsert(new ErrandRiderInvite(invitation.inviteId(), TENANT, invitation.orderId(), RIDER,
                ErrandRiderInvite.State.PENDING, T0.minusSeconds(1), ADMIN, invitation.createdAt(), T0));
        assertThat(inviteService.hasActiveInvite(TENANT, paid.orderId(), RIDER)).isFalse();
        ErrandOrder invitedAcceptance = acceptedBy(paid, RIDER);
        ErrandOrder plazaAcceptance = acceptedBy(paid, plazaRider);
        CountDownLatch ready = new CountDownLatch(3);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(3);
        try {
            var reissue = workers.submit(() -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("reissue timeout");
                try {
                    inviteService.invite(new ErrandRiderInviteService.InviteCommand(TENANT, paid.orderId(), RIDER,
                            ADMIN, 120, IdempotencyKey.of("expired-reissue"), null));
                    return true;
                } catch (com.feige.v2.kernel.error.V2Exception rejected) {
                    assertThat(rejected.errorCode()).isEqualTo(com.feige.v2.kernel.error.ErrorCode.ERRAND_INVITE_NOT_ALLOWED);
                    return false;
                }
            });
            Future<Boolean> invitedAcceptResult = workers.submit(() -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("invite accept race start timeout");
                return unitOfWork.inTransaction(() -> errandOrders.compareAndSet(
                        invitedAcceptance, ErrandOrderState.PAID, paid.version()));
            });
            Future<Boolean> plazaAcceptResult = workers.submit(() -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("square accept race start timeout");
                return unitOfWork.inTransaction(() -> errandOrders.compareAndSet(
                        plazaAcceptance, ErrandOrderState.PAID, paid.version()));
            });
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            boolean invitedAccepted = invitedAcceptResult.get(10, TimeUnit.SECONDS);
            boolean squareAccepted = plazaAcceptResult.get(10, TimeUnit.SECONDS);
            assertThat(List.of(invitedAccepted, squareAccepted)).containsExactlyInAnyOrder(true, false);

            ErrandOrder stored = errandOrders.findByIdInTenant(paid.orderId(), TENANT).orElseThrow();
            assertThat(stored.riderId()).isIn(RIDER, plazaRider);
            boolean reissued = reissue.get(10, TimeUnit.SECONDS);
            assertThat(inviteEvents.listByInvite(TENANT, invitation.inviteId()).stream()
                    .anyMatch(event -> event.type() == ErrandRiderInviteEvent.Type.REINVITED)).isEqualTo(reissued);
            assertThat(invites.listByOrder(TENANT, paid.orderId())).hasSize(1);
            assertThat(invites.listPendingForRider(TENANT, RIDER, T0, 50)).isEmpty();
            assertThat(inviteService.hasActiveInvite(TENANT, paid.orderId(), RIDER)).isFalse();
            var view = inviteService.adminListByOrder(TENANT, paid.orderId()).get(0);
            ErrandRiderInviteService.AdminInviteState expected = stored.riderId().equals(RIDER)
                    ? ErrandRiderInviteService.AdminInviteState.ACCEPTED
                    : ErrandRiderInviteService.AdminInviteState.TAKEN;
            assertThat(view.state()).isEqualTo(expected);
            assertThat(view.events()).extracting(ErrandRiderInviteEvent::type)
                    .contains(stored.riderId().equals(RIDER)
                            ? ErrandRiderInviteEvent.Type.ACCEPTED : ErrandRiderInviteEvent.Type.TAKEN);
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void concurrentSameKeyPublishesOnlyOneAttempt() throws Exception {
        var order = paidOrder();
        var published = new java.util.concurrent.atomic.AtomicInteger();
        var service = service(order, inviteEvents, event -> published.incrementAndGet());
        var command = command(order);
        var start = new java.util.concurrent.CyclicBarrier(2);
        java.util.concurrent.Callable<ErrandRiderInvite> submit = () -> {
            start.await(10, TimeUnit.SECONDS);
            return service.invite(command);
        };
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(submit);
            var second = workers.submit(submit);
            var invite = first.get(15, TimeUnit.SECONDS);
            assertThat(second.get(15, TimeUnit.SECONDS)).isEqualTo(invite);
            assertThat(countInviteRows(order.orderId())).isOne();
            assertThat(inviteEvents.listByInvite(TENANT, invite.inviteId())).extracting(ErrandRiderInviteEvent::type)
                    .containsExactly(ErrandRiderInviteEvent.Type.INVITED, ErrandRiderInviteEvent.Type.NOTIFICATION_QUEUED);
            String sql = "SELECT COUNT(*) FROM commerce_command_claim WHERE tenant_id = ? AND result_id = ? AND completed_at IS NOT NULL";
            Long completed = jdbc.queryForObject(sql, Long.class, TENANT, UuidBytes.toBytes(invite.inviteId().uuid()));
            System.out.printf("S15a SQL: %s [tenant=%d, invite=%s] => %d%n", sql, TENANT, invite.inviteId(), completed);
            assertThat(completed).isOne();
            assertThat(published.get()).isOne();
        }
    }

    private ErrandRiderInviteService service(ErrandOrder order, ErrandRiderInviteEventRepository history,
                                              DomainEventPublisher eventPublisher) {
        ErrandOrderRepository orderRepository = mock(ErrandOrderRepository.class);
        when(orderRepository.findByIdInTenant(order.orderId(), TENANT)).thenReturn(Optional.of(order));
        when(orderRepository.findByIdInTenantForUpdate(order.orderId(), TENANT)).thenReturn(Optional.of(order));
        return service(orderRepository, history, eventPublisher);
    }

    private ErrandRiderInviteService service(ErrandOrderRepository orderRepository,
                                              ErrandRiderInviteEventRepository history,
                                              DomainEventPublisher eventPublisher) {
        return new ErrandRiderInviteService(orderRepository, invites, history,
                new com.feige.v2.infrastructure.db.commerce.JooqRiderEligibility(dsl, TimeProvider.fixed(T0), 5000, 20),
                new OrderNumberGenerator() {
                    @Override
                    public String nextOrderNo(long tenantId, Channel channel, Instant at) {
                        return "IT-" + UUID.randomUUID();
                    }

                    @Override
                    public PublicId nextPublicId() {
                        return PublicId.random();
                    }
                }, TimeProvider.fixed(T0), eventPublisher, unitOfWork, new JooqIdempotentCommandRepository(dsl));
    }

    private static ErrandRiderInviteService.InviteCommand command(ErrandOrder order) {
        return new ErrandRiderInviteService.InviteCommand(TENANT, order.orderId(), RIDER, ADMIN, 120, IdempotencyKey.of(order.orderId().value()), null);
    }

    private long countInviteRows(PublicId orderId) {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM errand_rider_invite WHERE tenant_id = ? AND order_id = ?",
                Long.class, TENANT, UuidBytes.toBytes(orderId.uuid()));
        return count == null ? 0 : count;
    }

    private static ErrandRiderInviteEvent event(PublicId inviteId, ErrandOrder order, PublicId attemptId,
                                                 ErrandRiderInviteEvent.Type type, Instant occurredAt) {
        return new ErrandRiderInviteEvent(PublicId.random(), attemptId, TENANT, inviteId, order.orderId(), RIDER,
                ADMIN, type, occurredAt, T0.plus(Duration.ofHours(2)));
    }

    private static ErrandOrder paidOrder() {
        return confirmPayment(openOrder());
    }

    private static ErrandOrder confirmPayment(ErrandOrder open) {
        return open.confirmPayment(new ErrandOrder.PaymentConfirmation(PublicId.random(), FEE, PublicId.random(),
                        PublicId.random(), T0),
                Supervision.byParty(PublicId.random(), ActorRole.STUDENT, "支付回执", T0), ErrandOrderState.UNPAID, 1);
    }

    private static ErrandOrder openOrder() {
        PublicId orderId = PublicId.random();
        return ErrandOrder.open(new ErrandOrder.NewErrandOrder(orderId, TENANT,
                "E" + orderId.value().substring(0, 13), PublicId.random(), CAMPUS, 1, 800,
                T0.minusSeconds(3_600), T0.plusSeconds(21_600), "一号宿舍楼", "图书馆", "CATERING", null, null,
                FEE, POLICY, T0));
    }

    private static ErrandOrder acceptedBy(ErrandOrder paid, PublicId riderId) {
        return acceptedBy(paid, riderId, T0.plusSeconds(30));
    }

    private static ErrandOrder acceptedBy(ErrandOrder paid, PublicId riderId, Instant at) {
        RiderEligibility eligibility = new RiderEligibility(riderId, paid.orderId(), TENANT, CAMPUS,
                3, 1, 800, 5_000, T0.minusSeconds(3_600), T0.plusSeconds(21_600), at, at,
                RiderEligibility.Decision.ELIGIBLE, null);
        ErrandOrder.LocationConsent consent = new ErrandOrder.LocationConsent(1, "invite-race-terms", at,
                30.6586D, 104.0634D, 20, at);
        return paid.accept(new ErrandOrder.RiderAcceptance(riderId, at), eligibility, consent,
                Supervision.byParty(riderId, ActorRole.STUDENT, "广场接单", at),
                ErrandOrderState.PAID, paid.version());
    }


}
