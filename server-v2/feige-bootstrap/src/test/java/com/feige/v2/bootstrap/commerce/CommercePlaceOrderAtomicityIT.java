package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.util.Set;

import org.jooq.SQLDialect;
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

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.config.CommerceConfiguration;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * 真库回滚用例（§16.4：每批事务边界必须带真库回滚证据）。
 *
 * <p>场景：{@code placeOrder} 的链路是"幂等占有 → 订单落库 → 审计 → 库存预占"。库存行缺失时
 * 预占返回空，用例按设计抛 {@code QUOTA_EXCEEDED}——关键断言不在异常本身，而在异常抛出后
 * <b>本轮已写入的订单行、审计行、幂等占有行必须一格不剩</b>：接 UnitOfWork 之前，订单与审计
 * 已经各自提交，抛异常留下的是"孤儿订单 + 被占死的幂等键"；接上之后，回滚把本轮抹平，
 * 同一把幂等键可以安全重试。
 *
 * <p>对照组：发布（真实 {@code publish} 链路，自带库存行）→ 下单全部落库 → 单件售罄——
 * 证明断言查的表与键是真实参与写入的，不是"本来就查不到"；发布→库存→下单的闭环也由此在真库上成立。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("commerce 下单事务原子性（真库回滚）")
class CommercePlaceOrderAtomicityIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9701L;
    private static final byte[] CIPHER_KEY = "feige-commerce-it-aes-key-012345".getBytes();  // 32 字节

    private static JdbcTemplate jdbc;
    private static TradeApplicationService trades;
    private static com.feige.v2.commerce.application.SecondhandListingApplicationService listings;

    @BeforeAll
    static void wireAgainstRealDatabase() {
        DriverManagerDataSource flywaySource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(flywaySource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(flywaySource);
        // 与生产同构：池化 + READ COMMITTED + ThreadLocalTransactionProvider（money IT 同款三件套）。
        // 发号器的 LAST_INSERT_ID 是会话级：事务边界内全部语句共享同一条连接才拿得到序号。
        javax.sql.DataSource dataSource = V2TestSchemas.pooledDataSource(MYSQL);
        org.jooq.impl.DefaultConfiguration jooqConfiguration = new org.jooq.impl.DefaultConfiguration();
        jooqConfiguration.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(dataSource));
        jooqConfiguration.setTransactionProvider(new org.jooq.impl.ThreadLocalTransactionProvider(
                jooqConfiguration.connectionProvider()));
        jooqConfiguration.set(SQLDialect.MYSQL);
        var dsl = DSL.using(jooqConfiguration);
        TimeProvider time = TimeProvider.system();
        var cipher = new AesGcmCipher(CIPHER_KEY);
        var unitOfWork = new JooqUnitOfWork(dsl);
        var configuration = CommerceConfiguration.productionDefaults(PublicId.random());
        var services = configuration.compose(V4CommercePortBundles.full(dsl, cipher, time, event -> {
        }), unitOfWork);
        trades = services.trades();
        listings = services.listings();
    }

    private ActiveTenant actor(PublicId actorId) {
        return new ActiveTenant(actorId, TENANT, TENANT, com.feige.v2.contracts.tenant.ActorRole.STUDENT,
                1L, Set.of());
    }

    @Test
    @DisplayName("库存不足：QUOTA_EXCEEDED 抛出后，订单/审计/幂等占有全部回滚，同键可安全重试")
    void failedPlaceOrderLeavesZeroRows() {
        PublicId buyer = PublicId.random();
        PublicId listingId = PublicId.random();
        String idempotencyKeyValue = "it-rollback-" + listingId.value().substring(0, 8);

        assertThatThrownBy(() -> trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(
                        TENANT, listingId, PublicId.random(), buyer, "测试商品", Money.ofCnyMinor(2_500L), 1,
                        "trace-it", null, null), actor(buyer), IdempotencyKey.of(idempotencyKeyValue)))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.QUOTA_EXCEEDED);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order", Integer.class))
                .as("孤儿订单必须随事务回滚消失").isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM commerce_command_claim", Integer.class))
                .as("幂等占有必须回滚：同键可以安全重试，而不是永久 IDEMPOTENT_REPLAY").isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trade_order_move", Integer.class))
                .as("审计与业务写同事务，必须一起消失").isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_listing_reservation", Integer.class))
                .isZero();
    }

    @Test
    @DisplayName("对照组：发布落库存行 → 下单全部落库 → 单件售罄（发布→下单真库闭环，不再手工种行）")
    void successfulPlaceOrderPersistsEverything() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        Money price = Money.ofCnyMinor(1_000L);

        // 发布即落库存行（available=1，发布链路自身职责），不再手工 INSERT 遮蔽这一步。
        var published = listings.publish(actor(seller),
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing(
                        TENANT, "真库发布闭环商品", "发布→下单→售罄全程走真实链路",
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel.GOOD,
                        price, null, java.util.List.of(),
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy.DM_ONLY, false, null, null, null),
                IdempotencyKey.of("it-publish-" + seller.value().substring(0, 8)));
        PublicId listingId = published.listingId();
        assertThat(jdbc.queryForObject(
                "SELECT available FROM secondhand_listing_stock WHERE listing_id = UNHEX(REPLACE(?, '-', ''))",
                Integer.class, listingId.value())).as("发布后立即可售").isEqualTo(1);

        var placed = trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(
                        TENANT, listingId, seller, buyer, published.title(), price, 1, "trace-it", null, null),
                actor(buyer), IdempotencyKey.of("it-success-" + listingId.value().substring(0, 8)));

        assertThat(placed.orderState().name()).isEqualTo("RESERVED");
        Integer orderRows = jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order", Integer.class);
        assertThat(orderRows).as("成功路径：订单真实落库").isEqualTo(1);
        Integer claimRows = jdbc.queryForObject("SELECT COUNT(*) FROM commerce_command_claim", Integer.class);
        // 发布 + 下单各占一行幂等占有，成功路径都保留（重放按 scoped_key 返回首次结果，
        // 由 SecondhandListingLifecycleTest/TradeApplicationService 单测覆盖重放分支）
        assertThat(claimRows).as("成功路径：发布与下单的幂等占有各自保留").isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT available FROM secondhand_listing_stock WHERE listing_id = UNHEX(REPLACE(?, '-', ''))",
                Integer.class, listingId.value())).as("预占扣减真实发生：单件归零").isZero();

        // 单件模型：库存归零后第二个买家必须 QUOTA_EXCEEDED——真库售罄路径。
        PublicId lateBuyer = PublicId.random();
        assertThatThrownBy(() -> trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(
                        TENANT, listingId, seller, lateBuyer, published.title(), price, 1, "trace-it", null, null),
                actor(lateBuyer), IdempotencyKey.of("it-soldout-" + listingId.value().substring(0, 8))))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.QUOTA_EXCEEDED);
    }
}
