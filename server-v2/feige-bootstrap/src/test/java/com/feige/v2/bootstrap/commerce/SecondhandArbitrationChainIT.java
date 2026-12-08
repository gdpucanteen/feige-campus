package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.money.JooqLedgerRepository;
import com.feige.v2.infrastructure.db.money.JooqWalletRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.commerce.application.SettlementSubmission;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.config.CommerceConfiguration;
import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeEscrowState;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.domain.trade.TradeShippingState;
import com.feige.v2.commerce.port.SettlementCommandPort.Outcome;
import com.feige.v2.infrastructure.db.money.JooqPaymentOrderRepository;
import com.feige.v2.infrastructure.db.money.JooqSettlementRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.MoneyIdGenerator;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.SettlementApplicationService;
import com.feige.v2.money.config.MerchantRouting;
import com.feige.v2.money.config.MoneyPolicy;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.port.DomainEventPublisher;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * 二手担保交易全链路真库 IT（VC-156，§24 W2 待做第 5 条）：
 * 下单 → 渠道支付 → 交易域确认收单 → 发货 → <b>仲裁退款</b>（申请举证裁决退货执行回执）→
 * 终态唯一，且裁决产生的 {@code ESCROW_REFUND} 命令经真库队列表
 * {@code commerce_settlement_command} 交给资金域后，账本真实出账。
 *
 * <p>单元层 {@code SecondhandStateMachineTest} 已穷举状态机与权限；本类补的是它给不了的：
 * 跨上下文的真库闭环——交易域写入的订单/仲裁/审计行真实落表，支付域按 {@code bizId} 找到
 * 同一张单，裁决命令经队列表被资金域消费后 escrow 真实出账、买家钱包真实入账。
 * 双上下文接线与生产同构（CommerceConfiguration.compose + money 侧 Jooq 仓储，
 * 池化 + READ COMMITTED + ThreadLocal 事务，照 MoneyTransactionAtomicityIT 三件套）。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("二手担保全链路（真库）：下单→渠道支付→发货→仲裁退款→终态唯一，裁决命令经队列真实出账")
class SecondhandArbitrationChainIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9501L;
    private static final String MERCHANT = "156009501";
    private static final Money PRICE = Money.ofCnyMinor(10_000L);
    private static final byte[] CIPHER_KEY = "secondhand-chain-key-01234567890".getBytes();
    private static final byte[] CURSOR_SECRET = "secondhand-chain-it-cursor-0123456".getBytes();

    private static JdbcTemplate jdbc;
    private static TradeApplicationService trades;
    private static com.feige.v2.commerce.application.SecondhandListingApplicationService listings;
    private static PaymentApplicationService moneyPayments;
    private static SettlementApplicationService moneySettlements;
    private static JooqLedgerRepository ledgerStore;
    private static MoneyIdGenerator ids;
    private static org.jooq.DSLContext dsl;
    private static AesGcmCipher cipher;
    private static com.feige.v2.infrastructure.db.commerce.JooqSecondhandGlobalSettingRepository globalSettings;
    private static LedgerApplicationService ledgerApp;
    private static JooqUnitOfWork unitOfWork;
    private static String subsidyCampaignFixture;

    @BeforeAll
    static void wireAgainstRealDatabase() {
        DriverManagerDataSource flywaySource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(flywaySource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(flywaySource);
        com.zaxxer.hikari.HikariConfig hikari = new com.zaxxer.hikari.HikariConfig();
        hikari.setJdbcUrl(MYSQL.getJdbcUrl());
        hikari.setUsername(MYSQL.getUsername());
        hikari.setPassword(MYSQL.getPassword());
        hikari.setTransactionIsolation("TRANSACTION_READ_COMMITTED");
        hikari.setMaximumPoolSize(8);
        DataSource dataSource = new com.zaxxer.hikari.HikariDataSource(hikari);
        org.jooq.impl.DefaultConfiguration jooqConfiguration = new org.jooq.impl.DefaultConfiguration();
        jooqConfiguration.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(dataSource));
        jooqConfiguration.setTransactionProvider(new org.jooq.impl.ThreadLocalTransactionProvider(
                jooqConfiguration.connectionProvider()));
        jooqConfiguration.set(SQLDialect.MYSQL);
        dsl = DSL.using(jooqConfiguration);
        TimeProvider time = TimeProvider.system();
        cipher = new AesGcmCipher(CIPHER_KEY);
        unitOfWork = new JooqUnitOfWork(dsl);
        var cursors = new com.feige.v2.kernel.pagination.CursorCodec(CURSOR_SECRET, Duration.ofMinutes(30));
        ids = new MoneyIdGenerator(time, new SecureRandom());

        // money 侧：支付单 + 结算 + 账本（真实出账的唯一执行者）。
        ledgerStore = new JooqLedgerRepository(dsl, cursors, time);
        var wallets = new JooqWalletRepository(dsl, time);
        ledgerApp = new LedgerApplicationService(ledgerStore, wallets, ids, time,
                MoneyPolicy.defaults(), unitOfWork);
        DomainEventPublisher events = event -> {
        };
        // 两个上下文各自定义了 DomainEventPublisher 端口，装配时必须各给各的。
        com.feige.v2.commerce.port.DomainEventPublisher commerceEvents = event -> {
        };
        moneyPayments = new PaymentApplicationService(new JooqPaymentOrderRepository(dsl, cursors, time),
                new com.feige.v2.infrastructure.db.money.JooqCallbackInboxRepository(dsl, cipher),
                new com.feige.v2.infrastructure.db.money.JooqCompensationCaseRepository(dsl, cipher),
                new com.feige.v2.infrastructure.db.money.JooqIdempotentCommandRepository(dsl, cipher,
                        Duration.ofDays(7)),
                ledgerApp, new StubGateway(), events,
                new com.feige.v2.infrastructure.db.money.JooqMoneyDurableJobRepository(dsl, time),
                new com.feige.v2.infrastructure.db.money.JooqMoneyAuditTrail(dsl, cipher),
                MoneyPolicy.defaults(), MerchantRouting.forWechatFamily(Map.of(MERCHANT, TENANT,
                        "156009502", 9502L), Map.of(TENANT, MERCHANT, 9502L, "156009502")),
                unitOfWork, time, ids);
        moneySettlements = new SettlementApplicationService(new JooqSettlementRepository(dsl, cursors, time),
                ledgerApp, events, new com.feige.v2.infrastructure.db.money.JooqMoneyAuditTrail(dsl, cipher),
                unitOfWork, time, ids);

        // commerce 侧：与生产同构的 PortBundle 装配（照 CommercePlaceOrderAtomicityIT）。
        var configuration = CommerceConfiguration.productionDefaults(PublicId.random());
        var services = configuration.compose(V4CommercePortBundles.full(dsl, cipher, time, commerceEvents),
                unitOfWork);
        trades = services.trades();
        trades.setCheckoutQuoteSigner(new com.feige.v2.commerce.application.SecondhandCheckoutQuoteSigner(
                "secondhand-chain-it-quote-signing-key".getBytes()));
        globalSettings = new com.feige.v2.infrastructure.db.commerce.JooqSecondhandGlobalSettingRepository(dsl);
        var mediaAccess = new com.feige.v2.infrastructure.storage.JooqMediaAccessAdapter(dsl);
        trades.setArbitrationEvidenceMedia((tenantId, uploaderId, mediaId) ->
                mediaAccess.requireAttachableImages(tenantId, uploaderId, java.util.List.of(mediaId)));
        listings = services.listings();
    }

    @AfterEach
    void clearSubsidyCampaignFixture() {
        if (subsidyCampaignFixture == null || globalSettings == null) return;
        globalSettings.find(TENANT).ifPresent(current -> {
            if (current.settings().campaignSchedule().campaigns().stream()
                    .anyMatch(campaign -> campaign.key().equals(subsidyCampaignFixture))) {
                globalSettings.save(TENANT, com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.defaults(),
                        PublicId.random(), Math.toIntExact(current.version()), Instant.now()).orElseThrow();
            }
        });
        subsidyCampaignFixture = null;
    }

    @Test
    @Order(4)
    @DisplayName("专题补贴真库闭环：签名报价、下单预占、支付核销与重复回执幂等")
    void campaignSubsidyQuoteOrderAndPaymentReceiptAreAtomicAndIdempotent() {
        long tenant = TENANT;
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        ActiveTenant buyerActor = actor(buyer, ActorRole.STUDENT);
        ActiveTenant sellerActor = actor(seller, ActorRole.STUDENT);
        String campaignKey = "it-subsidy-" + UUID.randomUUID().toString().substring(0, 8);
        subsidyCampaignFixture = campaignKey;
        Money price = Money.ofCnyMinor(10_000);
        var listing = publishSingleUnit(sellerActor, tenant, "专题补贴真库商品", price, "it-subsidy-pub-");
        var categorizedListing = listings.publish(sellerActor,
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing(
                        tenant, "分类专题商品", "分类码测试商品",
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel.GOOD,
                        price, "BOOKS", java.util.List.of(),
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy.DM_ONLY,
                        false, null, null, null),
                IdempotencyKey.of("it-subsidy-category-pub-" + campaignKey));
        var unmatchedUnclassifiedListing = publishSingleUnit(sellerActor, tenant, "未分类非精选商品", price,
                "it-subsidy-unmatched-");

        // 专题预算从已确认平台收入拨付，补贴账本及预算投影都使用真实 MySQL。
        LedgerAccount revenue = ledgerStore.openAccount(LedgerAccount.openPlatformAccount(ids.next(), tenant,
                LedgerAccountType.PLATFORM_REVENUE, com.feige.v2.money.domain.ledger.AccountNature.REVENUE,
                Money.CNY));
        LedgerAccount confirmedCash = openPlatformCash(tenant);
        LedgerAccount subsidyPool = ledgerStore.openAccount(LedgerAccount.openPlatformAccount(ids.next(), tenant,
                LedgerAccountType.PLATFORM_SUBSIDY, com.feige.v2.money.domain.ledger.AccountNature.LIABILITY,
                Money.CNY));
        ledgerApp.post("it:confirmed-revenue:subsidy:" + campaignKey, tenant, java.util.List.of(
                new com.feige.v2.money.domain.ledger.LedgerLeg(confirmedCash.accountId(),
                        com.feige.v2.money.domain.ledger.LedgerDirection.DEBIT,
                        com.feige.v2.money.domain.ledger.LedgerBalanceSlot.AVAILABLE, Money.ofCnyMinor(5_000),
                        com.feige.v2.money.domain.ledger.LedgerSourceType.PAYMENT_CAPTURE, PublicId.random(), null),
                new com.feige.v2.money.domain.ledger.LedgerLeg(revenue.accountId(),
                        com.feige.v2.money.domain.ledger.LedgerDirection.CREDIT,
                        com.feige.v2.money.domain.ledger.LedgerBalanceSlot.AVAILABLE, Money.ofCnyMinor(5_000),
                        com.feige.v2.money.domain.ledger.LedgerSourceType.PAYMENT_CAPTURE, PublicId.random(), null)), null);

        var subsidyService = new com.feige.v2.commerce.application.SecondhandCampaignSubsidyService(
                new com.feige.v2.infrastructure.db.commerce.JooqSecondhandCampaignSubsidyRepository(dsl),
                new com.feige.v2.infrastructure.db.commerce.LedgerSecondhandCampaignSubsidyAccounting(ledgerApp),
                unitOfWork, TimeProvider.system());
        trades.setCampaignSubsidies(subsidyService);
        var defaults = com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.defaults();
        var subsidySettings = new com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Subsidy(
                true, 2_000, com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.DiscountType.FIXED,
                1_000, 1_000, 1_500);
        var campaign = new com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Campaign(campaignKey,
                "专题补贴 IT", com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Position.MARKET_HOME,
                true, Instant.now().minusSeconds(60), Instant.now().plus(Duration.ofDays(1)), java.util.List.of("BOOKS"),
                com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.ItemKind.ALL,
                java.util.List.of(listing.listingId()), subsidySettings);
        var configured = new com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings(defaults.quota(),
                defaults.membership(), defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(),
                defaults.expiryHandling(), defaults.notificationTemplates(), defaults.feePolicy(),
                defaults.operational(), defaults.categoryDisclosureTemplates(),
                new com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule(java.util.List.of(campaign)));
        var savedSettings = globalSettings.save(tenant, configured, PublicId.random(),
                globalSettings.find(tenant).map(current -> Math.toIntExact(current.version())).orElse(null),
                Instant.now()).orElseThrow();
        subsidyService.configureForSettings(tenant, campaignKey, savedSettings.version(),
                Money.ofCnyMinor(2_000), "it-subsidy-settings:" + campaignKey);

        var quote = trades.quoteCheckout(buyerActor, listing, null, Money.ZERO_CNY, null, null);
        assertThat(quote.subsidyCampaignKey()).isEqualTo(campaignKey);
        assertThat(quote.subsidyDiscount()).isEqualTo(Money.ofCnyMinor(1_000));
        assertThat(quote.buyerTotal()).isEqualTo(Money.ofCnyMinor(9_000));
        assertThat(quote.quoteFingerprint()).isNotBlank();
        var unmatchedUnclassifiedQuote = trades.quoteCheckout(buyerActor, unmatchedUnclassifiedListing, null,
                Money.ZERO_CNY, null, null);
        assertThat(unmatchedUnclassifiedQuote.subsidyDiscount()).isEqualTo(Money.ZERO_CNY);
        var categorizedQuote = trades.quoteCheckout(buyerActor, categorizedListing, null,
                Money.ZERO_CNY, null, null);
        assertThat(categorizedQuote.subsidyCampaignKey()).isEqualTo(campaignKey);
        assertThat(categorizedQuote.subsidyDiscount()).isEqualTo(Money.ofCnyMinor(1_000));

        var orderCommand = new TradeApplicationService.PlaceSecondhandOrder(tenant, listing.listingId(), seller,
                buyer, listing.title(), price, 1, "it-subsidy-order", null, null, Money.ZERO_CNY, null,
                java.util.List.of(), listing.version(), listing.version(), null, quote.quoteFingerprint(), null);
        SecondhandOrder placed = trades.placeOrder(orderCommand, buyerActor,
                IdempotencyKey.of("it-subsidy-order-" + campaignKey));
        assertThat(trades.placeOrder(orderCommand, buyerActor,
                IdempotencyKey.of("it-subsidy-order-" + campaignKey))
                .orderId()).isEqualTo(placed.orderId());
        var snapshot = new com.feige.v2.infrastructure.db.commerce.JooqSecondhandFeeSnapshotRepository(dsl)
                .find(tenant, placed.orderId()).orElseThrow();
        assertThat(snapshot.subsidyDiscount()).isEqualTo(Money.ofCnyMinor(1_000));
        assertThat(snapshot.buyerTotal()).isEqualTo(Money.ofCnyMinor(9_000));
        assertThat(snapshot.sellerNet()).isEqualTo(Money.ofCnyMinor(10_000));
        assertThat(subsidyService.budgetSummary(tenant, campaignKey).reserved()).isEqualTo(Money.ofCnyMinor(1_000));
        assertThat(subsidyService.quoteBudget(tenant, campaignKey, buyer).buyerReserved())
                .isEqualTo(Money.ofCnyMinor(1_000));
        assertThat(balance(revenue.accountId())).isEqualTo(Money.ofCnyMinor(3_000));
        assertThat(balance(subsidyPool.accountId())).isEqualTo(Money.ofCnyMinor(2_000));

        LedgerAccount buyerWallet = openWallet(tenant, buyer);
        LedgerAccount escrow = openPlatformEscrow(tenant);
        Money escrowBeforePayment = balance(escrow.accountId());
        PaymentApplicationService.CreatePaymentResult payment = moneyPayments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(tenant, buyer, buyerWallet.accountId(),
                        escrow.accountId(), MERCHANT, PaymentChannel.WECHAT, quote.buyerTotal(), "SECONDHAND",
                        placed.orderId(), IdempotencyKey.of("it-subsidy-pay-" + campaignKey),
                        "it-subsidy-payment"));
        moneyPayments.invokeChannelCreate(payment.paymentOrderId());
        PaymentOrder pending = moneyPayments.requireOrder(payment.paymentOrderId());
        moneyPayments.handleCallback(new PaymentGatewayPort.ChannelCallback(pending.tenantId(), pending.orderId(),
                pending.channel(), pending.channelTransactionId(), MERCHANT, pending.amount(),
                PaymentGatewayPort.ChannelPayOutcome.PAID, Instant.now(), "notify-subsidy:" + campaignKey,
                "digest-subsidy:" + campaignKey, "raw-subsidy", "sig-chain-valid"));
        var notice = new TradeApplicationService.PaymentSucceededNotice(tenant, placed.orderId(),
                payment.paymentOrderId(), quote.buyerTotal(), "subsidy-payment-message:" + campaignKey, "it");
        SecondhandOrder paid = trades.consumePaymentSucceeded(notice);
        assertThat(paid.paymentState().name()).isEqualTo("PAID");
        assertThat(trades.consumePaymentSucceeded(notice).paymentState().name()).isEqualTo("PAID");
        assertThat(subsidyService.budgetSummary(tenant, campaignKey).reserved()).isEqualTo(Money.ZERO_CNY);
        assertThat(subsidyService.budgetSummary(tenant, campaignKey).redeemed()).isEqualTo(Money.ofCnyMinor(1_000));
        assertThat(subsidyService.quoteBudget(tenant, campaignKey, buyer).buyerRedeemed())
                .isEqualTo(Money.ofCnyMinor(1_000));
        assertThat(balance(escrow.accountId()).subtract(escrowBeforePayment)).isEqualTo(quote.buyerTotal());
        assertThat(balance(revenue.accountId())).isEqualTo(Money.ofCnyMinor(3_000));
        assertThat(balance(subsidyPool.accountId())).isEqualTo(Money.ofCnyMinor(2_000));

    }

    @Test
    @Order(4)
    @DisplayName("订单层取消与支付确认并发只产生一条补贴终态及一致的库存状态")
    void concurrentCancelAndPaymentConfirmationKeepOrderInventoryAndSubsidyConsistent() throws Exception {
        long tenant = TENANT;
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        ActiveTenant buyerActor = actor(buyer, ActorRole.STUDENT);
        ActiveTenant sellerActor = actor(seller, ActorRole.STUDENT);
        String campaignKey = "it-cancel-pay-race-" + UUID.randomUUID().toString().substring(0, 8);
        subsidyCampaignFixture = campaignKey;
        Money price = Money.ofCnyMinor(10_000);
        var listing = publishSingleUnit(sellerActor, tenant, "取消付款竞态商品", price, "it-race-pub-");

        LedgerAccount revenue = ledgerStore.openAccount(LedgerAccount.openPlatformAccount(ids.next(), tenant,
                LedgerAccountType.PLATFORM_REVENUE, com.feige.v2.money.domain.ledger.AccountNature.REVENUE,
                Money.CNY));
        LedgerAccount confirmedCash = openPlatformCash(tenant);
        LedgerAccount subsidyPool = ledgerStore.openAccount(LedgerAccount.openPlatformAccount(ids.next(), tenant,
                LedgerAccountType.PLATFORM_SUBSIDY, com.feige.v2.money.domain.ledger.AccountNature.LIABILITY,
                Money.CNY));
        ledgerApp.post("it:confirmed-revenue:cancel-pay-race:" + campaignKey, tenant, java.util.List.of(
                new com.feige.v2.money.domain.ledger.LedgerLeg(confirmedCash.accountId(),
                        com.feige.v2.money.domain.ledger.LedgerDirection.DEBIT,
                        com.feige.v2.money.domain.ledger.LedgerBalanceSlot.AVAILABLE, Money.ofCnyMinor(5_000),
                        com.feige.v2.money.domain.ledger.LedgerSourceType.PAYMENT_CAPTURE, PublicId.random(), null),
                new com.feige.v2.money.domain.ledger.LedgerLeg(revenue.accountId(),
                        com.feige.v2.money.domain.ledger.LedgerDirection.CREDIT,
                        com.feige.v2.money.domain.ledger.LedgerBalanceSlot.AVAILABLE, Money.ofCnyMinor(5_000),
                        com.feige.v2.money.domain.ledger.LedgerSourceType.PAYMENT_CAPTURE, PublicId.random(), null)),
                null);

        var subsidyService = new com.feige.v2.commerce.application.SecondhandCampaignSubsidyService(
                new com.feige.v2.infrastructure.db.commerce.JooqSecondhandCampaignSubsidyRepository(dsl),
                new com.feige.v2.infrastructure.db.commerce.LedgerSecondhandCampaignSubsidyAccounting(ledgerApp),
                unitOfWork, TimeProvider.system());
        trades.setCampaignSubsidies(subsidyService);
        var defaults = com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.defaults();
        var subsidySettings = new com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Subsidy(
                true, 2_000, com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.DiscountType.FIXED,
                1_000, 1_000, 1_500);
        var campaign = new com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Campaign(campaignKey,
                "取消付款竞态 IT", com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Position.MARKET_HOME,
                true, Instant.now().minusSeconds(60), Instant.now().plus(Duration.ofDays(1)),
                java.util.List.of(), com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.ItemKind.ALL,
                java.util.List.of(listing.listingId()), subsidySettings);
        var configured = new com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings(defaults.quota(),
                defaults.membership(), defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(),
                defaults.expiryHandling(), defaults.notificationTemplates(), defaults.feePolicy(),
                defaults.operational(), defaults.categoryDisclosureTemplates(),
                new com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule(java.util.List.of(campaign)));
        var savedSettings = globalSettings.save(tenant, configured, PublicId.random(),
                globalSettings.find(tenant).map(current -> Math.toIntExact(current.version())).orElse(null),
                Instant.now()).orElseThrow();
        subsidyService.configureForSettings(tenant, campaignKey, savedSettings.version(),
                Money.ofCnyMinor(2_000), "it-cancel-pay-race-settings:" + campaignKey);

        var quote = trades.quoteCheckout(buyerActor, listing, null, Money.ZERO_CNY, null, null);
        var command = new TradeApplicationService.PlaceSecondhandOrder(tenant, listing.listingId(), seller,
                buyer, listing.title(), price, 1, "it-cancel-pay-race", null, null, Money.ZERO_CNY, null,
                java.util.List.of(), listing.version(), listing.version(), null, quote.quoteFingerprint(), null);
        SecondhandOrder placed = trades.placeOrder(command, buyerActor,
                IdempotencyKey.of("it-cancel-pay-race-" + campaignKey));
        assertThat(subsidyService.budgetSummary(tenant, campaignKey).reserved()).isEqualTo(Money.ofCnyMinor(1_000));

        LedgerAccount buyerWallet = openWallet(tenant, buyer);
        LedgerAccount escrow = openPlatformEscrow(tenant);
        Money escrowBeforePayment = balance(escrow.accountId());
        var payment = moneyPayments.createPayment(new PaymentApplicationService.CreatePaymentCommand(tenant, buyer,
                buyerWallet.accountId(), escrow.accountId(), MERCHANT, PaymentChannel.WECHAT, quote.buyerTotal(),
                "SECONDHAND", placed.orderId(), IdempotencyKey.of("it-cancel-pay-race-payment-" + campaignKey),
                "it-cancel-pay-race-payment"));
        moneyPayments.invokeChannelCreate(payment.paymentOrderId());
        PaymentOrder pending = moneyPayments.requireOrder(payment.paymentOrderId());
        moneyPayments.handleCallback(new PaymentGatewayPort.ChannelCallback(pending.tenantId(), pending.orderId(),
                pending.channel(), pending.channelTransactionId(), MERCHANT, pending.amount(),
                PaymentGatewayPort.ChannelPayOutcome.PAID, Instant.now(), "notify-cancel-pay-race:" + campaignKey,
                "digest-cancel-pay-race:" + campaignKey, "raw-cancel-pay-race", "sig-chain-valid"));
        var notice = new TradeApplicationService.PaymentSucceededNotice(tenant, placed.orderId(),
                payment.paymentOrderId(), quote.buyerTotal(), "cancel-pay-race-message:" + campaignKey, "it");

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Object> cancellation = pool.submit(() -> {
                await(start);
                try {
                    return trades.cancel(new TradeApplicationService.CancelOrder(tenant, placed.orderId(), null,
                            "竞态取消", "it"), buyerActor);
                } catch (V2Exception conflict) {
                    return conflict;
                }
            });
            Future<Object> paymentConfirmation = pool.submit(() -> {
                await(start);
                try {
                    return trades.consumePaymentSucceeded(notice);
                } catch (V2Exception conflict) {
                    return conflict;
                }
            });
            start.countDown();
            cancellation.get(30, TimeUnit.SECONDS);
            paymentConfirmation.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        SecondhandOrder finalOrder = trades.findForActor(buyerActor, placed.orderId());
        var finalSubsidyReservation = subsidyService.reservationForOrder(tenant, placed.orderId());
        assertThat(finalOrder.orderState()).isNotIn(TradeOrderState.CREATED, TradeOrderState.RESERVED);
        assertThat(finalSubsidyReservation.state()).isIn(
                com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.ReservationState.RELEASED,
                com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.ReservationState.REDEEMED);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_campaign_subsidy_entry "
                + "WHERE tenant_id=? AND order_id=UUID_TO_BIN(?)", Integer.class, tenant,
                placed.orderId().value())).isEqualTo(2);
        String inventoryReservationState = jdbc.queryForObject(
                "SELECT state FROM secondhand_listing_reservation WHERE tenant_id=? "
                + "AND listing_id=UUID_TO_BIN(?) AND order_id=UUID_TO_BIN(?)", String.class, tenant,
                listing.listingId().value(), placed.orderId().value());
        assertThat(inventoryReservationState).isIn("RELEASED", "CONSUMED");
        int availableStock = jdbc.queryForObject("SELECT available FROM secondhand_listing_stock "
                + "WHERE tenant_id=? AND listing_id=UUID_TO_BIN(?)", Integer.class, tenant,
                listing.listingId().value());
        if (finalSubsidyReservation.state()
                == com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.ReservationState.RELEASED) {
            assertThat(finalOrder.paymentState().name()).isEqualTo("UNPAID");
            assertThat(finalOrder.orderState()).isEqualTo(TradeOrderState.CANCELLED);
            assertThat(inventoryReservationState).isEqualTo("RELEASED");
            assertThat(availableStock).isEqualTo(1);
        } else {
            assertThat(finalOrder.paymentState().fundsArrived()).isTrue();
            assertThat(finalOrder.orderState()).isIn(TradeOrderState.PAID, TradeOrderState.CANCELLED);
            assertThat(availableStock).isEqualTo(inventoryReservationState.equals("RELEASED") ? 1 : 0);
        }
        assertThat(subsidyService.budgetSummary(tenant, campaignKey).reserved()).isEqualTo(Money.ZERO_CNY);
        assertThat(subsidyService.budgetSummary(tenant, campaignKey).redeemed())
                .isEqualTo(finalSubsidyReservation.state()
                        == com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.ReservationState.REDEEMED
                        ? Money.ofCnyMinor(1_000) : Money.ZERO_CNY);
        assertThat(moneyPayments.requireOrder(payment.paymentOrderId()).state().name()).isEqualTo("PAID");
        assertThat(balance(escrow.accountId()).subtract(escrowBeforePayment)).isEqualTo(quote.buyerTotal());
    }

    private static void await(CountDownLatch start) {
        try {
            if (!start.await(10, TimeUnit.SECONDS)) throw new AssertionError("竞态没有开始");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError("竞态线程被中断", interrupted);
        }
    }

    @Test
    @Order(5)
    @DisplayName("全额专题补贴零实付：仍是付费商品，正常履约后卖家实际收到补贴")
    void fullySubsidizedZeroPayListingStillSettlesSellerSubsidy() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        ActiveTenant buyerActor = actor(buyer, ActorRole.STUDENT);
        ActiveTenant sellerActor = actor(seller, ActorRole.STUDENT);
        String campaignKey = "it-full-subsidy-" + UUID.randomUUID().toString().substring(0, 8);
        subsidyCampaignFixture = campaignKey;
        Money itemPrice = Money.ofCnyMinor(10_000);
        var listing = publishSingleUnit(sellerActor, TENANT, "全额补贴零实付商品", itemPrice,
                "it-full-subsidy-pub-");

        LedgerAccount revenue = ledgerStore.findPlatformAccount(TENANT, LedgerAccountType.PLATFORM_REVENUE,
                com.feige.v2.money.domain.ledger.AccountNature.REVENUE)
                .orElseGet(() -> ledgerStore.openAccount(LedgerAccount.openPlatformAccount(ids.next(), TENANT,
                        LedgerAccountType.PLATFORM_REVENUE,
                        com.feige.v2.money.domain.ledger.AccountNature.REVENUE, Money.CNY)));
        LedgerAccount confirmedCash = openPlatformCash(TENANT);
        LedgerAccount subsidyPool = ledgerStore.findPlatformAccount(TENANT, LedgerAccountType.PLATFORM_SUBSIDY,
                com.feige.v2.money.domain.ledger.AccountNature.LIABILITY)
                .orElseGet(() -> ledgerStore.openAccount(LedgerAccount.openPlatformAccount(ids.next(), TENANT,
                        LedgerAccountType.PLATFORM_SUBSIDY,
                        com.feige.v2.money.domain.ledger.AccountNature.LIABILITY, Money.CNY)));
        ledgerApp.post("it:confirmed-revenue:full-subsidy:" + campaignKey, TENANT, java.util.List.of(
                new com.feige.v2.money.domain.ledger.LedgerLeg(confirmedCash.accountId(),
                        com.feige.v2.money.domain.ledger.LedgerDirection.DEBIT,
                        LedgerBalanceSlot.AVAILABLE, itemPrice,
                        com.feige.v2.money.domain.ledger.LedgerSourceType.PAYMENT_CAPTURE, PublicId.random(), null),
                new com.feige.v2.money.domain.ledger.LedgerLeg(revenue.accountId(),
                        com.feige.v2.money.domain.ledger.LedgerDirection.CREDIT,
                        LedgerBalanceSlot.AVAILABLE, itemPrice,
                        com.feige.v2.money.domain.ledger.LedgerSourceType.PAYMENT_CAPTURE, PublicId.random(), null)),
                null);

        var subsidyService = new com.feige.v2.commerce.application.SecondhandCampaignSubsidyService(
                new com.feige.v2.infrastructure.db.commerce.JooqSecondhandCampaignSubsidyRepository(dsl),
                new com.feige.v2.infrastructure.db.commerce.LedgerSecondhandCampaignSubsidyAccounting(ledgerApp),
                unitOfWork, TimeProvider.system());
        trades.setCampaignSubsidies(subsidyService);
        var defaults = com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.defaults();
        var subsidySettings = new com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Subsidy(
                true, 10_000, com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.DiscountType.FIXED,
                10_000, 10_000, 10_000);
        var campaign = new com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Campaign(campaignKey,
                "全额补贴零实付 IT",
                com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Position.MARKET_HOME,
                true, Instant.now().minusSeconds(60), Instant.now().plus(Duration.ofDays(1)), java.util.List.of(),
                com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.ItemKind.ALL,
                java.util.List.of(listing.listingId()), subsidySettings);
        var configured = new com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings(defaults.quota(),
                defaults.membership(), defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(),
                defaults.expiryHandling(), defaults.notificationTemplates(), defaults.feePolicy(),
                defaults.operational(), defaults.categoryDisclosureTemplates(),
                new com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule(java.util.List.of(campaign)));
        Integer settingsVersion = globalSettings.find(TENANT)
                .map(current -> Math.toIntExact(current.version())).orElse(null);
        var saved = globalSettings.save(TENANT, configured, PublicId.random(), settingsVersion, Instant.now())
                .orElseThrow();
        subsidyService.configureForSettings(TENANT, campaignKey, saved.version(), itemPrice,
                "it-full-subsidy-budget:" + campaignKey);
        Money subsidyPoolBeforeOrder = balance(subsidyPool.accountId());

        var quote = trades.quoteCheckout(buyerActor, listing, null, Money.ZERO_CNY, null, null);
        assertThat(quote.itemAmount()).isEqualTo(itemPrice);
        assertThat(quote.buyerTotal()).isEqualTo(Money.ZERO_CNY);
        assertThat(quote.subsidyDiscount()).isEqualTo(itemPrice);
        var command = new TradeApplicationService.PlaceSecondhandOrder(TENANT, listing.listingId(), seller,
                buyer, listing.title(), itemPrice, 1, "it-full-subsidy-order", null, null, Money.ZERO_CNY, null,
                java.util.List.of(), listing.version(), listing.version(), null, quote.quoteFingerprint(), null);
        SecondhandOrder placed = trades.placeOrder(command, buyerActor,
                IdempotencyKey.of("it-full-subsidy-order-" + campaignKey));
        assertThat(placed.freeGift()).isFalse();
        assertThat(placed.paymentRequired()).isFalse();
        assertThat(balance(subsidyPool.accountId())).isEqualTo(subsidyPoolBeforeOrder);
        assertThat(subsidyService.budgetSummary(TENANT, campaignKey).reserved()).isEqualTo(itemPrice);

        SecondhandOrder shipped = trades.ship(new TradeApplicationService.ShipOrder(TENANT, placed.orderId(),
                "CAMPUS_PICKUP", null, null, null, "it-full-subsidy-ship"), sellerActor);
        SecondhandOrder completed = trades.confirmReceipt(new TradeApplicationService.ConfirmReceipt(
                TENANT, shipped.orderId(), "全额补贴商品已交付", null, "it-full-subsidy-receipt"), buyerActor);

        assertThat(completed.settlementState().name()).isEqualTo("SETTLED");
        assertThat(completed.escrowState()).isEqualTo(TradeEscrowState.NONE);
        assertThat(balance(subsidyPool.accountId()))
                .isEqualTo(subsidyPoolBeforeOrder.subtract(itemPrice));
        PublicId sellerWallet = new com.feige.v2.infrastructure.db.commerce.JooqPaymentQuery(dsl)
                .settlementAccountOf(TENANT, seller);
        assertThat(balance(sellerWallet)).isEqualTo(itemPrice);
        assertThat(subsidyService.budgetSummary(TENANT, campaignKey).disbursed()).isEqualTo(itemPrice);
    }

    @Test
    @Order(1)
    @DisplayName("全链闭环：渠道支付入担保 → 发货 → 仲裁(举证/裁决/退货/执行) → 终态唯一 → 队列命令真实出账")
    void arbitrationRefundFullChainOnRealDatabase() {
        long tenant = TENANT;
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        ActiveTenant buyerActor = actor(buyer, ActorRole.STUDENT);
        ActiveTenant sellerActor = actor(seller, ActorRole.STUDENT);
        ActiveTenant adminActor = actor(PublicId.random(), ActorRole.SCHOOL_ADMIN);

        // 资金侧账户：平台备付金 + 担保户 + 买卖双方钱包（退款入买家钱包）。
        LedgerAccount buyerWallet = ledgerStore.openAccount(LedgerAccount.open(ids.next(), tenant,
                LedgerAccountType.USER_WALLET, buyer, "CNY"));
        LedgerAccount escrow = ledgerStore.openAccount(LedgerAccount.openPlatformAccount(ids.next(), tenant,
                LedgerAccountType.PLATFORM_ESCROW,
                com.feige.v2.money.domain.ledger.AccountNature.LIABILITY, "CNY"));
        ledgerStore.openAccount(LedgerAccount.openPlatformAccount(ids.next(), tenant,
                LedgerAccountType.USER_WALLET, com.feige.v2.money.domain.ledger.AccountNature.ASSET, "CNY"));

        // ① 二手下单：商品走真实发布链路（库存行由发布落初值，不再手工 INSERT 遮蔽发布→库存→下单闭环）。
        PublicId listingId = publishSingleUnit(sellerActor, tenant, "九成新材料", PRICE, "it-chain-pub-").listingId();
        SecondhandOrder placed = trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(
                        tenant, listingId, seller, buyer, "九成新材料", PRICE, 1, "trace-chain", null, null),
                buyerActor, IdempotencyKey.of("it-chain-" + listingId.value().substring(0, 8)));
        assertThat(placed.orderState()).isEqualTo(TradeOrderState.RESERVED);

        // ② 渠道收款（biz 归属=这张二手单）：money 侧捕获后 escrow 持有全额。
        PaymentApplicationService.CreatePaymentResult payment = moneyPayments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(tenant, buyer, buyerWallet.accountId(),
                        escrow.accountId(), MERCHANT, PaymentChannel.WECHAT, PRICE, "SECONDHAND",
                        placed.orderId(), IdempotencyKey.of("it-chain-pay-" + UUID.randomUUID()),
                        "trace-chain-pay"));
        moneyPayments.invokeChannelCreate(payment.paymentOrderId());
        PaymentOrder latest = moneyPayments.requireOrder(payment.paymentOrderId());
        moneyPayments.handleCallback(new PaymentGatewayPort.ChannelCallback(latest.tenantId(),
                latest.orderId(), latest.channel(), latest.channelTransactionId(), MERCHANT, latest.amount(),
                PaymentGatewayPort.ChannelPayOutcome.PAID, java.time.Instant.now(),
                "notify-" + latest.orderId(), "digest-" + latest.orderId(), "raw-" + latest.orderId(),
                "sig-chain-valid"));
        assertThat(balance(escrow.accountId())).as("渠道支付捕获后 escrow 持有全额").isEqualTo(PRICE);

        // ③ 交易域消费支付成功通知：订单进入已付款、担保已锁定。
        SecondhandOrder paid = trades.consumePaymentSucceeded(new TradeApplicationService.PaymentSucceededNotice(
                tenant, placed.orderId(), payment.paymentOrderId(), PRICE, "payment-msg-1", "t"));
        assertThat(paid.paymentState().name()).isEqualTo("PAID");
        assertThat(paid.escrowState()).isEqualTo(TradeEscrowState.HELD);

        // ④ 发货 → 仲裁退款链（买家申请 → 举证 → 管理员裁决全额 → 卖家退货 → 执行裁决）。
        SecondhandOrder shipped = trades.ship(new TradeApplicationService.ShipOrder(tenant, placed.orderId(),
                "SF", "SF-CHAIN-1", null, null, "t"), sellerActor);
        assertThat(shipped.orderState()).isEqualTo(TradeOrderState.SHIPPED);

        SecondhandOrder filed = trades.fileArbitration(new TradeApplicationService.FileArbitration(tenant,
                shipped.orderId(), seller, "卖家描述不符，要求全额退款", "t"), buyerActor);
        PublicId caseId = filed.arbitrations().get(0).caseId();
        PublicId evidenceMediaId = PublicId.random();
        var mediaRepository = new com.feige.v2.infrastructure.db.platform.JooqMediaObjectRepository(dsl);
        assertThat(mediaRepository.insert(com.feige.v2.platform.media.MediaObject.fresh(evidenceMediaId,
                tenant, buyer, "media/" + evidenceMediaId.value() + ".jpg",
                com.feige.v2.platform.media.MediaType.IMAGE_JPEG, 1024L, "aa".repeat(32),
                java.time.Instant.now()).approved(java.time.Instant.now()))).isTrue();
        trades.submitArbitrationEvidence(new TradeApplicationService.SubmitArbitrationEvidence(tenant,
                filed.orderId(), caseId, evidenceMediaId.value(), "实物照片", "t"), buyerActor);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_arbitration_evidence_media "
                        + "WHERE tenant_id=? AND order_id=? AND media_id=?", Integer.class, tenant,
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(filed.orderId().uuid()),
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(evidenceMediaId.uuid())))
                .as("案卷密文中的媒体 ID 必须有同事务可查询的引用").isEqualTo(1);
        PublicId sellerMediaId = PublicId.random();
        assertThat(mediaRepository.insert(com.feige.v2.platform.media.MediaObject.fresh(sellerMediaId,
                tenant, seller, "media/" + sellerMediaId.value() + ".jpg",
                com.feige.v2.platform.media.MediaType.IMAGE_JPEG, 1024L, "bb".repeat(32),
                java.time.Instant.now()).approved(java.time.Instant.now()))).isTrue();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> trades.submitArbitrationEvidence(
                new TradeApplicationService.SubmitArbitrationEvidence(tenant, filed.orderId(), caseId,
                        sellerMediaId.value(), "借用卖家图片", "t"), buyerActor))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_arbitration_evidence_media "
                        + "WHERE tenant_id=? AND order_id=?", Integer.class, tenant,
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(filed.orderId().uuid())))
                .as("他人媒体拒绝后不新增案卷引用").isEqualTo(1);
        byte[] orderKey = com.feige.v2.infrastructure.db.UuidBytes.toBytes(filed.orderId().uuid());
        jdbc.update("DELETE FROM secondhand_arbitration_evidence_media WHERE order_id=?", orderKey);
        jdbc.update("UPDATE secondhand_order_arbitration SET evidence_media_index_complete=0 WHERE order_id=?",
                orderKey);
        var projectionWorker = new com.feige.v2.bootstrap.event.SecondhandArbitrationProjectionWorker(
                dsl, new com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderRepository(dsl, cipher),
                new com.feige.v2.infrastructure.db.commerce.JooqTimeoutFailureLedger(dsl),
                new com.feige.v2.commerce.port.TimeoutFailureLedger.Policy(2, Duration.ofSeconds(1),
                        Duration.ofMinutes(1)), TimeProvider.system(), new JooqUnitOfWork(dsl), 200);
        projectionWorker.tick();
        assertThat(jdbc.queryForObject("SELECT evidence_media_index_complete FROM secondhand_order_arbitration "
                        + "WHERE order_id=?", Boolean.class, orderKey)).as("旧案卷索引回填完成后解除全局阻断")
                .isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_arbitration_evidence_media "
                        + "WHERE order_id=? AND media_id=?", Integer.class, orderKey,
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(evidenceMediaId.uuid())))
                .as("回填必须先恢复媒体引用，再解除阻断").isEqualTo(1);
        trades.ruleArbitration(new TradeApplicationService.RuleArbitration(tenant, filed.orderId(), caseId,
                ArbitrationCase.Ruling.REFUND_FULL, PRICE, "ARB-2026-CHAIN-0001", "支持全额退款", "t"), adminActor);
        trades.returnGoods(new TradeApplicationService.ReturnGoods(tenant, filed.orderId(), null, "t"),
                sellerActor);

        SettlementSubmission submission = trades.executeArbitration(new TradeApplicationService.ExecuteArbitration(
                tenant, filed.orderId(), caseId, "按裁决退款", "t"), adminActor).orElseThrow();
        assertThat(submission.outcome()).as("裁决命令被资金上下文受理入队").isEqualTo(Outcome.ACCEPTED);
        assertThat(submission.command().businessEventId())
                .isEqualTo(filed.orderId().value() + ":ESCROW_REFUND:" + caseId.value());
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce_settlement_command WHERE business_event_id = ?", Integer.class,
                submission.command().businessEventId())).as("裁决命令真实落库队列表").isEqualTo(1);

        // ⑤ 退款回执：订单进唯一终态；重复执行裁决被拒；回执重放纯幂等（版本不变）。
        SecondhandOrder refunded = trades.confirmRefund(new TradeApplicationService.RefundReceipt(tenant,
                filed.orderId(), caseId, PRICE, "refund-msg-1", "t"));
        assertThat(refunded.paymentState().name()).isEqualTo("REFUNDED_FULL");
        assertThat(refunded.escrowState()).isEqualTo(TradeEscrowState.REFUNDED);
        assertThat(refunded.orderState()).isEqualTo(TradeOrderState.CANCELLED);
        assertThat(refunded.terminal()).isTrue();

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> trades.executeArbitration(
                        new TradeApplicationService.ExecuteArbitration(tenant, filed.orderId(), caseId,
                                "重复执行", "t"), adminActor))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TRADE_STATE_TRANSITION_DENIED);
        SecondhandOrder replayed = trades.confirmRefund(new TradeApplicationService.RefundReceipt(tenant,
                filed.orderId(), caseId, PRICE, "refund-msg-2", "t"));
        assertThat(replayed.version()).isEqualTo(refunded.version());

        // ⑥ 资金域消费队列里的裁决命令（生产由 worker 驱动，此处直调同一入口）：
        //    escrow 真实出账、买家钱包真实回款——commerce 命令形状与 money 执行器跨上下文兼容。
        SettlementApplicationService.SettlementResult refundResult =
                moneySettlements.settle(submission.command(), PublicId.random());
        assertThat(refundResult.fundsMovedNow()).as("裁决退款真实出账一次").isTrue();
        assertThat(balance(escrow.accountId())).as("退款出账后 escrow 归零").isEqualTo(Money.ofCnyMinor(0L));
        assertThat(balance(buyerWallet.accountId())).as("退款回款到买家钱包").isEqualTo(PRICE);
    }

    @Test
    @Order(2)
    @DisplayName("管理员强制完成（带审批引用）→ 放款结算：超时单安全出账，佣金留存担保户")
    void adminForceCompleteReleasesEscrowWithCommission() {
        long tenant = 9502L;
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        ActiveTenant buyerActor = actor(buyer, ActorRole.STUDENT, tenant);
        ActiveTenant sellerActor = actor(seller, ActorRole.STUDENT, tenant);
        ActiveTenant adminActor = actor(PublicId.random(), ActorRole.SCHOOL_ADMIN, tenant);
        LedgerAccount buyerWallet = openWallet(tenant, buyer);
        LedgerAccount sellerWallet = openWallet(tenant, seller);
        LedgerAccount escrow = openPlatformEscrow(tenant);
        openPlatformCash(tenant);

        // 商品走真实发布链路：库存行由发布落初值，listingId 不再随机预生成。
        PublicId listingId = publishSingleUnit(sellerActor, tenant, "强制完成商品", PRICE, "it-force-pub-").listingId();
        SecondhandOrder placed = trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(
                        tenant, listingId, seller, buyer, "强制完成商品", PRICE, 1, "trace-force", null, null),
                buyerActor, IdempotencyKey.of("it-force-" + listingId.value().substring(0, 8)));

        PaymentApplicationService.CreatePaymentResult payment = moneyPayments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(tenant, buyer, buyerWallet.accountId(),
                        escrow.accountId(), "156009502", PaymentChannel.WECHAT, PRICE, "SECONDHAND",
                        placed.orderId(), IdempotencyKey.of("it-force-pay-" + UUID.randomUUID()),
                        "trace-force-pay"));
        moneyPayments.invokeChannelCreate(payment.paymentOrderId());
        PaymentOrder latest = moneyPayments.requireOrder(payment.paymentOrderId());
        moneyPayments.handleCallback(new PaymentGatewayPort.ChannelCallback(latest.tenantId(),
                latest.orderId(), latest.channel(), latest.channelTransactionId(), "156009502", latest.amount(),
                PaymentGatewayPort.ChannelPayOutcome.PAID, java.time.Instant.now(),
                "notify-" + latest.orderId(), "digest-" + latest.orderId(), "raw-" + latest.orderId(),
                "sig-force-valid"));
        trades.consumePaymentSucceeded(new TradeApplicationService.PaymentSucceededNotice(
                tenant, placed.orderId(), payment.paymentOrderId(), PRICE, "payment-force-1", "t"));
        trades.ship(new TradeApplicationService.ShipOrder(tenant, placed.orderId(), "SF", "SF-FORCE-1",
                null, null, "t"), sellerActor);

        // 强制完成：管理员带审批引用走确认收货同一入口（审批引用缺失会被拒绝）。
        SecondhandOrder completed = trades.confirmReceipt(new TradeApplicationService.ConfirmReceipt(tenant,
                placed.orderId(), "APPROVAL-FORCE-0001", "超时未收货，运营强制完成", "t"), adminActor);
        assertThat(completed.orderState()).isEqualTo(TradeOrderState.COMPLETED);
        assertThat(completed.escrowState()).isEqualTo(TradeEscrowState.RELEASE_READY);

        SettlementSubmission release = trades.releaseEscrow(new TradeApplicationService.ReleaseEscrow(tenant,
                placed.orderId(), null, "t"), sellerActor);
        assertThat(release.outcome()).as("放款命令被资金上下文受理入队").isEqualTo(Outcome.ACCEPTED);
        Money net = release.command().amount();
        assertThat(net.isPositive()).as("放款净额为正").isTrue();
        assertThat(net.isGreaterThan(PRICE)).as("放款净额不超过担保额").isFalse();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce_settlement_command WHERE business_event_id = ?", Integer.class,
                release.command().businessEventId())).as("放款命令真实落库队列表").isEqualTo(1);

        SettlementApplicationService.SettlementResult result =
                moneySettlements.settle(release.command(), PublicId.random());
        assertThat(result.fundsMovedNow()).as("放款真实出账一次").isTrue();
        assertThat(balance(sellerWallet.accountId())).as("卖家钱包到账净额").isEqualTo(net);
        assertThat(balance(escrow.accountId())).as("佣金余额留存担保户").isEqualTo(PRICE.subtract(net));

        SecondhandOrder settled = trades.recordSettlementResult(new TradeApplicationService.SettlementReceipt(
                tenant, placed.orderId(), release.command().businessEventId(), true, "结算回执", "t",
                net, sellerWallet.accountId()));
        assertThat(settled.settlementState().name()).isEqualTo("SETTLED");
    }

    @Test
    @Order(3)
    @DisplayName("仲裁队列读端口在真库上解出订单（星号查询曾把 created_at 当 Timestamp 强转，管理端 500）")
    void disputeQueueReadPortMapsTimestampColumnsOnRealDatabase() throws Exception {
        long tenant = 9504L;
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        ActiveTenant buyerActor = actor(buyer, ActorRole.STUDENT, tenant);
        ActiveTenant sellerActor = actor(seller, ActorRole.STUDENT, tenant);
        LedgerAccount buyerWallet = openWallet(tenant, buyer);
        LedgerAccount escrow = openPlatformEscrow(tenant);
        openPlatformCash(tenant);

        PublicId listingId = publishSingleUnit(sellerActor, tenant, "队列读端口商品", PRICE, "it-queue-pub-").listingId();
        SecondhandOrder placed = trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(
                        tenant, listingId, seller, buyer, "队列读端口商品", PRICE, 1, "trace-queue", null, null),
                buyerActor, IdempotencyKey.of("it-queue-" + listingId.value().substring(0, 8)));

        PaymentApplicationService.CreatePaymentResult payment = moneyPayments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(tenant, buyer, buyerWallet.accountId(),
                        escrow.accountId(), "156009504", PaymentChannel.WECHAT, PRICE, "SECONDHAND",
                        placed.orderId(), IdempotencyKey.of("it-queue-pay-" + UUID.randomUUID()),
                        "trace-queue-pay"));
        moneyPayments.invokeChannelCreate(payment.paymentOrderId());
        PaymentOrder latest = moneyPayments.requireOrder(payment.paymentOrderId());
        moneyPayments.handleCallback(new PaymentGatewayPort.ChannelCallback(latest.tenantId(),
                latest.orderId(), latest.channel(), latest.channelTransactionId(), "156009504", latest.amount(),
                PaymentGatewayPort.ChannelPayOutcome.PAID, java.time.Instant.now(),
                "notify-" + latest.orderId(), "digest-" + latest.orderId(), "raw-" + latest.orderId(),
                "sig-queue-valid"));
        trades.consumePaymentSucceeded(new TradeApplicationService.PaymentSucceededNotice(
                tenant, placed.orderId(), payment.paymentOrderId(), PRICE, "payment-msg-queue", "t"));
        SecondhandOrder shipped = trades.ship(new TradeApplicationService.ShipOrder(tenant, placed.orderId(),
                "SF", "SF-QUEUE-1", null, null, "t"), sellerActor);
        SecondhandOrder filed = trades.fileArbitration(new TradeApplicationService.FileArbitration(tenant,
                shipped.orderId(), seller, "队列读端口回归：商品与描述不符", "t"), buyerActor);

        var repository = new com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderRepository(dsl, cipher);
        var port = new com.feige.v2.infrastructure.db.commerce.JooqDisputeQueueReadPort(dsl, repository);
        var page = port.pageWithArbitrations(tenant, null, 20);

        assertThat(page.items()).as("有仲裁档的订单必须在队列里出现").extracting(SecondhandOrder::orderId)
                .containsExactly(filed.orderId());
        SecondhandOrder row = page.items().get(0);
        assertThat(row.createdAt()).as("created_at 必须解成 Instant（旧星号实现此处 ClassCastException）")
                .isNotNull();
        assertThat(row.orderState()).isEqualTo(TradeOrderState.SHIPPED);
        var errand = PublicId.random();
        var key = com.feige.v2.infrastructure.db.UuidBytes.toBytes(errand.uuid());
        var sourceKey = com.feige.v2.infrastructure.db.UuidBytes.toBytes(filed.orderId().uuid());
        var now = java.time.Instant.parse("2026-10-01T00:00:00Z");
        dsl.execute("""
                insert into errand_order(id,tenant_id,order_no,requester_id,campus_id,required_rider_tier,
                  distance_meters,service_window_start,service_window_end,service_type,fee_minor,paid_minor,
                  refunded_minor,currency,pickup_point,deliver_to_point,order_state,payment_state,settlement_state,
                  source_kind,source_order_id,version,created_at,updated_at)
                values (?,?,?,?,?,1,100,utc_timestamp(),utc_timestamp(),'DELIVERY',100,0,0,'CNY','a','b',
                  'UNPAID','UNPAID','NOT_SETTLED','SECONDHAND_ORDER',?,1,utc_timestamp(),utc_timestamp())
                """,key,tenant,errand.value(),key,key,sourceKey);
        var risks = new com.feige.v2.infrastructure.db.commerce.JooqErrandRiskSignalRepository(dsl,Duration.ofMinutes(5));
        assertThat(risks.signals(tenant,errand,now)).extracting(signal -> signal.factState())
                .containsExactly("SOURCE_DISPUTE_OPEN");
        verifyBatch(risks, tenant, errand, now);
        var ledger = new com.feige.v2.infrastructure.db.commerce.JooqTimeoutFailureLedger(dsl);
        var policy = new com.feige.v2.commerce.port.TimeoutFailureLedger.Policy(1, Duration.ofSeconds(2), Duration.ofMinutes(1));
        var clock = com.feige.v2.kernel.time.TimeProvider.mutable(now);
        var worker = new com.feige.v2.bootstrap.event.SecondhandArbitrationProjectionWorker(
                dsl, repository, ledger, policy, clock, new JooqUnitOfWork(dsl), 100);
        String table = "secondhand_order_arbitration";
        byte[] openDoc = jdbc.queryForObject("select arbitrations_ciphertext from " + table + " where order_id=?",byte[].class,sourceKey);
        trades.ruleArbitration(new TradeApplicationService.RuleArbitration(tenant, filed.orderId(),
                filed.arbitrations().getFirst().caseId(), ArbitrationCase.Ruling.DISMISS_CLAIM,
                null, "ARB-QUEUE-1", "驳回", "t"), actor(PublicId.random(),ActorRole.SCHOOL_ADMIN,tenant));
        assertThat(risks.signals(tenant,errand,now)).isEmpty();
        assertThat(jdbc.queryForObject("select has_unexecuted_case from " + table + " where order_id=?",
                Boolean.class, sourceKey)).as("RULED 待执行案必须保留消息证据").isTrue();
        byte[] closedDoc = jdbc.queryForObject("select arbitrations_ciphertext from " + table + " where order_id=?",byte[].class,sourceKey);
        jdbc.update("update " + table + " set has_open_case=null,open_case_document_sha256=null where order_id=?",sourceKey);
        assertThat(risks.signals(tenant,errand,now)).extracting(signal -> signal.factState()).containsExactly("SOURCE_FACTS_UNCONFIRMED");
        worker.tick();
        assertThat(risks.signals(tenant,errand,now)).isEmpty();
        jdbc.update("update " + table + " set arbitrations_ciphertext=? where order_id=?",openDoc,sourceKey);
        assertThat(risks.signals(tenant,errand,now)).extracting(signal -> signal.factState()).containsExactly("SOURCE_FACTS_UNCONFIRMED");
        worker.tick();
        worker.tick();
        assertThat(risks.signals(tenant,errand,now)).extracting(signal -> signal.factState()).containsExactly("SOURCE_DISPUTE_OPEN");
        jdbc.update("update " + table + " set tenant_id=tenant_id+1 where order_id=?",sourceKey);
        assertThat(risks.signals(tenant,errand,now)).isEmpty();
        jdbc.update("update " + table + " set tenant_id=?,arbitrations_ciphertext=? where order_id=?",tenant,new byte[]{1,2,3},sourceKey);
        worker.tick();
        worker.tick();
        assertThat(risks.signals(tenant,errand,now)).extracting(signal -> signal.factState()).containsExactly("SOURCE_FACTS_UNCONFIRMED");
        assertThat(ledger.notDue("SECONDHAND_CASE_PROJECTION",
                com.feige.v2.commerce.port.TimeoutFailureLedger.AggregateType.SECONDHAND_ORDER, java.util.List.of(filed.orderId()),now)).contains(filed.orderId());
        assertThat(ledger.deadLetterCount()).isOne();
        jdbc.update("update " + table + " set arbitrations_ciphertext=? where order_id=?",openDoc,sourceKey);
        trades.ruleArbitration(new TradeApplicationService.RuleArbitration(tenant,filed.orderId(),
                filed.arbitrations().getFirst().caseId(),ArbitrationCase.Ruling.DISMISS_CLAIM,null,
                "ARB-QUEUE-2","再次复核","t"),actor(PublicId.random(),ActorRole.SCHOOL_ADMIN,tenant));
        clock.advance(Duration.ofMinutes(5));
        worker.tick();
        worker.tick();
        assertThat(risks.signals(tenant,errand,now)).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from commerce_timeout_failure where aggregate_id=?",Integer.class,sourceKey))
                .as("healthy writer recovery clears the old failure").isZero();
        assertThat(ledger.deadLetterCount()).isZero();
        // A document replacement between decrypt and conditional UPDATE must win.
        jdbc.update("update " + table + " set has_open_case=null where order_id=?",sourceKey);
        var swapped = new java.util.concurrent.atomic.AtomicBoolean();
        var racing = dsl.configuration().deriveAppending(new org.jooq.impl.DefaultExecuteListenerProvider(
                new org.jooq.impl.DefaultExecuteListener() {
                    @Override public void executeStart(org.jooq.ExecuteContext ctx) {
                        if (ctx.sql().contains("update secondhand_order_arbitration d set") && swapped.compareAndSet(false,true))
                            jdbc.update("update secondhand_order_arbitration set arbitrations_ciphertext=? where order_id=?",openDoc,sourceKey);
                    }
                }));
        var restarted = new com.feige.v2.bootstrap.event.SecondhandArbitrationProjectionWorker(
                DSL.using(racing), repository, ledger, policy, clock,
                new JooqUnitOfWork(DSL.using(racing)), 1);
        for (int i = 0; i < 100 && !swapped.get(); i++) restarted.tick();
        assertThat(swapped.get()).isTrue();
        assertThat(risks.signals(tenant,errand,now)).extracting(signal -> signal.factState()).containsExactly("SOURCE_FACTS_UNCONFIRMED");
        for (int i = 0; i < 100 && risks.signals(tenant,errand,now).stream()
                .noneMatch(signal -> "SOURCE_DISPUTE_OPEN".equals(signal.factState())); i++) restarted.tick();
        assertThat(risks.signals(tenant,errand,now)).extracting(signal -> signal.factState()).containsExactly("SOURCE_DISPUTE_OPEN");
        for (String migration : new String[]{"rollback/U202__secondhand_arbitration_projection.sql",
                "V202__secondhand_arbitration_projection.sql"}) {
            try(var stream = getClass().getResourceAsStream("/db/migration/"+migration)) {
                jdbc.execute(new String(java.util.Objects.requireNonNull(stream).readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
            }
            assertThat(jdbc.queryForObject("select arbitrations_ciphertext from "+table+" where order_id=?",byte[].class,sourceKey))
                    .containsExactly(openDoc);
        }
        assertThat(risks.signals(tenant,errand,now)).extracting(signal -> signal.factState()).containsExactly("SOURCE_FACTS_UNCONFIRMED");
        verifyPhysicalPageBudget(repository,policy,clock);
        assertThat(row.arbitrations()).as("仲裁案卷随行返回").hasSize(1);
    }

    // ------------------------------------------------------------------ 夹具

    private void verifyPhysicalPageBudget(com.feige.v2.commerce.port.SecondhandOrderRepository repository,
            com.feige.v2.commerce.port.TimeoutFailureLedger.Policy policy, com.feige.v2.kernel.time.TimeProvider clock) {
        var ids = new java.util.ArrayList<PublicId>();
        for(int i=0;i<9;i++) {
            var id=PublicId.random(); ids.add(id);
            byte[] key=com.feige.v2.infrastructure.db.UuidBytes.toBytes(id.uuid());
            jdbc.update("insert into secondhand_order_arbitration(order_id,tenant_id,arbitrations_ciphertext,updated_at,has_open_case,open_case_document_sha256) values (?,9991,?,utc_timestamp(),false,unhex(sha2(?,256)))",
                    key,key,key);
        }
        var calls = new java.util.ArrayList<java.util.List<PublicId>>();
        var ledger = org.mockito.Mockito.mock(com.feige.v2.commerce.port.TimeoutFailureLedger.class);
        org.mockito.Mockito.when(ledger.notDue(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyCollection(),org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> {
            java.util.Collection<PublicId> batch = invocation.getArgument(2);
            calls.add(java.util.List.copyOf(batch));
            if(calls.size()==1) throw new IllegalStateException("lookup failed");
            return java.util.Set.of();
        });
        org.mockito.Mockito.doThrow(new IllegalStateException("clear unavailable")).when(ledger)
                .clear(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        try(var context = new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource(
                    "test",java.util.Map.of("feige.v2.commerce.timeout.batch-size",2)));
            context.registerBean(org.jooq.DSLContext.class, () -> dsl);
            context.registerBean(com.feige.v2.commerce.port.SecondhandOrderRepository.class, () -> repository);
            context.registerBean(com.feige.v2.commerce.port.TimeoutFailureLedger.class, () -> ledger);
            context.registerBean(com.feige.v2.commerce.port.TimeoutFailureLedger.Policy.class, () -> policy);
            context.registerBean(com.feige.v2.kernel.time.TimeProvider.class, () -> clock);
            context.registerBean(com.feige.v2.kernel.tx.UnitOfWork.class, () -> new JooqUnitOfWork(dsl));
            context.register(com.feige.v2.bootstrap.event.SecondhandArbitrationProjectionWorker.class);
            context.refresh();
            var worker = context.getBean(com.feige.v2.bootstrap.event.SecondhandArbitrationProjectionWorker.class);
            for(int i=0;i<6;i++) worker.tick();
            assertThat(calls).allSatisfy(page -> assertThat(page.size()).isLessThanOrEqualTo(2));
            assertThat(calls.stream().flatMap(java.util.Collection::stream).toList()).containsAll(ids);
            assertThat(calls.get(0)).doesNotContainAnyElementsOf(calls.get(1));
        }
        String plan=jdbc.queryForObject("explain format=tree select tenant_id,order_id from secondhand_order_arbitration force index(primary) where order_id>? order by order_id limit 2",
                String.class,com.feige.v2.infrastructure.db.UuidBytes.toBytes(ids.getFirst().uuid()));
        assertThat(plan).containsIgnoringCase("index range scan").containsIgnoringCase("PRIMARY");
    }

    private void verifyBatch(com.feige.v2.infrastructure.db.commerce.JooqErrandRiskSignalRepository risks,
            long tenant, PublicId errand, java.time.Instant now) {
        var queries = new java.util.concurrent.atomic.AtomicInteger();
        var config = dsl.configuration().deriveAppending(new org.jooq.impl.DefaultExecuteListenerProvider(
                new org.jooq.impl.DefaultExecuteListener() {
                    @Override public void executeStart(org.jooq.ExecuteContext context) { queries.incrementAndGet(); }
                }));
        var counted = new com.feige.v2.infrastructure.db.commerce.JooqErrandRiskSignalRepository(
                DSL.using(config), Duration.ofMinutes(5));
        for(int n : new int[]{20,100}) {
            var keys = new java.util.ArrayList<com.feige.v2.commerce.port.ErrandRiskSignalRepository.Candidate>();
            keys.add(new com.feige.v2.commerce.port.ErrandRiskSignalRepository.Candidate(tenant, errand));
            keys.add(new com.feige.v2.commerce.port.ErrandRiskSignalRepository.Candidate(tenant+1, errand));
            while(keys.size()<n) keys.add(new com.feige.v2.commerce.port.ErrandRiskSignalRepository.Candidate(tenant,PublicId.random()));
            queries.set(0);
            var result = counted.signalsFor(keys,now);
            assertThat(queries.get()).isOne();
            assertThat(result).hasSize(n);
            assertThat(result.get(keys.getFirst())).isEqualTo(risks.signals(tenant,errand,now));
            assertThat(result.get(keys.get(1))).isEmpty();
            assertThat(result.get(keys.getLast())).isEmpty();
        }
    }

    private ActiveTenant actor(PublicId actorId, ActorRole role) {
        return actor(actorId, role, TENANT);
    }

    private ActiveTenant actor(PublicId actorId, ActorRole role, long tenant) {
        return new ActiveTenant(actorId, tenant, tenant, role, 1L, Set.of());
    }

    /**
     * 发布单件在售商品：库存行由发布链路落初值（{@code publish} 内部 {@code ensureStock}），
     * 全链用例因此真库覆盖"发布→库存→下单"，不再手工 INSERT 遮蔽发布侧。
     */
    private com.feige.v2.commerce.domain.trade.SecondhandListing publishSingleUnit(
            ActiveTenant sellerActor, long tenant, String title, Money price, String keyPrefix) {
        return listings.publish(sellerActor,
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing(
                        tenant, title, "IT 全链夹具商品",
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel.GOOD,
                        price, null, java.util.List.of(),
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy.DM_ONLY, false, null, null, null),
                com.feige.v2.contracts.idempotency.IdempotencyKey.of(keyPrefix
                        + sellerActor.actorId().value().substring(0, 8)));
    }

    private LedgerAccount openWallet(long tenant, PublicId owner) {
        return ledgerStore.openAccount(LedgerAccount.open(ids.next(), tenant, LedgerAccountType.USER_WALLET,
                owner, "CNY"));
    }

    private LedgerAccount openPlatformEscrow(long tenant) {
        return ledgerStore.openAccount(LedgerAccount.openPlatformAccount(ids.next(), tenant,
                LedgerAccountType.PLATFORM_ESCROW,
                com.feige.v2.money.domain.ledger.AccountNature.LIABILITY, "CNY"));
    }

    private LedgerAccount openPlatformCash(long tenant) {
        return ledgerStore.openAccount(LedgerAccount.openPlatformAccount(ids.next(), tenant,
                LedgerAccountType.USER_WALLET,
                com.feige.v2.money.domain.ledger.AccountNature.ASSET, "CNY"));
    }

    private Money balance(PublicId accountId) {
        return ledgerStore.balancesOf(java.util.List.of(new com.feige.v2.money.domain.ledger.AccountSlot(
                        accountId, LedgerBalanceSlot.AVAILABLE)))
                .get(new com.feige.v2.money.domain.ledger.AccountSlot(accountId, LedgerBalanceSlot.AVAILABLE))
                .balance();
    }

    /** 真库之外的唯一替身：渠道是外部系统，这里只脚本化"受理"。 */
    private static final class StubGateway implements PaymentGatewayPort {

        @Override
        public boolean supports(PaymentChannel channel) {
            return true;
        }

        @Override
        public boolean verifySignature(PaymentGatewayPort.ChannelCallback callback) {
            return true;
        }

        @Override
        public PaymentGatewayPort.CheckoutTicket createPayment(PaymentOrder order) {
            return new PaymentGatewayPort.CheckoutTicket(order.orderId().value(), order.expiresAt(),
                    java.util.Map.of("prepayId", "PREPAY-CHAIN-IT"));
        }

        @Override
        public PaymentGatewayPort.PaymentStatus queryPayment(PaymentOrder order) {
            return new PaymentGatewayPort.PaymentStatus(PaymentGatewayPort.ChannelPayOutcome.PENDING, null, null,
                    null);
        }

        @Override
        public PaymentGatewayPort.RefundReceipt refund(RefundOrder refund) {
            return PaymentGatewayPort.RefundReceipt.unknown();
        }

        @Override
        public PaymentGatewayPort.RefundReceipt queryRefund(String outRefundNo) {
            throw new UnsupportedOperationException("IT 网关替身不触发退款查询");
        }

        @Override
        public PaymentGatewayPort.RefundReceipt refundLatePayment(PaymentOrder order) {
            throw new UnsupportedOperationException("IT 网关替身不触发晚付退款");
        }

        @Override
        public PaymentGatewayPort.StatementPage fetchStatement(PaymentChannel channel, String merchantId,
                                                              java.time.LocalDate statementDate, String cursor) {
            throw new UnsupportedOperationException("IT 网关替身不触发账单拉取");
        }
    }
}
