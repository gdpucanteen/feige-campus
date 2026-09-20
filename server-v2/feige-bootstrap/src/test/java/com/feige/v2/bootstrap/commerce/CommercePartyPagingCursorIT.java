package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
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
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * 交接文档 §12.8 点名的真库 IT 欠账（当事人翻页半区）：
 * {@code findPageByParty} 与 {@code countAcceptedBetween} 的游标与端点语义。
 *
 * <p>既有 {@code CommerceReadPathsIT} 已钉住"租户+当事人"两把谓词（二手侧）与
 * {@code countAcceptedBetween} 的"按事实计不按状态计"；本类补的是它没碰的部分：
 *
 * <ul>
 *   <li><b>跑腿单的 {@code findPageByParty} 此前零真库覆盖</b>——角色决定谓词列
 *       （PUBLISHER 走 {@code requester_id}、RIDER 走 {@code rider_id}）、游标
 *       {@code id > ?} 与 {@code order by id} 同向、翻页不重不漏，只在真库上量得出来；</li>
 *   <li>二手侧的<b>游标行为</b>：越界游标空页、同一游标重放结果稳定、游标后页不回放前页；</li>
 *   <li>{@code countAcceptedBetween} 的<b>区间端点</b>：{@code [from, to)} 含头不含尾
 *       必须在边界行上钉死——半开写成了闭区间，跨日边界就会重复计入配额。</li>
 * </ul>
 *
 * <p>行由本用例直接 INSERT（读路径不借写路径），每条用例用自己的租户，互不污染。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("交易当事人翻页与接单量区间（真库）：角色谓词 / 游标同向不重不漏 / 端点含头不含尾")
class CommercePartyPagingCursorIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final byte[] CIPHER_KEY = new byte[32];

    static {
        java.util.Arrays.fill(CIPHER_KEY, (byte) 0x4A);
    }

    private static JdbcTemplate jdbc;
    private static SecondhandOrderRepository secondhand;
    private static ErrandOrderRepository errands;

    @BeforeAll
    static void wire() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        var dsl = DSL.using(dataSource, org.jooq.SQLDialect.MYSQL);
        secondhand = new JooqSecondhandOrderRepository(dsl, new AesGcmCipher(CIPHER_KEY));
        errands = new JooqErrandOrderRepository(dsl);
    }

    @Test
    @org.junit.jupiter.api.Disabled("仍被生产缺陷阻断（登记不静默修），2026-09-20 解除挂起实证后重新挂起，缺陷分两段："
            + "【已修】JooqErrandOrderRepository.java:98 声明了 errand_order.paid_at 字段，但真表没有这一列——"
            + "V1 建表无此列，V14 A2 段给 errand_order 补列时漏了它（V14 只给 secondhand_order 加了 paid_at，"
            + "见 V14__commerce_state_machine_persistence.sql:26）。适配器的 COLUMNS 投影（findById/findByOrderNo/"
            + "findPageByParty/四个超时扫描）与 insert(:169)、compareAndSet(:204) 全部引用该列，真库上一律 "
            + "1054 Unknown column。已由 V21__errand_order_paid_at.sql 补列（DATETIME(6) NULL，对齐 secondhand_order）；"
            + "解除挂起后 1054 实证消失，用例推进到聚合重构段。"
            + "【未修·当前阻断根因】errand_order.rider_income_minor 是 NOT NULL DEFAULT 0（V1:430，后续迁移未改），"
            + "而聚合契约是\"NULL=未固化\"：JooqErrandOrderRepository.minor(:368) 只把 NULL 折成 riderEarning=null，"
            + "非 NULL（含列默认值 0）一律折成 Money 事实，ErrandOrder.checkInvariants(:635) 随即抛"
            + "\"只有完成订单可以固化骑手收益\"——非完成态行在真库上无法重构；insert(:164)/compareAndSet(:199) "
            + "对未固化收益写 NULL 又会被 NOT NULL 拒绝，跑腿单写路径同样死于该列。"
            + "夹具无论填 0/1000 还是省略（落默认 0）都过不了，唯一修法是迁移把该列改 NULLable"
            + "（并决策既有非完成态行的 0 值是否回填 NULL），属生产 schema 语义变更，超出当次授权，按纪律挂起待修。")
    @DisplayName("跑腿单当事人翻页：角色决定谓词列、他校同身份不串台；游标升序推进不重不漏、越界游标空页"
            + "【挂起：paid_at 缺列已由 V21 修复，仍被 rider_income_minor 非空约束阻断】")
    void errandPartyPagingWalksCursorWithoutDupOrLoss() {
        long tenant = 9411L;
        long otherTenant = 9412L;
        PublicId publisher = PublicId.random();
        PublicId riderA = PublicId.random();
        PublicId riderB = PublicId.random();
        PublicId riderC = PublicId.random();

        // 发布人视角 5 单（骑手三种人）；riderA 恰好接两单，供骑手视角断言。
        List<String> published = new ArrayList<>();
        published.add(insertErrandOrder(tenant, publisher, riderA, "it-ep-1"));
        published.add(insertErrandOrder(tenant, publisher, riderB, "it-ep-2"));
        published.add(insertErrandOrder(tenant, publisher, riderC, "it-ep-3"));
        published.add(insertErrandOrder(tenant, publisher, riderA, "it-ep-4"));
        published.add(insertErrandOrder(tenant, publisher, riderB, "it-ep-5"));
        // 他校同身份：少租户谓词就会串进任何一页。
        String crossTenant = insertErrandOrder(otherTenant, publisher, riderA, "it-ep-cross");

        // 发布人视角整条分页链走完：并集恰好 5 单、无重复、逐页升序（游标 id > ? 与 order by id 同向）。
        List<String> walked = walkPageByPage(
                (cursor, limit) -> errands.findPageByParty(
                        ErrandOrderRepository.PartyRole.PUBLISHER, tenant, publisher, cursor, limit),
                order -> order.orderId().value());
        assertThat(walked).as("翻页并集不重不漏，恰好是发布人的全部订单（他校同身份不在内）")
                .containsExactlyInAnyOrderElementsOf(published);
        assertThat(walked).as("游标方向与排序同向：串起来的页是 id 升序")
                .isSortedAccordingTo(Comparator.naturalOrder());

        // 骑手视角走的是另一条谓词列：riderA 接的两单，不与发布人视角混。
        CursorPage<ErrandOrder> riderView = errands.findPageByParty(
                ErrandOrderRepository.PartyRole.RIDER, tenant, riderA, null, 10);
        assertThat(riderView.items()).extracting(order -> order.orderId().value())
                .as("同一账号在骑手视角看到的只是 rider_id 指着他的那两单")
                .containsExactlyInAnyOrder(published.get(0), published.get(3));

        // 他校视角：租户谓词在 SQL 里，B 校只看得到自己那一单。
        assertThat(errands.findPageByParty(ErrandOrderRepository.PartyRole.PUBLISHER, otherTenant, publisher,
                null, 10).items()).extracting(order -> order.orderId().value()).containsExactly(crossTenant);

        // 越界游标：末条之后没有更多——空页 + 无下一游标，而不是异常或重复末页。
        String lastId = walked.get(walked.size() - 1);
        CursorPage<ErrandOrder> beyond = errands.findPageByParty(
                ErrandOrderRepository.PartyRole.PUBLISHER, tenant, publisher, lastId, 10);
        assertThat(beyond.items()).as("越界游标必须返回空页").isEmpty();
        assertThat(beyond.hasMore()).isFalse();
        assertThat(beyond.nextCursor()).isNull();

        // 空白游标按首页处理（调用方透传空串不炸、不返回空集）。
        assertThat(errands.findPageByParty(ErrandOrderRepository.PartyRole.PUBLISHER, tenant, publisher, "   ",
                10).items()).hasSize(5);
    }

    @Test
    @DisplayName("二手单当事人翻页游标语义：买卖双侧各自成页、翻页不重不漏、同游标重放结果稳定")
    void secondhandPartyPagingIsStableUnderReplay() {
        long tenant = 9421L;
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId otherSeller = PublicId.random();

        String boughtFromSeller = insertSecondhandOrder(tenant, buyer, seller, "it-so-1");
        String boughtFromOther = insertSecondhandOrder(tenant, buyer, otherSeller, "it-so-2");
        String soldToOther = insertSecondhandOrder(tenant, PublicId.random(), seller, "it-so-3");
        String boughtFromThird = insertSecondhandOrder(tenant, buyer, PublicId.random(), "it-so-4");

        // 买家视角共 3 单，limit=2 必须翻两页：并集不重不漏。
        List<String> walked = walkPageByPage(
                (cursor, limit) -> secondhand.findPageByParty(
                        SecondhandOrderRepository.PartyRole.BUYER, tenant, buyer, cursor, limit),
                order -> order.orderId().value());
        assertThat(walked).as("买家视角翻页并集恰好 3 单")
                .containsExactlyInAnyOrder(boughtFromSeller, boughtFromOther, boughtFromThird);
        assertThat(walked).hasSize(3).as("limit=2 走两页共 3 行").isSortedAccordingTo(Comparator.naturalOrder());

        // 卖家视角只有自己卖出的两单，与买家视角是不同集合。
        CursorPage<SecondhandOrder> sells = secondhand.findPageByParty(
                SecondhandOrderRepository.PartyRole.SELLER, tenant, seller, null, 10);
        assertThat(sells.items()).extracting(order -> order.orderId().value())
                .containsExactlyInAnyOrder(boughtFromSeller, soldToOther);

        // 同一游标重放：翻页是"按游标查"而不是"翻第 N 页"——无写入时同一游标结果必须一致，
        // 且游标后的页不回放前一页的行。
        CursorPage<SecondhandOrder> first = secondhand.findPageByParty(
                SecondhandOrderRepository.PartyRole.BUYER, tenant, buyer, null, 2);
        assertThat(first.items()).hasSize(2);
        assertThat(first.hasMore()).isTrue();
        String cursor = first.nextCursor();
        assertThat(cursor).as("还有下一页时必须带出游标").isNotBlank();
        CursorPage<SecondhandOrder> replayA = secondhand.findPageByParty(
                SecondhandOrderRepository.PartyRole.BUYER, tenant, buyer, cursor, 2);
        CursorPage<SecondhandOrder> replayB = secondhand.findPageByParty(
                SecondhandOrderRepository.PartyRole.BUYER, tenant, buyer, cursor, 2);
        assertThat(replayA.items()).extracting(order -> order.orderId().value())
                .as("同一游标重放两次结果一致")
                .containsExactlyElementsOf(replayB.items().stream().map(o -> o.orderId().value()).toList());
        assertThat(replayA.items()).as("游标后的页不重复前一页的行")
                .noneMatch(order -> first.items().stream()
                        .anyMatch(f -> f.orderId().value().equals(order.orderId().value())));
    }

    @Test
    @DisplayName("当日接单量区间端点：[from, to) 含头不含尾；未接单/他骑手/他校不计；空区间为 0")
    void acceptedCountBoundariesAreHalfOpen() {
        long tenant = 9431L;
        PublicId rider = PublicId.random();
        PublicId publisher = PublicId.random();

        // 全部截到微秒：DATETIME(6) 的比较粒度就是微秒，纳秒尾数会让边界行落进"差一截"的假象。
        Instant from = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Instant to = from.plusSeconds(60);

        insertErrandOrderAt(tenant, publisher, rider, "it-bd-at-from", from);
        insertErrandOrderAt(tenant, publisher, rider, "it-bd-before-from", from.minusNanos(1_000));
        insertErrandOrderAt(tenant, publisher, rider, "it-bd-inside", to.minusNanos(1_000));
        insertErrandOrderAt(tenant, publisher, rider, "it-bd-at-to", to);
        insertErrandOrderAt(tenant, publisher, PublicId.random(), "it-bd-other-rider", from.plusSeconds(1));
        insertErrandOrderAt(9432L, publisher, rider, "it-bd-other-tenant", from.plusSeconds(1));
        insertErrandOrderAt(tenant, publisher, rider, "it-bd-never-accepted", null);

        assertThat(errands.countAcceptedBetween(tenant, rider, from, to))
                .as("恰好两单：from 当刻计入（ge），to 当刻不计（lt），边界外/他人/未接单都不算")
                .isEqualTo(2);

        // 空区间：from == to 必须是 0，而不是把整段都数进去。
        assertThat(errands.countAcceptedBetween(tenant, rider, from, from))
                .as("空区间 [from, from) 返回 0").isZero();
    }

    // ------------------------------------------------------------------ 翻页工具

    /** 从首页开始按 nextCursor 走完整条分页链；带 100 页保险上限，游标协议坏了就显式失败而不是死循环。 */
    private static <T> List<String> walkPageByPage(
            java.util.function.BiFunction<String, Integer, CursorPage<T>> fetcher, Function<T, String> idOf) {
        List<String> visited = new ArrayList<>();
        String cursor = null;
        for (int page = 0; page < 100; page++) {
            CursorPage<T> current = fetcher.apply(cursor, 2);
            List<String> ids = current.items().stream().map(idOf).toList();
            visited.addAll(ids);
            if (!current.hasMore()) {
                assertThat(current.nextCursor()).as("没有下一页时游标必须为 null").isNull();
                return visited;
            }
            cursor = current.nextCursor();
            assertThat(cursor).as("翻页游标必须是当页最后一行的 id").isEqualTo(ids.get(ids.size() - 1));
        }
        throw new AssertionError("100 页未走完：游标协议疑似成环");
    }

    // ------------------------------------------------------------------ 直接建行

    private static String insertSecondhandOrder(long tenantId, PublicId buyer, PublicId seller, String tag) {
        PublicId id = PublicId.random();
        Instant now = Instant.now();
        jdbc.update("INSERT INTO secondhand_order (id, tenant_id, order_no, listing_id, buyer_id, seller_id,"
                + " item_title, amount_minor, currency, order_state, payment_state, shipping_state, escrow_state,"
                + " settlement_state, refunded_minor, version, created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, '游标商品', 1000, 'CNY', 'CREATED', 'UNPAID', 'NOT_SHIPPED',"
                + " 'NONE', 'NOT_SETTLED', 0, 1, ?, ?)",
                bytes(id), tenantId, tag, bytes(PublicId.random()), bytes(buyer), bytes(seller), utc(now), utc(now));
        return id.value();
    }

    private static String insertErrandOrder(long tenantId, PublicId publisher, PublicId rider, String tag) {
        return insertErrandOrderAt(tenantId, publisher, rider, tag, Instant.now().minusSeconds(60));
    }

    private static String insertErrandOrderAt(long tenantId, PublicId publisher, PublicId rider, String tag,
                                              Instant acceptedAt) {
        PublicId id = PublicId.random();
        Instant now = Instant.now();
        // 夹具携带资金事实（paid_minor + 双方账户）：行是 payment_state='PAID' 的已捕获资金态，
        // 聚合重构不变量（ErrandOrder.checkInvariants）要求实付为正且付款/持有账户齐备，
        // 缺了会在仓储读路径 map() 时被拒——这是夹具与聚合语义对齐，不是断言放宽。
        jdbc.update("INSERT INTO errand_order (id, tenant_id, order_no, requester_id, rider_id, campus_id,"
                + " required_rider_tier, distance_meters, service_window_start, service_window_end,"
                + " service_type, fee_minor, paid_minor, payer_account_id, holding_account_id, currency,"
                + " rider_income_minor, platform_fee_minor, pickup_point,"
                + " deliver_to_point, order_state, payment_state, settlement_state, accepted_at, version,"
                + " created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, 1, 800, ?, ?, 'DELIVERY', 1200, 1200, ?, ?, 'CNY', 1000, 200, 'A1',"
                + " 'B2', ?, 'PAID', 'NOT_SETTLED', ?, 1, ?, ?)",
                bytes(id), tenantId, tag, bytes(publisher), bytes(rider), bytes(PublicId.random()),
                utc(now.plusSeconds(60)), utc(now.plusSeconds(3600)),
                bytes(PublicId.random()), bytes(PublicId.random()),
                acceptedAt == null ? "CREATED" : "PAID",
                acceptedAt == null ? null : utc(acceptedAt), utc(now), utc(now));
        return id.value();
    }

    /**
     * DATETIME(6) 列存 UTC 挂钟时间，与适配器 {@code CommerceValues#utc} 同一口径
     * （java.sql.Timestamp 会被驱动按 JVM 默认时区再换算一次——东八度机器上假绿的来源，见既有 IT 注释）。
     */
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
