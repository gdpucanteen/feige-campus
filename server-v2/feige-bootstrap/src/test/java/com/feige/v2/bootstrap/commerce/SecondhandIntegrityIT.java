package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import com.feige.v2.commerce.application.SecondhandCreditApplicationService;
import com.feige.v2.commerce.port.BrowseHistoryRepository;
import com.feige.v2.commerce.port.SecondhandCreditRepository;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.commerce.JooqBrowseHistoryRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandCreditRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.testutil.V2TestSchemas;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** 信用事件/分值真实事务与足迹复合键集游标的 MySQL 8.4 证据。 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("二手信用原子性与足迹分页（真库）")
class SecondhandIntegrityIT {

    private static final long TENANT = 9603L;
    private static final Instant T0 = Instant.parse("2026-11-20T10:00:00.123456Z");

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static JdbcTemplate jdbc;
    private static DataSource pool;
    private static DSLContext dsl;
    private static UnitOfWork unitOfWork;
    private static SecondhandCreditRepository credits;
    private static BrowseHistoryRepository history;
    private static TimeProvider time;

    @BeforeAll
    static void wire() {
        DriverManagerDataSource flywaySource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(flywaySource)).as("Flyway 必须真的执行 V188").isPositive();
        jdbc = new JdbcTemplate(flywaySource);
        pool = V2TestSchemas.pooledDataSource(MYSQL);
        dsl = V2TestSchemas.transactionalDsl(pool);
        unitOfWork = new JooqUnitOfWork(dsl);
        V2TestSchemas.assertUnitOfWorkBoundaryIsLive(pool, dsl, unitOfWork, "credit_boundary_probe");
        credits = new JooqSecondhandCreditRepository(dsl);
        history = new JooqBrowseHistoryRepository(dsl);
        time = TimeProvider.mutable(T0);
    }

    @BeforeEach
    void clear() {
        jdbc.update("DELETE FROM secondhand_credit_event");
        jdbc.update("DELETE FROM secondhand_credit_score");
        jdbc.update("DELETE FROM browse_history");
    }

    @Test
    @DisplayName("分值写故障回滚待应用事件；同订单重投最终恰好加 2")
    void scoreFailureRollsBackEventAndReplayAppliesOnce() {
        PublicId user = PublicId.random();
        PublicId order = PublicId.random();
        seedScore(user, 95);
        var broken = new ScoreFaultStore(credits, user, true);
        var brokenService = service(broken);

        assertThatThrownBy(() -> brokenService.onTradeCompleted(TENANT, order, user, PublicId.random(), T0))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("IT 注入");
        assertThat(credits.find(TENANT, user)).get().extracting(SecondhandCreditRepository.Score::score).isEqualTo(95);
        assertThat(eventCount(user)).isZero();
        assertThat(pendingCount(user)).isZero();

        var service = service(credits);
        service.onTradeCompleted(TENANT, order, user, PublicId.random(), T0);
        service.onTradeCompleted(TENANT, order, user, PublicId.random(), T0);
        assertThat(credits.find(TENANT, user)).get().extracting(SecondhandCreditRepository.Score::score).isEqualTo(97);
        assertThat(eventCount(user)).isEqualTo(1);
        assertThat(pendingCount(user)).isZero();
    }

    @Test
    @DisplayName("CAS 连续失败不得留下已完成事件；重投继续待应用事实")
    void casExhaustionRollsBackAndReplaySucceeds() {
        PublicId user = PublicId.random();
        PublicId order = PublicId.random();
        seedScore(user, 95);
        var service = service(new ScoreFaultStore(credits, user, false));

        assertThatThrownBy(() -> service.onArbitrationLoss(TENANT, order, user, T0))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("CAS");
        assertThat(eventCount(user)).isZero();
        assertThat(credits.find(TENANT, user)).get().extracting(SecondhandCreditRepository.Score::score).isEqualTo(95);

        service(credits).onArbitrationLoss(TENANT, order, user, T0);
        assertThat(credits.find(TENANT, user)).get().extracting(SecondhandCreditRepository.Score::score).isEqualTo(85);
        assertThat(eventCount(user)).isEqualTo(1);
        assertThat(pendingCount(user)).isZero();
    }

    @Test
    @DisplayName("买卖双方独立事件事务：卖家失败不拖回已提交买家，重投只补卖家")
    void sellerFailureDoesNotDoubleApplyBuyer() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId order = PublicId.random();
        seedScore(buyer, 95);
        seedScore(seller, 95);
        var service = service(new ScoreFaultStore(credits, seller, true));

        assertThatThrownBy(() -> service.onTradeCompleted(TENANT, order, buyer, seller, T0))
                .isInstanceOf(IllegalStateException.class);
        assertThat(credits.find(TENANT, buyer)).get().extracting(SecondhandCreditRepository.Score::score).isEqualTo(97);
        assertThat(credits.find(TENANT, seller)).get().extracting(SecondhandCreditRepository.Score::score).isEqualTo(95);
        assertThat(eventCount(buyer)).isEqualTo(1);
        assertThat(eventCount(seller)).isZero();

        service(credits).onTradeCompleted(TENANT, order, buyer, seller, T0);
        assertThat(credits.find(TENANT, buyer)).get().extracting(SecondhandCreditRepository.Score::score).isEqualTo(97);
        assertThat(credits.find(TENANT, seller)).get().extracting(SecondhandCreditRepository.Score::score).isEqualTo(97);
        assertThat(eventCount(buyer)).isEqualTo(1);
        assertThat(eventCount(seller)).isEqualTo(1);
    }

    @Test
    @DisplayName("同一事件并发重放被 dedupe 与行锁串行化，最终只计一次")
    void concurrentReplayAppliesExactlyOnce() throws Exception {
        PublicId user = PublicId.random();
        PublicId order = PublicId.random();
        seedScore(user, 95);
        var service = service(credits);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> service.onArbitrationLoss(TENANT, order, user, T0));
            var second = executor.submit(() -> service.onArbitrationLoss(TENANT, order, user, T0));
            first.get(15, TimeUnit.SECONDS);
            second.get(15, TimeUnit.SECONDS);
        }
        assertThat(credits.find(TENANT, user)).get().extracting(SecondhandCreditRepository.Score::score).isEqualTo(85);
        assertThat(eventCount(user)).isEqualTo(1);
        assertThat(pendingCount(user)).isZero();
    }

    @Test
    @DisplayName("足迹回访置顶；同 last_at 按 ID 倒序，跨页不重不漏且保留微秒游标")
    void revisitTopsHistoryAndCompositeCursorWalksWithoutLoss() {
        long tenant = TENANT + 10;
        PublicId user = PublicId.random();
        PublicId a = orderedId(1);
        PublicId b = orderedId(2);
        PublicId c = orderedId(3);
        insertHistory(tenant, user, a, T0, T0);
        insertHistory(tenant, user, b, T0, T0);
        insertHistory(tenant, user, c, T0.minusSeconds(1), T0.minusSeconds(1));
        insertHistory(tenant + 1, user, PublicId.random(), T0.plusSeconds(5), T0.plusSeconds(5));
        insertHistory(tenant, PublicId.random(), PublicId.random(), T0.plusSeconds(5), T0.plusSeconds(5));

        assertThat(walk(tenant, user)).containsExactly(b, a, c);
        history.record(tenant, user, c, T0.plusSeconds(1));
        List<PublicId> afterRevisit = walk(tenant, user);
        assertThat(afterRevisit).containsExactly(c, b, a).doesNotHaveDuplicates();
        var first = history.pageByUser(user, tenant, null, 2);
        assertThat(first.nextCursor()).contains("|", "123456");
        assertThat(history.pageByUser(user, tenant, first.nextCursor(), 2).items())
                .extracting(BrowseHistoryRepository.Record::id).containsExactly(a);
    }

    private static SecondhandCreditApplicationService service(SecondhandCreditRepository store) {
        return new SecondhandCreditApplicationService(store, time, unitOfWork);
    }

    private static void seedScore(PublicId user, int score) {
        assertThat(credits.updateScore(TENANT, user, 1L, score, T0)).isTrue();
    }

    private int eventCount(PublicId user) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_credit_event WHERE tenant_id = ?"
                + " AND user_id = UNHEX(REPLACE(?, '-', ''))", Integer.class, TENANT, user.value());
        return count == null ? 0 : count;
    }

    private int pendingCount(PublicId user) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_credit_event WHERE tenant_id = ?"
                + " AND user_id = UNHEX(REPLACE(?, '-', '')) AND applied_at IS NULL", Integer.class,
                TENANT, user.value());
        return count == null ? 0 : count;
    }

    private static List<PublicId> walk(long tenant, PublicId user) {
        List<PublicId> result = new ArrayList<>();
        String cursor = null;
        do {
            var page = history.pageByUser(user, tenant, cursor, 2);
            page.items().forEach(row -> result.add(row.id()));
            cursor = page.nextCursor();
        } while (cursor != null);
        return result;
    }

    private static void insertHistory(long tenant, PublicId user, PublicId historyId, Instant firstAt, Instant lastAt) {
        // 行 id 与 listing_id 取同一个值：record() 的 upsert 以 (user_id, listing_id) 为键，
        // 再用统一 id 断言"回访只推进 last_at、不新增行"（此前 listing_id 随机会让回访插出一条新行）。
        jdbc.update("INSERT INTO browse_history (id, tenant_id, user_id, listing_id, first_at, last_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?)", UuidBytes.toBytes(historyId.uuid()), tenant,
                UuidBytes.toBytes(user.uuid()), UuidBytes.toBytes(historyId.uuid()), utc(firstAt), utc(lastAt));
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
    }

    private static PublicId orderedId(long sequence) {
        return new PublicId(new UUID((1_700_000_000_000L << 16) | 0x7000L, 0x8000_0000_0000_0000L | sequence));
    }

    /** 只在指定用户的分值 CAS 上注入异常或持续冲突，其余语句走真库。 */
    private record ScoreFaultStore(SecondhandCreditRepository delegate, PublicId faultyUser,
                                   boolean throwOnUpdate) implements SecondhandCreditRepository {
        @Override
        public Optional<Score> find(long tenantId, PublicId userId) {
            return delegate.find(tenantId, userId);
        }

        @Override
        public Optional<Score> findForUpdate(long tenantId, PublicId userId) {
            return delegate.findForUpdate(tenantId, userId);
        }

        @Override
        public long countEvents(long tenantId, PublicId userId) {
            return delegate.countEvents(tenantId, userId);
        }

        @Override
        public List<Event> findEvents(long tenantId, PublicId userId) {
            return delegate.findEvents(tenantId, userId);
        }

        @Override
        public List<Event> findRecentEvents(long tenantId, PublicId userId, int limit) {
            return delegate.findRecentEvents(tenantId, userId, limit);
        }

        @Override
        public Optional<Event> begin(Event event) {
            return delegate.begin(event);
        }

        @Override
        public boolean markApplied(long tenantId, String dedupeKey, Instant at) {
            return delegate.markApplied(tenantId, dedupeKey, at);
        }

        @Override
        public boolean updateScore(long tenantId, PublicId userId, long expectedVersion, int newScore, Instant at) {
            if (userId.equals(faultyUser)) {
                if (throwOnUpdate) {
                    throw new IllegalStateException("IT 注入分值写故障");
                }
                return false;
            }
            return delegate.updateScore(tenantId, userId, expectedVersion, newScore, at);
        }
    }
}
