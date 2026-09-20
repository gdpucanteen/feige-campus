package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.UUID;

import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandOrderRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * VC-150 的判定用例：{@code errand_order.rider_income_minor BIGINT NOT NULL DEFAULT 0}
 * （V1__v2_baseline.sql:430）与聚合契约"NULL=未固化"互斥，非完成态跑腿单<b>读写同死</b>。
 *
 * <p>契约两侧（本用例只钉行为，不复述论证——完整机制与拍板材料见 {@code audit-evidence/VC-150/}）：
 *
 * <ul>
 *   <li><b>聚合侧</b>：{@code ErrandOrder.checkInvariants} 规定只有 COMPLETED 可以携带正的
 *       骑手收益（"完成态必须已固化正的骑手收益"/"只有完成订单可以固化骑手收益"），
 *       {@code ErrandOrder.open} 造出的非完成单 {@code riderEarning == null}；</li>
 *   <li><b>schema 侧</b>：列声明 {@code NOT NULL DEFAULT 0}，任何写入 NULL（含仓储
 *       {@code JooqErrandOrderRepository.insert/compareAndSet} 对未固化收益的显式写法）
 *       被 MySQL 1048 拒绝；任何省略该列的行落默认值 0，读回时
 *       {@code JooqErrandOrderRepository.minor} 把非 NULL 折成 Money 事实，
 *       聚合重构立即抛"只有完成订单可以固化骑手收益"。</li>
 * </ul>
 *
 * <p><b>为什么挂起而不是修</b>：唯一修法是迁移把该列改 NULLable（并拍板既有非完成态行的
 * 0 值是否回填 NULL），属生产 schema 语义变更，按八人执行文档 §7 纪律须 PM 拍板
 * （材料包 {@code audit-evidence/VC-150/decision-brief.md}）。挂起期间本用例即修复验收标准：
 * 列改 NULLable 后移除 {@code @Disabled}，两条用例必须全绿；先红实证与"候选迁移确实翻绿"的
 * 变异对照分别见 {@code audit-evidence/VC-150/red-before-fix.txt} 与 {@code mutate-check.txt}
 * （复跑挂起用例：{@code -Djunit.jupiter.conditions.deactivate=org.junit.*DisabledCondition}）。
 *
 * <p>常绿的对照用例（完成态行带正收益）不挂起：它证明台架本身有效、
 * 死因特定于"非完成态 × 该列"的组合，而不是夹具写错。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("VC-150 跑腿骑手收益列与聚合'NULL=未固化'契约（真库）：非完成态读/写各一条先红 + 完成态对照")
class ErrandRiderIncomeNullContractIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static JdbcTemplate jdbc;
    private static ErrandOrderRepository errands;

    @BeforeAll
    static void wire() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        errands = new JooqErrandOrderRepository(DSL.using(dataSource, org.jooq.SQLDialect.MYSQL));
    }

    @Test
    @Disabled("VC-150 待 PM 拍板（执行文档 §7 第 14 项）：列改 NULLable + 既有 0 值是否回填。"
            + "解除条件：候选迁移（V24 或后继号）合入迁移链后移除本注解，本用例即验收标准。"
            + "先红实证：audit-evidence/VC-150/red-before-fix.txt；材料包：audit-evidence/VC-150/decision-brief.md")
    @DisplayName("读死：非完成态行省略 rider_income_minor 落默认 0，聚合重构即抛'只有完成订单可以固化骑手收益'——"
            + "期望是非完成态行能以 riderEarning=null 重构")
    void nonCompleteRowMustReconstructWithUnfixedEarning() {
        PublicId id = insertNonCompleteOrderViaSql(9511L);

        var found = errands.findById(id);

        assertThat(found).as("非完成态行必须能从真库重构（当前：读路径在聚合不变量处抛错）").isPresent();
        assertThat(found.orElseThrow().riderEarning())
                .as("列默认值 0 不得折算成收益事实：NULL 才是'未固化'").isNull();
    }

    @Test
    @Disabled("VC-150 待 PM 拍板（执行文档 §7 第 14 项）：列改 NULLable + 既有 0 值是否回填。"
            + "解除条件：候选迁移（V24 或后继号）合入迁移链后移除本注解，本用例即验收标准。"
            + "先红实证：audit-evidence/VC-150/red-before-fix.txt；材料包：audit-evidence/VC-150/decision-brief.md")
    @DisplayName("写死：ErrandOrder.open 的非完成单 riderEarning=null，insert 显式写 NULL 被 NOT NULL 拒绝——"
            + "期望是非完成态跑腿单能落库")
    void freshOrderWithUnfixedEarningMustPersist() {
        Instant now = Instant.now();
        ErrandOrder fresh = ErrandOrder.open(new ErrandOrder.NewErrandOrder(PublicId.random(), 9512L,
                "VC150-W-" + UUID.randomUUID(), PublicId.random(), PublicId.random(), 1, 800,
                now.minusSeconds(60), now.plusSeconds(3600), "一号宿舍楼", "图书馆",
                Money.ofMinor(1200, "CNY"), now));

        boolean persisted = errands.insert(fresh);

        assertThat(persisted).as("非完成态跑腿单必须能落库（当前：rider_income_minor 写 NULL 被 NOT NULL 拒绝）")
                .isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM errand_order WHERE id = ?", Integer.class,
                bytes(fresh.orderId()))).as("落库后必须真的能按主键读回").isEqualTo(1);
    }

    @Test
    @DisplayName("对照（常绿）：完成态行携带正收益，读写往返正常——死因特定于非完成态，不是台架或夹具")
    void completedRowWithPositiveIncomeRoundTrips() {
        PublicId id = insertCompletedOrderViaSql(9513L);

        var found = errands.findById(id);

        assertThat(found).as("完成态行必须能从真库重构").isPresent();
        assertThat(found.orElseThrow().riderEarning()).as("完成态的正收益必须是 Money 事实而非 null")
                .isEqualTo(Money.ofMinor(1000, "CNY"));
    }

    // ------------------------------------------------------------------ 夹具

    /**
     * 非完成态行（PAID，已捕获资金态）：<b>省略</b> {@code rider_income_minor}，
     * 让它落列默认值 0——这正是"任何按 schema 建出的行天然违反聚合契约"的证据形状
     * （填 0 与省略等价；填正数则直接在重构时被同一条不变量拒绝，见挂起 IT 的既有注解）。
     * 资金事实（paid_minor + 双方账户）与聚合不变量对齐，缺了会在读路径先被拒，混淆死因。
     */
    private PublicId insertNonCompleteOrderViaSql(long tenantId) {
        PublicId id = PublicId.random();
        Instant now = Instant.now();
        jdbc.update("INSERT INTO errand_order (id, tenant_id, order_no, requester_id, rider_id, campus_id,"
                + " required_rider_tier, distance_meters, service_window_start, service_window_end,"
                + " service_type, fee_minor, paid_minor, payer_account_id, holding_account_id, currency,"
                + " platform_fee_minor, pickup_point, deliver_to_point,"
                + " order_state, payment_state, settlement_state, paid_at, version, created_at, updated_at)"
                + " VALUES (?, ?, 'VC150-R', ?, ?, ?, 1, 800, ?, ?, 'DELIVERY', 1200, 1200, ?, ?, 'CNY',"
                + " 200, 'A1', 'B2', 'PAID', 'PAID', 'NOT_SETTLED', ?, 1, ?, ?)",
                bytes(id), tenantId, bytes(PublicId.random()), bytes(PublicId.random()), bytes(PublicId.random()),
                utc(now.minusSeconds(60)), utc(now.plusSeconds(3600)),
                bytes(PublicId.random()), bytes(PublicId.random()), utc(now), utc(now), utc(now));
        return id;
    }

    /** 对照行：COMPLETED + 正收益 + 结算已请求，满足聚合全部完成态不变量。 */
    private PublicId insertCompletedOrderViaSql(long tenantId) {
        PublicId id = PublicId.random();
        Instant now = Instant.now();
        jdbc.update("INSERT INTO errand_order (id, tenant_id, order_no, requester_id, rider_id, campus_id,"
                + " required_rider_tier, distance_meters, service_window_start, service_window_end,"
                + " service_type, fee_minor, paid_minor, payer_account_id, holding_account_id, currency,"
                + " rider_income_minor, platform_fee_minor, pickup_point, deliver_to_point,"
                + " order_state, payment_state, settlement_state, paid_at, accepted_at, picked_up_at,"
                + " delivered_at, completed_at, version, created_at, updated_at)"
                + " VALUES (?, ?, 'VC150-C', ?, ?, ?, 1, 800, ?, ?, 'DELIVERY', 1200, 1200, ?, ?, 'CNY',"
                + " 1000, 200, 'A1', 'B2', 'COMPLETED', 'PAID', 'SETTLEMENT_REQUESTED', ?, ?, ?, ?, ?, 1, ?, ?)",
                bytes(id), tenantId, bytes(PublicId.random()), bytes(PublicId.random()), bytes(PublicId.random()),
                utc(now.minusSeconds(3600)), utc(now.plusSeconds(3600)),
                bytes(PublicId.random()), bytes(PublicId.random()),
                utc(now.minusSeconds(3500)), utc(now.minusSeconds(3400)), utc(now.minusSeconds(3300)),
                utc(now.minusSeconds(3200)), utc(now.minusSeconds(3100)), utc(now), utc(now));
        return id;
    }

    /** DATETIME(6) 列存 UTC 挂钟时间，与适配器口径一致（东八机器上假绿的来源，见既有 IT 注释）。 */
    private static java.time.LocalDateTime utc(Instant instant) {
        return java.time.LocalDateTime.ofInstant(instant, java.time.ZoneOffset.UTC);
    }

    private static byte[] bytes(PublicId id) {
        UUID uuid = id.uuid();
        ByteBuffer buffer = ByteBuffer.allocate(16);
        buffer.putLong(uuid.getMostSignificantBits());
        buffer.putLong(uuid.getLeastSignificantBits());
        return buffer.array();
    }
}
