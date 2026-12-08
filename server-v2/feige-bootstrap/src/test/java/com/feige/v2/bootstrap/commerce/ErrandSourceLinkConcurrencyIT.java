package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import javax.sql.DataSource;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.config.CommerceConfiguration;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.ErrandCloseKind;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.TradeEscrowState;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.port.DomainEventPublisher;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.commerce.JooqErrandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingErrandBearerRepository;
import com.feige.v2.infrastructure.db.money.JooqCallbackInboxRepository;
import com.feige.v2.infrastructure.db.money.JooqCompensationCaseRepository;
import com.feige.v2.infrastructure.db.money.JooqIdempotentCommandRepository;
import com.feige.v2.infrastructure.db.money.JooqLedgerRepository;
import com.feige.v2.infrastructure.db.money.JooqMoneyAuditTrail;
import com.feige.v2.infrastructure.db.money.JooqMoneyDurableJobRepository;
import com.feige.v2.infrastructure.db.money.JooqPaymentOrderRepository;
import com.feige.v2.infrastructure.db.money.JooqSettlementRepository;
import com.feige.v2.infrastructure.db.money.JooqWalletRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.MoneyIdGenerator;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.config.MerchantRouting;
import com.feige.v2.money.config.MoneyPolicy;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.testutil.V2TestSchemas;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Verifies that source-order de-duplication is atomic under concurrent real-MySQL placement. */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("跑腿与二手来源单并发：同一来源只允许一张在途跑腿单")
class ErrandSourceLinkConcurrencyIT {

    private static final long TENANT = 9511L;
    private static final String MERCHANT = "156009511";
    private static final Money PRICE = Money.ofCnyMinor(10_000L);
    private static final byte[] CIPHER_KEY = "source-race-it-cipher-key-123456".getBytes();
    private static final byte[] CURSOR_SECRET = "source-race-it-cursor-secret-123".getBytes();
    private static final ErrandFulfillmentPolicy ERRAND_POLICY = new ErrandFulfillmentPolicy(1,
            ErrandEvidencePolicy.disabled(), ErrandEvidencePolicy.disabled(), 30, 48, 5, 180, 7, false);

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql()
            .withCommand("--log-bin-trust-function-creators=1")
            .withLabel("feige.owner", "campus-errand-s2-source-link-concurrency");

    private static JdbcTemplate jdbc;
    private static org.jooq.DSLContext dsl;
    private static MoneyIdGenerator ids;
    private static JooqLedgerRepository ledgers;
    private static PaymentApplicationService payments;
    private static TradeApplicationService trades;
    private static SecondhandListingApplicationService listings;
    private static ErrandApplicationService errands;

    @BeforeAll
    static void wireRealMysqlServices() {
        DriverManagerDataSource migrationSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(migrationSource)).isPositive();
        jdbc = new JdbcTemplate(migrationSource);

        HikariConfig hikari = new HikariConfig();
        hikari.setJdbcUrl(MYSQL.getJdbcUrl());
        hikari.setUsername(MYSQL.getUsername());
        hikari.setPassword(MYSQL.getPassword());
        hikari.setTransactionIsolation("TRANSACTION_READ_COMMITTED");
        hikari.setMaximumPoolSize(16);
        DataSource pooled = new HikariDataSource(hikari);
        var configuration = new org.jooq.impl.DefaultConfiguration();
        configuration.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(pooled));
        configuration.setTransactionProvider(new org.jooq.impl.ThreadLocalTransactionProvider(
                configuration.connectionProvider()));
        configuration.set(SQLDialect.MYSQL);
        dsl = DSL.using(configuration);

        TimeProvider time = TimeProvider.system();
        AesGcmCipher cipher = new AesGcmCipher(CIPHER_KEY);
        JooqUnitOfWork unitOfWork = new JooqUnitOfWork(dsl);
        CursorCodec cursors = new CursorCodec(CURSOR_SECRET, Duration.ofMinutes(30));
        ids = new MoneyIdGenerator(time, new SecureRandom());
        ledgers = new JooqLedgerRepository(dsl, cursors, time);
        var wallets = new JooqWalletRepository(dsl, time);
        var moneyEvents = (com.feige.v2.money.port.DomainEventPublisher) event -> { };
        LedgerApplicationService ledger = new LedgerApplicationService(ledgers, wallets, ids, time,
                MoneyPolicy.defaults(), unitOfWork);
        payments = new PaymentApplicationService(new JooqPaymentOrderRepository(dsl, cursors, time),
                new JooqCallbackInboxRepository(dsl, cipher), new JooqCompensationCaseRepository(dsl, cipher),
                new JooqIdempotentCommandRepository(dsl, cipher, Duration.ofDays(7)), ledger,
                new SourceRaceGateway(), moneyEvents, new JooqMoneyDurableJobRepository(dsl, time),
                new JooqMoneyAuditTrail(dsl, cipher), MoneyPolicy.defaults(),
                MerchantRouting.forWechatFamily(Map.of(MERCHANT, TENANT), Map.of(TENANT, MERCHANT)),
                unitOfWork, time, ids);
        var commerceEvents = (DomainEventPublisher) event -> { };
        var services = CommerceConfiguration.productionDefaults(PublicId.random())
                .compose(V4CommercePortBundles.full(dsl, cipher, time, commerceEvents), unitOfWork);
        trades = services.trades();
        listings = services.listings();
        errands = services.errands();
        jdbc.execute("SET SESSION TRANSACTION ISOLATION LEVEL READ COMMITTED");
    }

    @Test
    @DisplayName("不同幂等键并发创建相同二手来源时最多成功一张")
    void differentIdempotencyKeysCannotCreateTwoActiveErrandsForOneSource() throws Exception {
        PublicId buyerId = PublicId.random();
        PublicId sellerId = PublicId.random();
        ActiveTenant buyer = actor(buyerId);
        ActiveTenant seller = actor(sellerId);
        LedgerAccount buyerWallet = openWallet(buyerId);
        LedgerAccount escrow = ledgers.openAccount(LedgerAccount.openPlatformAccount(ids.next(), TENANT,
                LedgerAccountType.PLATFORM_ESCROW,
                com.feige.v2.money.domain.ledger.AccountNature.LIABILITY, "CNY"));
        ledgers.openAccount(LedgerAccount.openPlatformAccount(ids.next(), TENANT,
                LedgerAccountType.USER_WALLET, com.feige.v2.money.domain.ledger.AccountNature.ASSET, "CNY"));

        SecondhandListing listing = listings.publish(seller,
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing(
                        TENANT, "来源并发验证商品", "真实二手来源并发验证", SecondhandListing.ConditionLevel.GOOD,
                        PRICE, null, List.of(), SecondhandListing.ContactPolicy.DM_ONLY, false, null, null, null),
                IdempotencyKey.of("s2-source-listing-" + UUID.randomUUID()));
        SecondhandOrder reserved = trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(TENANT,
                        listing.listingId(), sellerId, buyerId, listing.title(), PRICE, 1,
                        "s2-source-place", null, null), buyer,
                IdempotencyKey.of("s2-source-order-" + UUID.randomUUID()));
        PaymentApplicationService.CreatePaymentResult payment = payments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(TENANT, buyerId, buyerWallet.accountId(),
                        escrow.accountId(), MERCHANT, PaymentChannel.WECHAT, PRICE, "SECONDHAND", reserved.orderId(),
                        IdempotencyKey.of("s2-source-payment-" + UUID.randomUUID()), "s2-source-payment"));
        payments.invokeChannelCreate(payment.paymentOrderId());
        PaymentOrder channelOrder = payments.requireOrder(payment.paymentOrderId());
        payments.handleCallback(new PaymentGatewayPort.ChannelCallback(TENANT, channelOrder.orderId(),
                channelOrder.channel(), channelOrder.channelTransactionId(), MERCHANT, channelOrder.amount(),
                PaymentGatewayPort.ChannelPayOutcome.PAID, Instant.now(), "s2-source-notify-" + UUID.randomUUID(),
                "s2-source-digest", "s2-source-payload", "s2-source-valid-signature"));
        SecondhandOrder paid = trades.consumePaymentSucceeded(new TradeApplicationService.PaymentSucceededNotice(
                TENANT, reserved.orderId(), payment.paymentOrderId(), PRICE, "s2-source-paid-" + UUID.randomUUID(),
                "s2-source-paid"));
        assertThat(paid.paymentState().capturesFunds()).isTrue();
        assertThat(paid.escrowState()).isEqualTo(TradeEscrowState.HELD);

        // Seed the tenant/channel sequence row so this test isolates source-order arbitration,
        // not first-use gap-lock behavior of the order-number allocator.
        jdbc.update("INSERT INTO commerce_order_counter (tenant_id, channel, next_value, updated_at) "
                + "VALUES (?, 'ERRAND', 0, UTC_TIMESTAMP(6))", TENANT);

        // Keep all contenders between the active-source SELECT and INSERT long enough to overlap.
        jdbc.execute("""
                CREATE TRIGGER trg_s2_errand_source_insert_delay BEFORE INSERT ON errand_order
                FOR EACH ROW BEGIN
                  IF NEW.source_kind = 'SECONDHAND_ORDER' THEN DO SLEEP(1); END IF;
                END
                """);

        int contenders = 8;
        CountDownLatch ready = new CountDownLatch(contenders);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(contenders)) {
            var futures = IntStream.range(0, contenders).mapToObj(index -> executor.submit(() -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("start latch timed out");
                try {
                    errands.placeOrder(sourceErrand(paid.orderId(), "source-race-" + index), buyer,
                            IdempotencyKey.of("s2-errand-place-" + index + "-" + UUID.randomUUID()));
                    return "CREATED";
                } catch (com.feige.v2.kernel.error.V2Exception conflict) {
                    if (conflict.errorCode() != com.feige.v2.kernel.error.ErrorCode.CONFLICT) throw conflict;
                    return "BLOCKED";
                }
            })).toList();
            assertThat(ready.await(10, TimeUnit.SECONDS)).as("all contenders wait at the gate").isTrue();
            start.countDown();
            List<String> outcomes = new java.util.ArrayList<>();
            for (var future : futures) outcomes.add(future.get(30, TimeUnit.SECONDS));
            assertThat(outcomes).filteredOn("CREATED"::equals).hasSize(1);
            assertThat(outcomes).filteredOn("BLOCKED"::equals).hasSize(contenders - 1);
        }

        Long active = jdbc.queryForObject("""
                SELECT COUNT(*) FROM errand_order
                WHERE tenant_id=? AND source_kind='SECONDHAND_ORDER' AND source_order_id=UUID_TO_BIN(?)
                  AND order_state IN ('UNPAID','PAID','ACCEPTED','PICKED_UP','DELIVERED_AWAITING_CONFIRMATION')
                """, Long.class, TENANT, paid.orderId().value());
        assertThat(active).as("same tenant/source must have one active errand after concurrent placement").isEqualTo(1);
    }

    @Test
    @DisplayName("来源全额退款与跑腿下单竞争时不得留下指向已退款交易的跑腿单")
    void fullRefundWinsAgainstPlacementThatResolvedTheOldPaidSnapshot() throws Exception {
        PublicId buyerId = PublicId.random();
        PublicId sellerId = PublicId.random();
        ActiveTenant buyer = actor(buyerId);
        ActiveTenant seller = actor(sellerId);
        LedgerAccount buyerWallet = openWallet(buyerId);
        LedgerAccount escrow = ledgers.openAccount(LedgerAccount.openPlatformAccount(ids.next(), TENANT,
                LedgerAccountType.PLATFORM_ESCROW,
                com.feige.v2.money.domain.ledger.AccountNature.LIABILITY, "CNY"));
        ledgers.openAccount(LedgerAccount.openPlatformAccount(ids.next(), TENANT,
                LedgerAccountType.USER_WALLET, com.feige.v2.money.domain.ledger.AccountNature.ASSET, "CNY"));
        SecondhandListing listing = listings.publish(seller,
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing(
                        TENANT, "来源退款竞态商品", "真实退款竞态来源商品", SecondhandListing.ConditionLevel.GOOD,
                        PRICE, null, List.of(), SecondhandListing.ContactPolicy.DM_ONLY, false, null, null, null),
                IdempotencyKey.of("s2-refund-listing-" + UUID.randomUUID()));
        SecondhandOrder reserved = trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(TENANT,
                        listing.listingId(), sellerId, buyerId, listing.title(), PRICE, 1,
                        "s2-refund-place", null, null), buyer,
                IdempotencyKey.of("s2-refund-order-" + UUID.randomUUID()));
        PaymentApplicationService.CreatePaymentResult payment = payments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(TENANT, buyerId, buyerWallet.accountId(),
                        escrow.accountId(), MERCHANT, PaymentChannel.WECHAT, PRICE, "SECONDHAND", reserved.orderId(),
                        IdempotencyKey.of("s2-refund-payment-" + UUID.randomUUID()), "s2-refund-payment"));
        payments.invokeChannelCreate(payment.paymentOrderId());
        PaymentOrder channelOrder = payments.requireOrder(payment.paymentOrderId());
        payments.handleCallback(new PaymentGatewayPort.ChannelCallback(TENANT, channelOrder.orderId(),
                channelOrder.channel(), channelOrder.channelTransactionId(), MERCHANT, channelOrder.amount(),
                PaymentGatewayPort.ChannelPayOutcome.PAID, Instant.now(), "s2-refund-notify-" + UUID.randomUUID(),
                "s2-refund-digest", "s2-refund-payload", "s2-refund-valid-signature"));
        SecondhandOrder paid = trades.consumePaymentSucceeded(new TradeApplicationService.PaymentSucceededNotice(
                TENANT, reserved.orderId(), payment.paymentOrderId(), PRICE, "s2-refund-paid-" + UUID.randomUUID(),
                "s2-refund-paid"));
        assertThat(paid.paymentState().capturesFunds()).isTrue();

        PublicId ticket = PublicId.random();
        trades.requestRefund(new TradeApplicationService.RequestRefund(TENANT, paid.orderId(), ticket, PRICE,
                "来源退款竞态验证", null, "s2-refund-race"), buyer);
        trades.approveRefund(new TradeApplicationService.ApproveRefund(TENANT, paid.orderId(), ticket, PRICE,
                null, "同意全额退款", "s2-refund-race"), seller);

        jdbc.execute("CREATE TABLE s2_refund_lock_marker (id INT NOT NULL PRIMARY KEY) ENGINE=MyISAM");
        jdbc.execute("""
                CREATE TRIGGER trg_s2_refund_lock_window BEFORE UPDATE ON secondhand_order
                FOR EACH ROW BEGIN
                  IF NEW.payment_state = 'REFUNDED_FULL' THEN
                    INSERT INTO s2_refund_lock_marker (id) VALUES (1);
                    DO SLEEP(4);
                  END IF;
                END
                """);

        PublicId sourceOrder = paid.orderId();
        try (var executor = Executors.newFixedThreadPool(2)) {
            var refund = executor.submit(() -> trades.confirmRefund(new TradeApplicationService.RefundReceipt(
                    TENANT, sourceOrder, ticket, PRICE, "s2-refund-race-receipt-" + UUID.randomUUID(),
                    "s2-refund-race")));
            long markerDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (System.nanoTime() < markerDeadline
                    && jdbc.queryForObject("SELECT COUNT(*) FROM s2_refund_lock_marker", Long.class) == 0L) {
                Thread.sleep(20);
            }
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM s2_refund_lock_marker", Long.class))
                    .as("refund has acquired the source row and entered its deterministic lock window")
                    .isEqualTo(1L);

            var placement = executor.submit(() -> {
                try {
                    errands.placeOrder(sourceErrand(sourceOrder, "s2-refund-race-placement"), buyer,
                            IdempotencyKey.of("s2-refund-race-errand-" + UUID.randomUUID()));
                    return "CREATED";
                } catch (com.feige.v2.kernel.error.V2Exception rejected) {
                    if (rejected.errorCode() == com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED) {
                        return "BLOCKED_BY_REFUNDED_SOURCE";
                    }
                    throw rejected;
                }
            });
            assertThat(placement.get(15, TimeUnit.SECONDS)).isEqualTo("BLOCKED_BY_REFUNDED_SOURCE");
            assertThat(refund.get(15, TimeUnit.SECONDS).paymentState().fullyRefunded()).isTrue();
        }

        Long active = jdbc.queryForObject("""
                SELECT COUNT(*) FROM errand_order
                WHERE tenant_id=? AND source_kind='SECONDHAND_ORDER' AND source_order_id=UUID_TO_BIN(?)
                  AND order_state IN ('UNPAID','PAID','ACCEPTED','PICKED_UP','DELIVERED_AWAITING_CONFIRMATION')
                """, Long.class, TENANT, sourceOrder.value());
        assertThat(active).as("a full-refunded source must not have an active errand").isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("旧取货取消单被较新未取取消覆盖后，多键并发也不得重开同源配送")
    void historicalPickupBlocksConcurrentRetriesBehindNewerCancellation(boolean deliveryOnlyHistory) throws Exception {
        PublicId buyerId = PublicId.random();
        PublicId sellerId = PublicId.random();
        SecondhandOrder source = paidSourceForHistory(buyerId, sellerId);
        var repository = new JooqErrandOrderRepository(dsl);
        Instant at = Instant.now();
        Supervision system = Supervision.bySystem(PublicId.random(), "历史取货后终止", "HISTORY-PICKED", at);
        PublicId riderId = PublicId.random();
        Supervision rider = Supervision.byParty(riderId, ActorRole.STUDENT, "历史骑手履约", at);
        ErrandOrder original = historyErrand(source, "ER-HISTORY-PICKED-" + UUID.randomUUID(), at);
        assertThat(repository.insert(original)).isTrue();
        ErrandOrder advanced = original.advanceForSeller(original.fee(), system,
                original.orderState(), original.version());
        assertThat(repository.compareAndSet(advanced, original.orderState(), original.version())).isTrue();
        RiderEligibility eligible = new RiderEligibility(riderId, advanced.orderId(), TENANT,
                advanced.campusId(), 1, 1, 100, 5000, at, at.plusSeconds(7200), at, at,
                RiderEligibility.Decision.ELIGIBLE, null);
        ErrandOrder accepted = advanced.accept(new ErrandOrder.RiderAcceptance(riderId, at), eligible,
                new ErrandOrder.LocationConsent(1, "history-location-v1", at, 30.65, 104.06, 20, at), rider,
                advanced.orderState(), advanced.version());
        assertThat(repository.compareAndSet(accepted, advanced.orderState(), advanced.version())).isTrue();
        ErrandOrder picked = accepted.markPickedUp(new ErrandOrder.DeliveryProof("history-picked", "已取货", at),
                rider, accepted.orderState(), accepted.version());
        assertThat(repository.compareAndSet(picked, accepted.orderState(), accepted.version())).isTrue();
        ErrandOrder cancelled = picked.cancel(ErrandCloseKind.ADMIN_CANCEL, null, system,
                picked.orderState(), picked.version());
        assertThat(repository.compareAndSet(cancelled, picked.orderState(), picked.version())).isTrue();
        if (deliveryOnlyHistory) {
            // CANCELLED 的存量聚合允许取货时间缺失但送达时间仍在；真实返回映射也必须接住这类历史事实。
            jdbc.update("UPDATE errand_order SET delivered_at=picked_up_at, picked_up_at=NULL "
                    + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", TENANT, cancelled.orderId().value());
            ErrandOrder restored = repository.findById(cancelled.orderId()).orElseThrow();
            assertThat(restored.orderState()).isEqualTo(ErrandOrderState.CANCELLED);
            assertThat(restored.pickedUpAt()).isNull();
            assertThat(restored.deliveredAt()).isNotNull();
        } else {
            assertThat(repository.findById(cancelled.orderId()).orElseThrow().pickedUpAt()).isNotNull();
        }

        // 模拟旧版已留下的较新未取货取消单，不能用最新状态抹掉原取货事实。
        ErrandOrder newer = historyErrand(source, "ER-HISTORY-UNPICKED-" + UUID.randomUUID(), at.plusSeconds(1));
        assertThat(repository.insert(newer)).isTrue();
        ErrandOrder newerCancelled = newer.cancel(ErrandCloseKind.USER_CANCEL, null,
                Supervision.byParty(buyerId, ActorRole.STUDENT, "历史未取货取消", at.plusSeconds(1)),
                newer.orderState(), newer.version());
        assertThat(repository.compareAndSet(newerCancelled, newer.orderState(), newer.version())).isTrue();
        assertThat(repository.findLatestBySource(TENANT, ErrandOrder.ErrandSource.SECONDHAND_ORDER,
                source.orderId()).orElseThrow().orderId()).isEqualTo(newer.orderId());
        assertThat(repository.findActiveBySource(TENANT, ErrandOrder.ErrandSource.SECONDHAND_ORDER,
                source.orderId())).isEmpty();
        assertThat(repository.findPickedUpBySource(TENANT, ErrandOrder.ErrandSource.SECONDHAND_ORDER,
                source.orderId()).orElseThrow().orderId()).isEqualTo(cancelled.orderId());
        assertThat(repository.findPickedUpBySource(TENANT + 1, ErrandOrder.ErrandSource.SECONDHAND_ORDER,
                source.orderId())).isEmpty();

        int contenders = 4;
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(contenders)) {
            var futures = IntStream.range(0, contenders).mapToObj(index -> executor.submit(() -> {
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("start latch timed out");
                try {
                    errands.placeOrder(sourceErrand(source.orderId(), "history-retry-" + index), actor(buyerId),
                            IdempotencyKey.of("history-retry-" + UUID.randomUUID()));
                    return "CREATED";
                } catch (V2Exception rejected) {
                    if (rejected.errorCode() != ErrorCode.CONFLICT) throw rejected;
                    return "BLOCKED";
                }
            })).toList();
            start.countDown();
            for (var future : futures) assertThat(future.get(30, TimeUnit.SECONDS)).isEqualTo("BLOCKED");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM errand_order WHERE tenant_id=? "
                + "AND source_kind='SECONDHAND_ORDER' AND source_order_id=UUID_TO_BIN(?)", Long.class,
                TENANT, source.orderId().value())).isEqualTo(2L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNKNOWN", "REJECTED", "PARTIAL"})
    @DisplayName("同源自付取消退款未收敛时并发替换全拒绝，完整回执后恢复合法替换")
    void unresolvedRefundBlocksConcurrentReplacementUntilReceipt(String outcome) throws Exception {
        PublicId buyerId = PublicId.random();
        SecondhandOrder source = paidSourceForHistory(buyerId, PublicId.random());
        new JooqSecondhandListingErrandBearerRepository(dsl).save(TENANT, source.listingId(),
                com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer.BUYER, Instant.now());
        var repository = new JooqErrandOrderRepository(dsl);
        var request = sourceErrand(source.orderId(), "source-refund-" + outcome);
        var originalKey = IdempotencyKey.of("source-refund-original-" + UUID.randomUUID());
        ErrandOrder original = errands.placeOrder(request, actor(buyerId), originalKey);
        assertThat(original.paymentState()).isEqualTo(PaymentState.UNPAID);
        Instant now = Instant.now();
        Supervision channel = Supervision.bySystem(PublicId.random(), "历史自付收款事实", "REFUND-HISTORY", now);
        // 只构造独立库内历史收款/取消事实，不代表外部支付或退款渠道验证。
        ErrandOrder paid = original.confirmPayment(new ErrandOrder.PaymentConfirmation(PublicId.random(),
                original.fee(), source.payerAccountId(), source.holdingAccountId(), now), channel,
                original.orderState(), original.version());
        assertThat(repository.compareAndSet(paid, original.orderState(), original.version())).isTrue();
        PublicId ticket = PublicId.random();
        ErrandOrder cancelled = paid.cancel(ErrandCloseKind.USER_CANCEL, ticket,
                Supervision.byParty(buyerId, ActorRole.STUDENT, "取前取消，退款待回执", now),
                paid.orderState(), paid.version());
        assertThat(repository.compareAndSet(cancelled, paid.orderState(), paid.version())).isTrue();
        if (outcome.equals("REJECTED")) {
            errands.refundRejected(new ErrandApplicationService.RefundRejection(TENANT, original.orderId(), ticket,
                    cancelled.refundEventId(ticket), "模拟渠道拒绝回执，仍需重试", "source-refund"));
        } else if (outcome.equals("PARTIAL")) {
            errands.confirmRefund(new ErrandApplicationService.RefundReceipt(TENANT, original.orderId(), ticket,
                    Money.ofCnyMinor(100L), "partial-source-refund-" + UUID.randomUUID(), "source-refund"));
        }
        // 较新未付款取消记录不应掩盖旧单的退款义务。
        ErrandOrder newer = historyErrand(source, "ER-REFUND-NEWER-" + UUID.randomUUID(), Instant.now());
        assertThat(repository.insert(newer)).isTrue();
        ErrandOrder newerCancelled = newer.cancel(ErrandCloseKind.USER_CANCEL, null,
                Supervision.byParty(buyerId, ActorRole.STUDENT, "旧版未付款取消", Instant.now()),
                newer.orderState(), newer.version());
        assertThat(repository.compareAndSet(newerCancelled, newer.orderState(), newer.version())).isTrue();
        assertThat(repository.findLatestBySource(TENANT, ErrandOrder.ErrandSource.SECONDHAND_ORDER,
                source.orderId()).orElseThrow().orderId()).isEqualTo(newer.orderId());
        assertThat(repository.findUnresolvedRefundBySource(TENANT, ErrandOrder.ErrandSource.SECONDHAND_ORDER,
                source.orderId()).orElseThrow().orderId()).isEqualTo(original.orderId());
        assertThat(repository.findUnresolvedRefundBySource(TENANT + 1, ErrandOrder.ErrandSource.SECONDHAND_ORDER,
                source.orderId())).isEmpty();
        assertThat(errands.placeOrder(request, actor(buyerId), originalKey).orderId()).isEqualTo(original.orderId());

        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(4)) {
            var futures = IntStream.range(0, 4).mapToObj(index -> executor.submit(() -> {
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("start latch timed out");
                try {
                    errands.placeOrder(request, actor(buyerId), IdempotencyKey.of("refund-retry-" + UUID.randomUUID()));
                    return "CREATED";
                } catch (V2Exception rejected) {
                    if (rejected.errorCode() != ErrorCode.CONFLICT) throw rejected;
                    return "BLOCKED";
                }
            })).toList();
            start.countDown();
            for (var future : futures) assertThat(future.get(30, TimeUnit.SECONDS)).isEqualTo("BLOCKED");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM errand_order WHERE tenant_id=? "
                + "AND source_kind='SECONDHAND_ORDER' AND source_order_id=UUID_TO_BIN(?)", Long.class,
                TENANT, source.orderId().value())).isEqualTo(2L);
        if (!outcome.equals("PARTIAL")) {
            errands.confirmRefund(new ErrandApplicationService.RefundReceipt(TENANT, original.orderId(), ticket,
                    original.fee(), "full-source-refund-" + UUID.randomUUID(), "source-refund"));
            assertThat(repository.findUnresolvedRefundBySource(TENANT, ErrandOrder.ErrandSource.SECONDHAND_ORDER,
                    source.orderId())).isEmpty();
            ErrandOrder replacement = errands.placeOrder(request, actor(buyerId),
                    IdempotencyKey.of("refund-complete-replacement-" + UUID.randomUUID()));
            assertThat(replacement.paymentState()).isEqualTo(PaymentState.UNPAID);
        } else {
            assertThat(repository.findById(original.orderId()).orElseThrow().paymentState())
                    .isEqualTo(PaymentState.REFUNDED_PARTIAL);
        }
    }

    private static ErrandOrder historyErrand(SecondhandOrder source, String number, Instant at) {
        return ErrandOrder.open(new ErrandOrder.NewErrandOrder(PublicId.random(), TENANT, number,
                source.buyerId(), PublicId.random(), 1, 100, at, at.plusSeconds(7200), "library", "dorm",
                "DOCUMENT", "历史配送", null, Money.ofCnyMinor(500), ERRAND_POLICY, at,
                new ErrandOrder.ErrandSource(ErrandOrder.ErrandSource.SECONDHAND_ORDER,
                        source.orderId(), source.sellerId())));
    }

    private static SecondhandOrder paidSourceForHistory(PublicId buyerId, PublicId sellerId) {
        LedgerAccount buyerWallet = openWallet(buyerId);
        LedgerAccount escrow = ledgers.openAccount(LedgerAccount.openPlatformAccount(ids.next(), TENANT,
                LedgerAccountType.PLATFORM_ESCROW,
                com.feige.v2.money.domain.ledger.AccountNature.LIABILITY, "CNY"));
        ledgers.openAccount(LedgerAccount.openPlatformAccount(ids.next(), TENANT,
                LedgerAccountType.USER_WALLET, com.feige.v2.money.domain.ledger.AccountNature.ASSET, "CNY"));
        SecondhandListing listing = listings.publish(actor(sellerId),
                new SecondhandListingApplicationService.PublishListing(TENANT, "历史来源验证商品", "真实来源历史验证",
                        SecondhandListing.ConditionLevel.GOOD, PRICE, null, List.of(),
                        SecondhandListing.ContactPolicy.DM_ONLY, false, null, null, null),
                IdempotencyKey.of("history-listing-" + UUID.randomUUID()));
        SecondhandOrder reserved = trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(TENANT,
                listing.listingId(), sellerId, buyerId, listing.title(), PRICE, 1, "history-source", null, null),
                actor(buyerId), IdempotencyKey.of("history-trade-" + UUID.randomUUID()));
        var payment = payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(TENANT,
                buyerId, buyerWallet.accountId(), escrow.accountId(), MERCHANT, PaymentChannel.WECHAT, PRICE,
                "SECONDHAND", reserved.orderId(), IdempotencyKey.of("history-payment-" + UUID.randomUUID()), "history-source"));
        payments.invokeChannelCreate(payment.paymentOrderId());
        PaymentOrder channelOrder = payments.requireOrder(payment.paymentOrderId());
        String callbackId = payment.paymentOrderId().value();
        payments.handleCallback(new PaymentGatewayPort.ChannelCallback(TENANT, channelOrder.orderId(),
                channelOrder.channel(), channelOrder.channelTransactionId(), MERCHANT, channelOrder.amount(),
                PaymentGatewayPort.ChannelPayOutcome.PAID, Instant.now(), "history-notify-" + callbackId,
                "history-digest-" + callbackId, "history-payload-" + callbackId, "history-valid-signature"));
        return trades.consumePaymentSucceeded(new TradeApplicationService.PaymentSucceededNotice(TENANT,
                reserved.orderId(), payment.paymentOrderId(), PRICE, "history-paid-" + UUID.randomUUID(), "history-source"));
    }

    private static ErrandApplicationService.PlaceErrandOrder sourceErrand(PublicId sourceOrder, String trace) {
        Instant now = Instant.now();
        return new ErrandApplicationService.PlaceErrandOrder(TENANT, PublicId.random(), 1, 100,
                now.plusSeconds(3600), now.plusSeconds(7200), "library", "dorm", "DOCUMENT", "来源单并发测试",
                null, Money.ofCnyMinor(500), ERRAND_POLICY, trace, null, null, null,
                ErrandOrder.ErrandSource.SECONDHAND_ORDER, sourceOrder);
    }

    private static ActiveTenant actor(PublicId id) {
        return new ActiveTenant(id, TENANT, TENANT, ActorRole.STUDENT, 1L, Set.of());
    }

    private static LedgerAccount openWallet(PublicId owner) {
        return ledgers.openAccount(LedgerAccount.open(ids.next(), TENANT, LedgerAccountType.USER_WALLET, owner, "CNY"));
    }

    private static final class SourceRaceGateway implements PaymentGatewayPort {
        @Override public boolean supports(PaymentChannel channel) { return true; }
        @Override public boolean verifySignature(PaymentGatewayPort.ChannelCallback callback) { return true; }
        @Override public PaymentGatewayPort.CheckoutTicket createPayment(PaymentOrder order) {
            return new PaymentGatewayPort.CheckoutTicket(order.orderId().value(), order.expiresAt(), Map.of());
        }
        @Override public PaymentGatewayPort.PaymentStatus queryPayment(PaymentOrder order) {
            return new PaymentGatewayPort.PaymentStatus(PaymentGatewayPort.ChannelPayOutcome.PENDING, null, null, null);
        }
        @Override public PaymentGatewayPort.RefundReceipt refund(RefundOrder refund) {
            return PaymentGatewayPort.RefundReceipt.unknown();
        }
        @Override public PaymentGatewayPort.RefundReceipt queryRefund(String outRefundNo) {
            throw new UnsupportedOperationException("source link IT does not query refunds");
        }
        @Override public PaymentGatewayPort.RefundReceipt refundLatePayment(PaymentOrder order) {
            throw new UnsupportedOperationException("source link IT does not refund late payment");
        }
        @Override public PaymentGatewayPort.StatementPage fetchStatement(PaymentChannel channel, String merchantId,
                java.time.LocalDate statementDate, String cursor) {
            throw new UnsupportedOperationException("source link IT does not fetch statements");
        }
    }
}
