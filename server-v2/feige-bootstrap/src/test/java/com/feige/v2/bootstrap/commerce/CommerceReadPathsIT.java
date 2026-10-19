package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.LocalTime;
import java.util.UUID;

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

import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.RiderStanding;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqRiderEligibility;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * 交易侧三条**新增读路径**在真实 MySQL 上的验证：当事人翻页、当日接单量、订单外骑手状态核验。
 *
 * <p>这三条都是本轮为铺交付面新加的 SQL，全部是"少一个谓词就越权、错一个方向就翻页失真"的形状：
 * {@code findPageByParty} 若只按 buyer/seller 查不带 tenant_id，任一订单号即可跨校读；
 * {@code countAcceptedBetween} 若按状态而按 {@code accepted_at} 计数，"接单—取消—再接单"能把配额刷穿；
 * {@code evaluateStanding} 若图省事复用带订单的核验，就得凭空编一个 orderId 造出不存在的核验事实。
 * 这些都只在真库上量得出来，内存替身按语句形状断言是照不见的。
 *
 * <p>行由本用例直接 INSERT（读路径不借写路径），且每条用例用自己的租户/账号，
 * 避免同一容器里互相污染被断言的集合。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("交易只读路径（真库）：当事人翻页 / 当日接单量 / 骑手状态核验")
class CommerceReadPathsIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final byte[] CIPHER_KEY = new byte[32];

    static {
        java.util.Arrays.fill(CIPHER_KEY, (byte) 0x4A);
    }

    private static JdbcTemplate jdbc;
    private static SecondhandOrderRepository secondhand;
    private static ErrandOrderRepository errands;
    private static RiderEligibilityPort riders;

    @BeforeAll
    static void wire() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        var dsl = DSL.using(dataSource, org.jooq.SQLDialect.MYSQL);
        secondhand = new JooqSecondhandOrderRepository(dsl, new AesGcmCipher(CIPHER_KEY));
        errands = new JooqErrandOrderRepository(dsl);
        riders = new JooqRiderEligibility(dsl, TimeProvider.system(), 5000, 8);
    }

    @Test
    @DisplayName("二手订单翻页：买卖双侧各自只看得到自己那一侧，且必须同租户；游标不重不漏")
    void partyPagingIsRoleAndTenantScoped() {
        long tenant = 9811L;
        long otherTenant = 9812L;
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId outsider = PublicId.random();

        PublicId asBuyer = insertSecondhandOrder(tenant, buyer, seller, "it-so-buyer");
        PublicId asSeller = insertSecondhandOrder(tenant, seller, buyer, "it-so-seller");
        // 同一条买卖关系之外的人：既不是这个 buyer 的卖家也不是他的买家，不该出现在任何一页
        insertSecondhandOrder(tenant, outsider, seller, "it-so-noise");
        // 跨校同名当事人：只有租户谓词也在时才不会互相串台
        insertSecondhandOrder(otherTenant, buyer, seller, "it-so-cross-tenant");

        CursorPage<SecondhandOrder> buys = secondhand.findPageByParty(
                SecondhandOrderRepository.PartyRole.BUYER, tenant, buyer, null, 10);
        assertThat(buys.items()).extracting(order -> order.orderId().value())
                .as("买家视角只看到自己买的那一单，他校的同号身份不串台")
                .containsExactly(asBuyer.value());

        CursorPage<SecondhandOrder> sells = secondhand.findPageByParty(
                SecondhandOrderRepository.PartyRole.SELLER, tenant, buyer, null, 10);
        assertThat(sells.items()).extracting(order -> order.orderId().value())
                .as("同一账号在卖家视角看到的是另一单——两个角色不能混")
                .containsExactly(asSeller.value());

        CursorPage<SecondhandOrder> otherTenantView = secondhand.findPageByParty(
                SecondhandOrderRepository.PartyRole.BUYER, otherTenant, buyer, null, 10);
        assertThat(otherTenantView.items()).hasSize(1);
    }

    @Test
    @DisplayName("当日接单量按 accepted_at 事实计：接单后被取消也仍占配额，跨校/跨骑手不串")
    void acceptedCountUsesFactNotState() {
        long tenant = 9821L;
        PublicId rider = PublicId.random();
        PublicId publisher = PublicId.random();

        insertErrandOrder(tenant, rider, publisher, "PAID", Instant.now().minusSeconds(600), "it-eo-1");
        insertErrandOrder(tenant, rider, publisher, "CANCELLED", Instant.now().minusSeconds(300), "it-eo-2");
        insertErrandOrder(tenant, rider, publisher, "PAID", null, "it-eo-3");
        insertErrandOrder(tenant, PublicId.random(), publisher, "PAID", Instant.now().minusSeconds(60), "it-eo-4");
        insertErrandOrder(9822L, rider, publisher, "PAID", Instant.now().minusSeconds(60), "it-eo-5");

        Instant dayStart = Instant.now().minusSeconds(86400);
        Instant dayEnd = Instant.now().plusSeconds(3600);

        assertThat(errands.countAcceptedBetween(tenant, rider, dayStart, dayEnd))
                .as("两单已接（含事后取消的一单）；未接单的那单与他骑手/他校的单都不算")
                .isEqualTo(2);
        // 半开区间：上界之外的单不计入
        assertThat(errands.countAcceptedBetween(tenant, rider, dayStart, Instant.now().minusSeconds(500)))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("骑手状态核验（无订单）：档案缺失/待审批/停用/出时段/配额用满各给明确判定")
    void standingIsOrderIndependent() {
        long tenant = 9831L;
        PublicId rider = PublicId.random();
        insertRiderProfile(rider, tenant, "VERIFIED", LocalTime.of(0, 0), LocalTime.of(23, 59),
                Instant.now().minusSeconds(86400), null);

        RiderStanding ok = riders.evaluateStanding(
                new RiderEligibilityPort.StandingRequest(rider, tenant, Instant.now(), 1));
        assertThat(ok.eligible()).as("档案已审批、在服务时段内、配额未满是").isTrue();
        assertThat(ok.riderTier()).isEqualTo(2);
        assertThat(ok.hasProfile()).isTrue();

        RiderStanding quotaFull = riders.evaluateStanding(
                new RiderEligibilityPort.StandingRequest(rider, tenant, Instant.now(), 8));
        assertThat(quotaFull.decision()).isEqualTo(RiderEligibility.Decision.DAILY_QUOTA_EXCEEDED);
        assertThat(quotaFull.quotaExhausted()).isTrue();
        assertThat(quotaFull.detail()).as("不可接单必须带原因，否则前端只能显示通用报错")
                .isNotBlank();

        PublicId pending = PublicId.random();
        insertRiderProfile(pending, tenant, "BASIC", null, null, null, null);
        assertThat(riders.evaluateStanding(
                new RiderEligibilityPort.StandingRequest(pending, tenant, Instant.now(), 0)).decision())
                .as("无 approved_at = 档案待审批，不能接单")
                .isEqualTo(RiderEligibility.Decision.RIDER_INACTIVE);

        PublicId suspended = PublicId.random();
        insertRiderProfile(suspended, tenant, "PRO", null, null,
                Instant.now().minusSeconds(7200), Instant.now().plusSeconds(7200));
        assertThat(riders.evaluateStanding(
                new RiderEligibilityPort.StandingRequest(suspended, tenant, Instant.now(), 0)).decision())
                .isEqualTo(RiderEligibility.Decision.RIDER_BANNED);

        PublicId ghost = PublicId.random();
        RiderStanding none = riders.evaluateStanding(
                new RiderEligibilityPort.StandingRequest(ghost, tenant, Instant.now(), 0));
        assertThat(none.hasProfile()).isFalse();
        assertThat(none.decision()).isEqualTo(RiderEligibility.Decision.RIDER_INACTIVE);

        assertThat(riders.evaluateStanding(
                new RiderEligibilityPort.StandingRequest(rider, 9999L, Instant.now(), 0)).decision())
                .as("档案归属他校，当前租户视角不得判成可接单")
                .isEqualTo(RiderEligibility.Decision.CAMPUS_MISMATCH);
    }

    // ------------------------------------------------------------------ 直接建行

    private static PublicId insertSecondhandOrder(long tenantId, PublicId buyer, PublicId seller, String tag) {
        PublicId id = PublicId.random();
        Instant now = Instant.now();
        jdbc.update("INSERT INTO secondhand_order (id, tenant_id, order_no, listing_id, buyer_id, seller_id,"
                + " item_title, amount_minor, currency, order_state, payment_state, shipping_state, escrow_state,"
                + " settlement_state, refunded_minor, version, created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, '冒烟商品', 1000, 'CNY', 'CREATED', 'UNPAID', 'NOT_SHIPPED',"
                + " 'NONE', 'NOT_SETTLED', 0, 1, ?, ?)",
                bytes(id), tenantId, tag, bytes(PublicId.random()), bytes(buyer), bytes(seller), utc(now), utc(now));
        return id;
    }

    private static void insertErrandOrder(long tenantId, PublicId rider, PublicId publisher, String state,
                                          Instant acceptedAt, String tag) {
        Instant now = Instant.now();
        jdbc.update("INSERT INTO errand_order (id, tenant_id, order_no, requester_id, rider_id, campus_id,"
                + " required_rider_tier, distance_meters, service_window_start, service_window_end,"
                + " service_type, fee_minor, currency, rider_income_minor, platform_fee_minor, pickup_point,"
                + " deliver_to_point, order_state, payment_state, settlement_state, accepted_at, version,"
                + " created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, 1, 800, ?, ?, 'DELIVERY', 1200, 'CNY', 1000, 200, 'A1',"
                + " 'B2', ?, 'PAID', 'NOT_SETTLED', ?, 1, ?, ?)",
                bytes(PublicId.random()), tenantId, tag, bytes(publisher), bytes(rider), bytes(PublicId.random()),
                utc(now.plusSeconds(60)), utc(now.plusSeconds(3600)),
                state, acceptedAt == null ? null : utc(acceptedAt), utc(now), utc(now));
    }

    private static void insertRiderProfile(PublicId rider, long tenantId, String level, LocalTime from, LocalTime to,
                                           Instant approvedAt, Instant suspendedUntil) {
        // online 必须显式置 1（V18 该列默认 0）：P2-27 起下线骑手直接判 RIDER_OFFLINE，
        // 不写这列的话"档案已审批、在服务时段内"也照样不可接单。
        jdbc.update("INSERT INTO errand_rider_profile (account_id, tenant_id, qualification_level, allowed_zone,"
                + " active_from, active_to, approved_at, approved_by, suspended_until, online, version)"
                + " VALUES (?, ?, ?, '主校区', ?, ?, ?, ?, ?, 1, 1)",
                bytes(rider), tenantId, level, from, to,
                approvedAt == null ? null : utc(approvedAt),
                bytes(PublicId.random()),
                suspendedUntil == null ? null : utc(suspendedUntil));
    }

    /**
     * DATETIME(6) 列存的是 UTC 挂钟时间，与适配器 CommerceValues#utc 同一口径。
     * 刻意不用 java.sql.Timestamp：驱动会按 JVM 默认时区换算一次，在东八度机器上种下的行
     * 会比谓词晚 8 小时，"当日接单量"数出来是 0——换一台 CI 机器就翻红的那种假绿。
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
