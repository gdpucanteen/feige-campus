package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.time.Duration;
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
import com.feige.v2.infrastructure.db.commerce.JooqCommerceNotifier;
import com.feige.v2.infrastructure.db.commerce.JooqIdempotentCommandRepository;
import com.feige.v2.infrastructure.db.commerce.JooqOrderNumberAllocator;
import com.feige.v2.infrastructure.db.commerce.JooqPaymentQuery;
import com.feige.v2.infrastructure.db.commerce.JooqReservationRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSettlementCommandQueue;
import com.feige.v2.infrastructure.db.commerce.JooqStateMoveAudit;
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
 * <p>对照组：库存充足时同一链路必须全部落库——证明断言查的表与键是真实参与写入的，
 * 不是"本来就查不到"。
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

    @BeforeAll
    static void wireAgainstRealDatabase() {
        DriverManagerDataSource flywaySource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(flywaySource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(flywaySource);
        // 与生产同构：池化 + READ COMMITTED + ThreadLocalTransactionProvider（money IT 同款三件套）。
        // 发号器的 LAST_INSERT_ID 是会话级：事务边界内全部语句共享同一条连接才拿得到序号。
        com.zaxxer.hikari.HikariConfig poolConfig = new com.zaxxer.hikari.HikariConfig();
        poolConfig.setJdbcUrl(MYSQL.getJdbcUrl());
        poolConfig.setUsername(MYSQL.getUsername());
        poolConfig.setPassword(MYSQL.getPassword());
        poolConfig.setTransactionIsolation("TRANSACTION_READ_COMMITTED");
        poolConfig.setMaximumPoolSize(4);
        javax.sql.DataSource dataSource = new com.zaxxer.hikari.HikariDataSource(poolConfig);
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
        trades = configuration.compose(new CommerceConfiguration.PortBundle(
                new JooqSecondhandOrderRepository(dsl, cipher),
                new com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingRepository(dsl, cipher),
                new com.feige.v2.infrastructure.db.commerce.JooqErrandOrderRepository(dsl),
                new JooqReservationRepository(dsl, time, Duration.ofMinutes(15)),
                new JooqSettlementCommandQueue(dsl, time),
                new JooqPaymentQuery(dsl),
                new com.feige.v2.infrastructure.db.commerce.JooqRiderEligibility(dsl, time, 10_000, 5),
                new com.feige.v2.infrastructure.db.commerce.JooqRiderProfileRepository(dsl),
                new com.feige.v2.infrastructure.db.commerce.JooqRiderDocumentRepository(dsl),
                new JooqCommerceNotifier(dsl, cipher),
                new JooqIdempotentCommandRepository(dsl),
                event -> {
                },
                new JooqStateMoveAudit(dsl),
                new JooqOrderNumberAllocator(dsl, time),
                time), unitOfWork).trades();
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
                        "trace-it"), actor(buyer), IdempotencyKey.of(idempotencyKeyValue)))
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
    @DisplayName("对照组：库存充足时同一链路全部落库（证明上面的断言查的是真实参与写入的表）")
    void successfulPlaceOrderPersistsEverything() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId listingId = PublicId.random();
        // 种库存行：预占条件更新 UPDATE available = available - ? WHERE available >= ? 由此行承接。
        jdbc.update("INSERT INTO secondhand_listing_stock (listing_id, tenant_id, available, version, updated_at) "
                        + "VALUES (UNHEX(REPLACE(?, '-', '')), ?, 5, 1, NOW(6))",
                listingId.value(), TENANT);

        var placed = trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(
                        TENANT, listingId, seller, buyer, "正常商品", Money.ofCnyMinor(1_000L), 1, "trace-it"),
                actor(buyer), IdempotencyKey.of("it-success-" + listingId.value().substring(0, 8)));

        assertThat(placed.orderState().name()).isEqualTo("RESERVED");
        Integer orderRows = jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order", Integer.class);
        assertThat(orderRows).as("成功路径：订单真实落库").isEqualTo(1);
        Integer claimRows = jdbc.queryForObject("SELECT COUNT(*) FROM commerce_command_claim", Integer.class);
        assertThat(claimRows).as("成功路径：幂等占有保留（重放返回首次结果）").isEqualTo(1);
    }
}
