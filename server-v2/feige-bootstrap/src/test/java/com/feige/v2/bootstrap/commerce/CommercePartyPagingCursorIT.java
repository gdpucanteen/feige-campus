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
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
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
 *       必须在边界行上钉死——半开写成了闭区间，跨日边界就会重复计入配额；</li>
 *   <li>V21 补的 {@code paid_at} 列：它同时是"无人接单超时扫描"的谓词列与聚合时间线的还原列，
 *       见 {@link #paidAtColumnDrivesTimeoutScanAndTimeline}。</li>
 * </ul>
 *
 * <p>行由本用例直接 INSERT（读路径不借写路径），每条用例占一段自己的租户号互不污染；
 * 唯一的例外是超时扫描——它按设计就是全表面扫描（{@code dueTimeouts} 没有租户入参），
 * 因此那条用例把"他校行照常入选、但必须自带租户身份"当成断言而不是干扰。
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
    @DisplayName("跑腿单当事人翻页：角色决定谓词列、他校同身份不串台；游标升序推进不重不漏、越界游标空页")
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
    @DisplayName("跑腿本人订单 state 筛选落到真实 MySQL 谓词，未筛选时仍返回全部状态")
    void errandPartyPagingFiltersByState() {
        long tenant = 9413L;
        PublicId publisher = PublicId.random();
        PublicId rider = PublicId.random();
        String paidOrder = insertErrandOrder(tenant, publisher, rider, "it-ep-state-paid");
        String acceptedOrder = insertErrandOrder(tenant, publisher, rider, "it-ep-state-accepted");
        jdbc.update("UPDATE errand_order SET order_state = 'ACCEPTED' WHERE order_no = ?",
                "it-ep-state-accepted");

        CursorPage<ErrandOrder> unfiltered = errands.findPageByParty(
                ErrandOrderRepository.PartyRole.PUBLISHER, tenant, publisher, null, 10);
        CursorPage<ErrandOrder> paidOnly = errands.findPageByParty(
                ErrandOrderRepository.PartyRole.PUBLISHER, tenant, publisher, null, 10,
                ErrandOrderState.PAID);

        assertThat(unfiltered.items()).extracting(order -> order.orderId().value())
                .containsExactlyInAnyOrder(paidOrder, acceptedOrder);
        assertThat(paidOnly.items()).extracting(order -> order.orderId().value())
                .containsExactly(paidOrder);
        assertThat(paidOnly.items()).allMatch(order -> order.orderState() == ErrandOrderState.PAID);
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

    /**
     * V21 补的 {@code paid_at} 列在真库上的两条出口：
     * <ul>
     *   <li>{@code findAcceptanceOverdue}（超时未接单扫描）——它的谓词就是这一列（加本单快照的接单窗口），
     *       列不存在时整个适配器 1054，列在但语义错则"已付款但没人接单"的收敛任务空转；</li>
     *   <li>读路径的时间线还原：DATETIME(6) 往返必须回到同一微秒，且 UTC 挂钟口径不能被驱动
     *       按 JVM 默认时区再换算一次（§13.4.2 那类"本机绿、UTC 机器红"的源头）。</li>
     * </ul>
     */
    @Test
    @DisplayName("跑腿单 paid_at 真库往返：超时扫描按含头边界命中、paid_at 缺失与已接单都不进、跨校行自带租户；时间线还原到微秒")
    void paidAtColumnDrivesTimeoutScanAndTimeline() {
        long tenant = 9441L;
        long otherTenant = 9442L;
        PublicId publisher = PublicId.random();
        // 截到微秒：DATETIME(6) 的比较与存储粒度就是微秒，纳秒尾数会让边界行落进"差一截"的假象。
        Instant cutoff = Instant.now().truncatedTo(ChronoUnit.MICROS);

        PublicId atCutoff = insertAwaitingRider(tenant, publisher, "it-pa-at", cutoff);
        PublicId inside = insertAwaitingRider(tenant, publisher, "it-pa-inside", cutoff.minusNanos(1_000));
        insertAwaitingRider(tenant, publisher, "it-pa-after", cutoff.plusNanos(1_000));
        insertAwaitingRider(tenant, publisher, "it-pa-null-paidat", null);
        // 已接单的行不在扫描范围：有人接了就由接单方的时限管，不再占用"无人接单"的收敛窗口。
        insertErrandOrderAt(tenant, publisher, PublicId.random(), "it-pa-taken", cutoff.minusSeconds(30),
                cutoff.minusSeconds(60));
        PublicId crossTenant = insertAwaitingRider(otherTenant, publisher, "it-pa-other-tenant",
                cutoff.minusSeconds(5));

        // 造数行不写接单窗口快照，取 V147 的列缺省 120 分钟：扫描时刻 = cutoff + 窗口 ⇔ paid_at <= cutoff，
        // 含头边界与改造前逐字一致——顺带证明存量行（迁移前落库、无快照值）读到的是上线前的 2 小时口径。
        Instant scanAt = cutoff.plus(120, ChronoUnit.MINUTES);
        List<ErrandOrder> scanned = new ArrayList<>();
        String cursor = null;
        for (int page = 0; page < 20; page++) {
            CursorPage<ErrandOrder> current = errands.findAcceptanceOverdue(scanAt, cursor, 2);
            scanned.addAll(current.items());
            if (!current.hasMore()) {
                break;
            }
            cursor = current.nextCursor();
        }
        assertThat(scanned).extracting(order -> order.orderId().value())
                .as("含头（paid_at <= cutoff）三单；晚一头与 paid_at 为 NULL 的不进，已接单的不进")
                .containsExactlyInAnyOrder(atCutoff.value(), inside.value(), crossTenant.value());

        // 这条扫描是全校的（ErrandApplicationService#dueTimeouts 无租户入参），租户必须随行携带，
        // 否则 applyTimeout 的 load(task.tenantId(), …) 会把别校的单据拿到本校上下文里处理。
        assertThat(scanned).extracting(ErrandOrder::tenantId)
                .as("跨校行照常入选，但必须自带租户身份供收敛任务落点")
                .contains(tenant, otherTenant);

        ErrandOrder restored = errands.findById(atCutoff).orElseThrow();
        assertThat(restored.paidAt()).as("DATETIME(6) 往返到微秒，且不被驱动按本地时区再换算一次")
                .isEqualTo(cutoff);
        assertThat(restored.orderState()).isEqualTo(ErrandOrderState.PAID);
        assertThat(restored.riderId()).as("扫描条件要求无骑手").isNull();
        assertThat(restored.riderEarning()).as("未固化收益读回应是 null 而不是 0 元事实（V25 的语义）")
                .isNull();
        assertThat(restored.policy().acceptWindowMinutes()).as("V147 快照列缺省 = 上线前的 2 小时口径")
                .isEqualTo(120);
        assertThat(restored.acceptanceDeadline()).isEqualTo(cutoff.plus(120, ChronoUnit.MINUTES));

        // 同一列也在当事人翻页的投影里：列表页要显示"何时付的款"，读不出就是交付面缺字段。
        assertThat(errands.findPageByParty(ErrandOrderRepository.PartyRole.PUBLISHER, tenant, publisher, null, 10)
                .items()).filteredOn(order -> atCutoff.equals(order.orderId()))
                .extracting(ErrandOrder::paidAt).containsExactly(cutoff);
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

    /**
     * "已付款、还没人接单"的跑腿行：超时扫描 {@code findAcceptanceOverdue} 的谓词三件套
     * （order_state=PAID + rider_id IS NULL + paid_at 非空且 paid_at + 接单窗口不晚于扫描时刻）在这里逐维度取反。
     *
     * <p>{@code rider_income_minor} 绑 NULL 而非 0：V25 之前该列 NOT NULL DEFAULT 0，
     * 读路径会把 0 折成一笔已固化的骑手收益，聚合不变量当场拒绝非完成态行——
     * 这条造数路径本身就在证明迁移前后语义的差别。
     *
     * @param paidAt 付款事实时刻；null 造出"状态已是 PAID、但 paid_at 列没有值"的行——
     *               这正是 V21 补列之前历史行的形状。扫描必须按事实列放行而不是按状态放行，
     *               否则会把"付款时刻无从考证"的单当成早就该收敛的单。
     */
    private static PublicId insertAwaitingRider(long tenantId, PublicId publisher, String tag, Instant paidAt) {
        PublicId id = PublicId.random();
        Instant now = Instant.now();
        jdbc.update("INSERT INTO errand_order (id, tenant_id, order_no, requester_id, rider_id, campus_id,"
                + " required_rider_tier, distance_meters, service_window_start, service_window_end,"
                + " service_type, fee_minor, paid_minor, payer_account_id, holding_account_id, currency,"
                + " rider_income_minor, platform_fee_minor, pickup_point, deliver_to_point,"
                + " order_state, payment_state, settlement_state, paid_at, version, created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, NULL, ?, 1, 800, ?, ?, 'DELIVERY', 1200, 1200, ?, ?, 'CNY', NULL, 200,"
                + " 'A1', 'B2', 'PAID', 'PAID', 'NOT_SETTLED', ?, 1, ?, ?)",
                bytes(id), tenantId, tag, bytes(publisher), bytes(PublicId.random()),
                utc(now.plusSeconds(60)), utc(now.plusSeconds(3600)),
                bytes(PublicId.random()), bytes(PublicId.random()),
                paidAt == null ? null : utc(paidAt), utc(now), utc(now));
        return id;
    }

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
        return insertErrandOrderAt(tenantId, publisher, rider, tag, acceptedAt, null);
    }

    /**
     * @param paidAt 付款事实时刻；null 表示这一单还没付过钱（列可空，NULL 即真值）
     */
    private static String insertErrandOrderAt(long tenantId, PublicId publisher, PublicId rider, String tag,
                                              Instant acceptedAt, Instant paidAt) {
        PublicId id = PublicId.random();
        Instant now = Instant.now();
        // 夹具携带资金事实（paid_minor + 双方账户）：行是 payment_state='PAID' 的已捕获资金态，
        // 聚合重构不变量（ErrandOrder.checkInvariants）要求实付为正且付款/持有账户齐备，
        // 缺了会在仓储读路径 map() 时被拒——这是夹具与聚合语义对齐，不是断言放宽。
        // rider_income_minor 绑定 NULL：这几行都不是 COMPLETED，而聚合的契约是
        // "收益已固化 ⇒ 必须 COMPLETED"（V25 之前该列 NOT NULL DEFAULT 0，0 会被 minor() 折成
        // 一笔真实收益，读路径当场抛"只有完成订单可以固化骑手收益"——本用例此前挂起在这个约束上）。
        jdbc.update("INSERT INTO errand_order (id, tenant_id, order_no, requester_id, rider_id, campus_id,"
                + " required_rider_tier, distance_meters, service_window_start, service_window_end,"
                + " service_type, fee_minor, paid_minor, payer_account_id, holding_account_id, currency,"
                + " rider_income_minor, platform_fee_minor, pickup_point,"
                + " deliver_to_point, order_state, payment_state, settlement_state, paid_at, accepted_at, version,"
                + " created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, 1, 800, ?, ?, 'DELIVERY', 1200, 1200, ?, ?, 'CNY', NULL, 200, 'A1',"
                + " 'B2', ?, 'PAID', 'NOT_SETTLED', ?, ?, 1, ?, ?)",
                bytes(id), tenantId, tag, bytes(publisher), bytes(rider), bytes(PublicId.random()),
                utc(now.plusSeconds(60)), utc(now.plusSeconds(3600)),
                bytes(PublicId.random()), bytes(PublicId.random()),
                acceptedAt == null ? "CREATED" : "PAID",
                paidAt == null ? null : utc(paidAt),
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
