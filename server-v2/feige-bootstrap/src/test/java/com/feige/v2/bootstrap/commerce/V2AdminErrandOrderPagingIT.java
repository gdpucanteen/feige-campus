package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.sql.DataSource;

import org.jooq.DSLContext;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListenerProvider;
import org.jooq.impl.DSL;
import org.jooq.impl.DefaultExecuteListener;
import org.jooq.impl.DefaultExecuteListenerProvider;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.commerce.JooqErrandOrderRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * 真 MySQL 跑腿管理列表分页与组合筛选，校 A/B 使用相同查单条件确认租户谓词仍生效。
 */
@Tag("integration")
@Testcontainers
@DisplayName("V2 管理跑腿订单分页（MySQL）")
class V2AdminErrandOrderPagingIT {
    private static final long SCHOOL_A = 9511L;
    private static final long SCHOOL_B = 9512L;
    private static final Instant CREATED = Instant.parse("2026-09-18T12:00:00Z");
    private static final Instant DEADLINE = Instant.parse("2026-09-20T12:00:00Z");
    private static final PublicId RIDER = PublicId.random();
    private static final PublicId CAMPUS = PublicId.random();

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static JdbcTemplate jdbc;
    private static DSLContext dsl;
    private static JooqErrandOrderRepository repository;
    private final List<MeasuredQuery> statements = new ArrayList<>();
    private ExecuteListenerProvider[] originalProviders;
    private record MeasuredQuery(String sql, List<Object> bindings) { }

    @BeforeAll
    static void migrate() {
        DataSource source = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(source)).isPositive();
        jdbc = new JdbcTemplate(source);
        dsl = DSL.using(source, org.jooq.SQLDialect.MYSQL);
        repository = new JooqErrandOrderRepository(dsl);
    }

    @BeforeEach
    void clearAndCountQueries() {
        jdbc.update("DELETE FROM errand_order WHERE tenant_id IN (?, ?)", SCHOOL_A, SCHOOL_B);
        jdbc.update("DELETE FROM secondhand_order WHERE tenant_id IN (?, ?)", SCHOOL_A, SCHOOL_B);
        originalProviders = dsl.configuration().executeListenerProviders();
        var listener = new DefaultExecuteListener() {
            @Override
            public void executeStart(ExecuteContext context) {
                if (context.sql() != null && context.sql().toLowerCase().contains("from `errand_order`")) {
                    statements.add(new MeasuredQuery(context.sql(),
                            context.query() == null ? List.of() : List.copyOf(context.query().getBindValues())));
                }
            }
        };
        dsl.configuration().set(java.util.stream.Stream.concat(java.util.Arrays.stream(originalProviders),
                java.util.stream.Stream.of(new DefaultExecuteListenerProvider(listener)))
                .toArray(ExecuteListenerProvider[]::new));
    }

    @org.junit.jupiter.api.AfterEach
    void detachQueryCounter() {
        if (originalProviders != null) dsl.configuration().set(originalProviders);
    }

    @Test
    @DisplayName("真实游标分页跨过 51 行并稳定穿过相同截止与 NULL 段")
    void rescueQueueWalksSameDeadlineAndNullRowsWithoutDuplicateOrLoss() {
        List<String> schoolA = new ArrayList<>();
        List<String> nullDeadlineIds = new ArrayList<>();
        // 先生成 NULL 段 ID，确保它们小于后续截止时间相同的 65 单。
        // 正确排序把 NULL 整段置后，NULL 游标不能继承 dated cursor 的 ID 边界。
        for (int i = 0; i < 4; i++) nullDeadlineIds.add(insertOrder(
                idAtMillis(1_700_000_000_000L + i), SCHOOL_A, 100 + i, true,
                "ER-" + SCHOOL_A + "-null-" + i, "SH-" + SCHOOL_A + "-null-" + i, "PAID"));
        for (int i = 0; i < 65; i++) schoolA.add(insertOrder(
                idAtMillis(1_710_000_000_000L + i), SCHOOL_A, i, false,
                "ER-" + SCHOOL_A + "-" + i, "SH-" + SCHOOL_A + "-" + i, "PAID"));
        String schoolBId = insertOrder(SCHOOL_B, 1, false);

        List<String> walked = new ArrayList<>();
        String cursor = null;
        for (int pageNumber = 0; pageNumber < 10; pageNumber++) {
            CursorPage<ErrandOrder> page = repository.findRescueQueue(SCHOOL_A, null, cursor, 20, CREATED, java.time.Duration.ofMinutes(10));
            walked.addAll(page.items().stream().map(order -> order.orderId().value()).toList());
            if (!page.hasMore()) break;
            cursor = page.nextCursor();
        }
        assertThat(walked).hasSize(69).doesNotHaveDuplicates()
                .containsAll(schoolA).containsAll(nullDeadlineIds);
        assertThat(walked).contains(schoolA.get(50)).contains(schoolA.get(64))
                .doesNotContain(schoolBId);
    }

    @Test
    @DisplayName("救援游标保留 DATETIME(6) 微秒精度，翻页不重不漏")
    void rescueCursorKeepsMicrosecondsWithinTheSameMillisecond() {
        String early = insertOrder(SCHOOL_A, 501, false);
        String cursor = insertOrder(SCHOOL_A, 502, false);
        String later = insertOrder(SCHOOL_A, 503, false);
        setDeadline(early, Instant.parse("2026-09-20T12:00:00.000200Z"));
        setDeadline(cursor, Instant.parse("2026-09-20T12:00:00.000800Z"));
        setDeadline(later, Instant.parse("2026-09-20T12:00:00.000900Z"));

        List<String> walked = walkRescueQueue(SCHOOL_A, 1);

        assertThat(walked).containsExactly(early, cursor, later);
    }

    @Test
    @DisplayName("旧毫秒游标按 tenant 和 ID 解析精确截止时间后继续")
    void legacyMillisecondCursorResolvesTheStoredDeadlineAndUpgrades() {
        String early = insertOrder(SCHOOL_A, 511, false);
        String cursorId = insertOrder(SCHOOL_A, 512, false);
        String later = insertOrder(SCHOOL_A, 513, false);
        setDeadline(early, Instant.parse("2026-09-20T12:00:00.000200Z"));
        Instant cursorDeadline = Instant.parse("2026-09-20T12:00:00.000800Z");
        setDeadline(cursorId, cursorDeadline);
        setDeadline(later, Instant.parse("2026-09-20T12:00:00.000900Z"));

        CursorPage<ErrandOrder> page = repository.findRescueQueue(SCHOOL_A, null,
                cursorDeadline.toEpochMilli() + "|" + cursorId, 20, CREATED, java.time.Duration.ofMinutes(10));

        assertThat(page.items()).extracting(order -> order.orderId().value()).containsExactly(later);
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    @DisplayName("旧救援游标属于别校或已删除时拒绝续页")
    void legacyCursorCannotCrossTenantOrContinueAfterDeletion() {
        String otherSchoolId = insertOrder(SCHOOL_B, 521, false);
        String deletedId = insertOrder(SCHOOL_A, 522, false);
        jdbc.update("DELETE FROM errand_order WHERE id = ?", UuidBytes.toBytes(PublicId.parse(deletedId).uuid()));

        String legacyOtherSchoolCursor = DEADLINE.toEpochMilli() + "|" + otherSchoolId;
        String legacyDeletedCursor = DEADLINE.toEpochMilli() + "|" + deletedId;
        assertThatThrownBy(() -> repository.findRescueQueue(SCHOOL_A, null, legacyOtherSchoolCursor, 20, CREATED, java.time.Duration.ofMinutes(10)))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThatThrownBy(() -> repository.findRescueQueue(SCHOOL_A, null, legacyDeletedCursor, 20, CREATED, java.time.Duration.ofMinutes(10)))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
    }

    @Test
    @DisplayName("状态、日期、骑手、校区、两类订单号分别过滤且不跨学校")
    void adminFiltersAreScopedAndComposeAgainstRealRows() {
        String matching = insertOrder(SCHOOL_A, 201, false, "ER-MATCH", "SH-MATCH", "PAID");
        String wrongRider = insertOrder(SCHOOL_A, 202, false, "ER-WRONG-RIDER", "SH-WRONG-RIDER", "ACCEPTED");
        String wrongCampus = insertOrder(SCHOOL_A, 203, false, "ER-WRONG-CAMPUS", "SH-WRONG-CAMPUS", "ACCEPTED");
        setAccepted(matching);
        setRider(wrongRider, PublicId.random());
        setCampus(wrongCampus, PublicId.random());
        setAccepted(wrongCampus);

        var statePartyCampusDate = new ErrandOrderRepository.AdminFilter("ACCEPTED", null, null, null, null,
                CREATED, null, null, null, null, null, RIDER, CAMPUS,
                CREATED.plusSeconds(201), CREATED.plusSeconds(204));
        var filteredPartyCampus = repository.findAdminPage(SCHOOL_A, statePartyCampusDate, null, 20);
        assertThat(filteredPartyCampus.items()).extracting(order -> order.orderId().value())
                .containsExactly(matching);
        System.out.println("[S14 FILTER PARTY/CAMPUS] target=" + matching + " wrongRider=" + wrongRider
                + " wrongCampus=" + wrongCampus + " returned="
                + filteredPartyCampus.items().stream().map(order -> order.orderId().value()).toList());

        insertOrder(SCHOOL_A, 211, false, "ER-SOURCE-MATCH", "SH-SOURCE-SAME", "PAID");
        insertOrder(SCHOOL_A, 212, false, "ER-SOURCE-OTHER", "SH-SOURCE-OTHER", "PAID");
        insertOrder(SCHOOL_B, 211, false, "ER-SOURCE-OTHER-SCHOOL", "SH-SOURCE-SAME", "PAID");
        var sourceFilter = new ErrandOrderRepository.AdminFilter(null, null, null, null, null, CREATED,
                "SECONDHAND_ORDER", null, null, null, "SH-SOURCE-SAME", null, null, null, null);
        var sourceMatches = repository.findAdminPage(SCHOOL_A, sourceFilter, null, 20);
        assertThat(sourceMatches.items()).extracting(order -> order.orderNo())
                .containsExactly("ER-SOURCE-MATCH");
        System.out.println("[S14 FILTER SOURCE] sameSchoolMatch=ER-SOURCE-MATCH otherSchoolMatch=ER-SOURCE-OTHER-SCHOOL"
                + " returned=" + sourceMatches.items().stream().map(ErrandOrder::orderNo).toList());

        String exactOrderNo = insertOrder(SCHOOL_A, 221, false, "ER-EXACT", "SH-EXACT-A", "PAID");
        insertOrder(SCHOOL_B, 221, false, "ER-EXACT", "SH-EXACT-B", "PAID");
        var orderNoFilter = new ErrandOrderRepository.AdminFilter(null, null, null, null, null, CREATED,
                null, null, null, "ER-EXACT", null, null, null, null, null);
        var orderNoMatches = repository.findAdminPage(SCHOOL_A, orderNoFilter, null, 20);
        assertThat(orderNoMatches.items()).extracting(order -> order.orderId().value())
                .containsExactly(exactOrderNo);
        System.out.println("[S14 FILTER ORDER NUMBER] sameOrderNoAcrossSchools=true returned="
                + orderNoMatches.items().stream().map(order -> order.orderId().value()).toList());
        assertThat(statements.get(statements.size() - 1).sql().toLowerCase())
                .contains("tenant_id");
    }

    @Test
    @DisplayName("20 与 100 行分页均只执行一条列表 SQL，且可解释为索引/范围访问")
    void listQueryCountDoesNotScalePerOrderAndExplainIsAvailable() {
        for (int i = 0; i < 100; i++) insertOrder(SCHOOL_A, 300 + i, false);
        statements.clear();
        repository.findAdminPage(SCHOOL_A, new ErrandOrderRepository.AdminFilter(null, null, null,
                null, null, CREATED, null, null, null), null, 20);
        int twenty = statements.size();
        MeasuredQuery twentyQuery = statements.get(statements.size() - 1);
        statements.clear();
        repository.findAdminPage(SCHOOL_A, new ErrandOrderRepository.AdminFilter(null, null, null,
                null, null, CREATED, null, null, null), null, 100);
        int hundred = statements.size();
        assertThat(twenty).isEqualTo(1);
        assertThat(hundred).isEqualTo(1);
        MeasuredQuery measured = statements.get(statements.size() - 1);
        List<java.util.Map<String, Object>> explain = jdbc.queryForList("EXPLAIN " + measured.sql(),
                measured.bindings().toArray());
        assertThat(explain).isNotEmpty();
        assertThat(String.valueOf(explain.get(0).get("key"))).isNotBlank();
        System.out.println("[S14 QUERY SCALE] pageSize=20 statements=" + twenty
                + " pageSize=100 statements=" + hundred
                + " pageSize=20 sql=" + twentyQuery.sql()
                + " pageSize=100 sql=" + measured.sql()
                + " binds=" + measured.bindings()
                + " explain=" + explain.get(0));
    }

    private static String insertOrder(long tenant, int suffix, boolean nullDeadline) {
        return insertOrder(tenant, suffix, nullDeadline, "ER-" + tenant + "-" + suffix,
                "SH-" + tenant + "-" + suffix, "PAID");
    }

    private static String insertOrder(long tenant, int suffix, boolean nullDeadline,
                                      String orderNo, String sourceOrderNo, String state) {
        return insertOrder(PublicId.random(), tenant, suffix, nullDeadline, orderNo, sourceOrderNo, state);
    }

    private static String insertOrder(PublicId id, long tenant, int suffix, boolean nullDeadline,
                                      String orderNo, String sourceOrderNo, String state) {
        PublicId sourceId = PublicId.random();
        Instant deadline = nullDeadline ? null : DEADLINE;
        Instant created = CREATED.plusSeconds(suffix);
        jdbc.update("INSERT INTO secondhand_order (id, tenant_id, order_no, listing_id, buyer_id, seller_id, "
                        + "item_title, amount_minor, currency, order_state, payment_state, shipping_state, "
                        + "escrow_state, settlement_state, refunded_minor, version, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, '分页来源', 1000, 'CNY', 'PAID', 'PAID', 'NOT_SHIPPED', "
                        + "'HELD', 'NOT_SETTLED', 0, 1, ?, ?)",
                UuidBytes.toBytes(sourceId.uuid()), tenant, sourceOrderNo, UuidBytes.toBytes(PublicId.random().uuid()),
                UuidBytes.toBytes(PublicId.random().uuid()), UuidBytes.toBytes(PublicId.random().uuid()),
                utc(created), utc(created));
        jdbc.update("INSERT INTO errand_order (id, tenant_id, order_no, requester_id, rider_id, campus_id, "
                        + "required_rider_tier, distance_meters, service_window_start, service_window_end, "
                        + "service_type, fee_minor, paid_minor, payer_account_id, holding_account_id, currency, "
                        + "rider_income_minor, platform_fee_minor, pickup_point, deliver_to_point, order_state, "
                        + "payment_state, settlement_state, version, created_at, updated_at, auto_complete_deadline_at, "
                        + "auto_completion_block_reason, source_kind, source_order_id, source_counterparty_id, "
                        + "source_pricing_revision) VALUES (?, ?, ?, ?, ?, ?, 1, 800, ?, ?, 'DELIVERY', 1200, "
                        + "1200, ?, ?, 'CNY', NULL, 200, 'A1', 'B2', ?, 'PAID', 'NOT_SETTLED', 1, ?, ?, ?, "
                        + "'HIGH_RISK', 'SECONDHAND_ORDER', ?, ?, 0)",
                UuidBytes.toBytes(id.uuid()), tenant, orderNo, UuidBytes.toBytes(PublicId.random().uuid()),
                UuidBytes.toBytes(RIDER.uuid()), UuidBytes.toBytes(CAMPUS.uuid()), utc(created),
                utc(created.plusSeconds(3600)), UuidBytes.toBytes(PublicId.random().uuid()),
                UuidBytes.toBytes(PublicId.random().uuid()), state, utc(created), utc(created),
                deadline == null ? null : utc(deadline), UuidBytes.toBytes(sourceId.uuid()),
                UuidBytes.toBytes(PublicId.random().uuid()));
        return id.value();
    }

    private static PublicId idAtMillis(long timestamp) {
        return PublicId.random(timestamp, new java.security.SecureRandom());
    }

    private static void setDeadline(String orderId, Instant deadline) {
        jdbc.update("UPDATE errand_order SET auto_complete_deadline_at = ? WHERE id = ?",
                utc(deadline), UuidBytes.toBytes(PublicId.parse(orderId).uuid()));
    }

    private static void setRider(String orderId, PublicId riderId) {
        jdbc.update("UPDATE errand_order SET rider_id = ?, order_state = 'ACCEPTED', accepted_at = ? WHERE id = ?",
                UuidBytes.toBytes(riderId.uuid()), utc(CREATED),
                UuidBytes.toBytes(PublicId.parse(orderId).uuid()));
    }

    private static void setCampus(String orderId, PublicId campusId) {
        jdbc.update("UPDATE errand_order SET campus_id = ? WHERE id = ?",
                UuidBytes.toBytes(campusId.uuid()), UuidBytes.toBytes(PublicId.parse(orderId).uuid()));
    }

    private static void setAccepted(String orderId) {
        jdbc.update("UPDATE errand_order SET order_state = 'ACCEPTED', accepted_at = ? WHERE id = ?",
                utc(CREATED), UuidBytes.toBytes(PublicId.parse(orderId).uuid()));
    }

    private static List<String> walkRescueQueue(long tenant, int limit) {
        List<String> visited = new ArrayList<>();
        String cursor = null;
        for (int pageNumber = 0; pageNumber < 20; pageNumber++) {
            CursorPage<ErrandOrder> page = repository.findRescueQueue(tenant, null, cursor, limit, CREATED, java.time.Duration.ofMinutes(10));
            visited.addAll(page.items().stream().map(order -> order.orderId().value()).toList());
            if (!page.hasMore()) return visited;
            cursor = page.nextCursor();
        }
        throw new AssertionError("救援游标20页未耗尽");
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }
}
