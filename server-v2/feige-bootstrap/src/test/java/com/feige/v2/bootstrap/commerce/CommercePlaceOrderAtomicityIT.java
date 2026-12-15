package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.bootstrap.event.SecondhandSaleReminderWorker;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing;
import com.feige.v2.commerce.application.SecondhandListingApplicationService.ListingPage;
import com.feige.v2.commerce.domain.policy.SecondhandHomeDisplay;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.commerce.application.SecondhandTradeNodeSettingsService;
import com.feige.v2.commerce.config.CommerceConfiguration;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.policy.SecondhandPaymentRoute;
import com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandFeeSnapshotRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandGlobalSettingRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingRepository;
import com.feige.v2.infrastructure.db.commerce.JooqCommerceNotifier;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderTermsAdapter;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderListingSnapshotRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderImageRetentionRepository;
import com.feige.v2.infrastructure.db.platform.JooqAgreementDocumentRepository;
import com.feige.v2.infrastructure.db.platform.JooqMediaObjectRepository;
import com.feige.v2.infrastructure.db.platform.JooqAgreementActionPolicyRepository;
import com.feige.v2.infrastructure.db.platform.JooqNotificationFactGateway;
import com.feige.v2.platform.notification.PlatformNotificationInboxService;
import com.feige.v2.platform.operation.AgreementService;
import com.feige.v2.platform.operation.AgreementActionPolicy;
import com.feige.v2.platform.operation.AgreementActionPolicyService;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandTradeNodeSettingsRepository;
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
    private static com.feige.v2.commerce.port.SecondhandOfferRepository offerRows;
    private static com.feige.v2.commerce.application.SecondhandListingApplicationService listings;
    private static JooqSecondhandOrderRepository orders;
    private static JooqSecondhandFeeSnapshotRepository feeSnapshots;
    private static JooqSecondhandGlobalSettingRepository globalSettings;
    private static JooqSecondhandListingRepository listingRows;
    private static com.feige.v2.commerce.application.SecondhandRestockSubscriptionService restock;
    private static com.feige.v2.commerce.application.SecondhandOfferApplicationService offerService;
    private static JooqCommerceNotifier notifications;
    private static JooqNotificationFactGateway inboxRows;
    private static JooqSecondhandTradeNodeSettingsRepository tradeNodeSettings;
    private static AgreementService agreements;
    private static AgreementActionPolicyService policies;
    private static JooqUnitOfWork transactions;
    private static JooqMediaObjectRepository mediaRows;

    @AfterEach
    void resetImageRetentionPolicyFixture() {
        if (jdbc != null) jdbc.update("DELETE FROM secondhand_order_image_retention_settings WHERE tenant_id=?", TENANT);
        if (trades != null) trades.setOrderImageRetentionSettings(tenantId ->
                com.feige.v2.commerce.domain.policy.SecondhandOrderImageRetentionSettings.DEFAULTS);
    }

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
        orders = new JooqSecondhandOrderRepository(dsl, cipher);
        feeSnapshots = new JooqSecondhandFeeSnapshotRepository(dsl);
        globalSettings = new JooqSecondhandGlobalSettingRepository(dsl);
        listingRows = new JooqSecondhandListingRepository(dsl, cipher);
        notifications = new JooqCommerceNotifier(dsl, cipher);
        inboxRows = new JooqNotificationFactGateway(dsl, cipher);
        tradeNodeSettings = new JooqSecondhandTradeNodeSettingsRepository(dsl);
        tradeNodeSettings.saveVersioned(TENANT, SecondhandTradeNodeSettings.of(7, 48, 2), PublicId.random(),
                time.now(), 0);
        var unitOfWork = new JooqUnitOfWork(dsl);
        transactions = unitOfWork;
        agreements = new AgreementService(new JooqAgreementDocumentRepository(dsl, unitOfWork), time);
        policies = new AgreementActionPolicyService(new JooqAgreementActionPolicyRepository(dsl), agreements, time);
        var configuration = CommerceConfiguration.productionDefaults(PublicId.random());
        var services = configuration.compose(V4CommercePortBundles.full(dsl, cipher, time, event -> {
        }), unitOfWork);
        trades = services.trades();
        trades.setCheckoutQuoteSigner(new com.feige.v2.commerce.application.SecondhandCheckoutQuoteSigner(CIPHER_KEY));
        trades.setOrderTerms(new JooqSecondhandOrderTermsAdapter(dsl, agreements));
        trades.setListingSnapshots(new JooqSecondhandOrderListingSnapshotRepository(dsl, cipher));
        mediaRows = new JooqMediaObjectRepository(dsl);
        trades.setTradeNodeSettings(new SecondhandTradeNodeSettingsService(tradeNodeSettings));
        listings = services.listings();
        listings.setHomeCursor(new CursorCodec(CIPHER_KEY, Duration.ofMinutes(10)));
        offerRows = new com.feige.v2.infrastructure.db.commerce.JooqSecondhandOfferRepository(dsl);
        listings.setSecondhandOffers(offerRows);
        var stock = new com.feige.v2.infrastructure.db.commerce.JooqReservationRepository(dsl, time, Duration.ofMinutes(30));
        trades.setSecondhandOffers(offerRows);
        offerService = new com.feige.v2.commerce.application.SecondhandOfferApplicationService(offerRows, listingRows,
                listings, (account, tenant) -> new com.feige.v2.commerce.port.StudentVerificationSnapshotPort.Snapshot(
                        com.feige.v2.contracts.access.VerificationStatus.VERIFIED, tenant, true),
                new com.feige.v2.infrastructure.db.commerce.JooqIdempotentCommandRepository(dsl),
                unitOfWork, time);
        offerService.setReservationPolicy(globalSettings,
                new com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderRepository(dsl, cipher), stock, () -> true);
        restock = new com.feige.v2.commerce.application.SecondhandRestockSubscriptionService(
                new com.feige.v2.infrastructure.db.commerce.JooqSecondhandRestockSubscriptionRepository(dsl),
                listingRows, stock,
                globalSettings, notifications, new com.feige.v2.infrastructure.db.commerce.JooqIdempotentCommandRepository(dsl),
                org.mockito.Mockito.mock(com.feige.v2.contracts.access.ActionDecisionPort.class), time, unitOfWork, offerRows, () -> true);
    }

    private ActiveTenant actor(PublicId actorId) {
        return actor(actorId, TENANT);
    }

    private ActiveTenant actor(PublicId actorId, long tenant) {
        return new ActiveTenant(actorId, tenant, tenant, com.feige.v2.contracts.tenant.ActorRole.STUDENT,
                1L, Set.of());
    }

    @Test
    void saleReminderIsSchoolScopedAndDedupedAcrossWorkersAndConfirmationCycles() throws Exception {
        long enabledTenant = TENANT + 30;
        long disabledTenant = TENANT + 31;
        var enabledSeller = actor(PublicId.random(), enabledTenant);
        var disabledSeller = actor(PublicId.random(), disabledTenant);
        var clock = TimeProvider.mutable(Instant.parse("2027-01-04T06:00:00Z"));
        var rule = new SecondhandGlobalSettings.SaleReminder(true, 2, 3, 2);
        var configured = globalSettings.save(enabledTenant, saleReminderSettings(rule), enabledSeller.actorId(), null,
                clock.now()).orElseThrow();
        globalSettings.save(disabledTenant, SecondhandGlobalSettings.defaults(), disabledSeller.actorId(), null,
                clock.now()).orElseThrow();
        var due = publishForReminder(enabledSeller, "在售提醒商品", "it-reminder-due");
        var locked = publishForReminder(enabledSeller, "锁单跳过提醒商品", "it-reminder-locked");
        var otherSchool = publishForReminder(disabledSeller, "停用提醒学校商品", "it-reminder-disabled");
        var buyer = actor(PublicId.random(), enabledTenant);
        trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(enabledTenant, locked,
                enabledSeller.actorId(), buyer.actorId(), "锁单跳过提醒商品", Money.ofCnyMinor(1_200), 1,
                "sale-reminder", null, null), buyer, IdempotencyKey.of("it-sale-reminder-locked-order"));
        for (PublicId id : List.of(due, locked, otherSchool)) {
            jdbc.update("UPDATE secondhand_listing SET created_at=? WHERE id=UUID_TO_BIN(?)",
                    java.sql.Timestamp.from(clock.now().minus(Duration.ofDays(4))), id.value());
        }
        assertThat(globalSettings.findSaleReminderTenantsAfter(0, 16)).contains(enabledTenant).doesNotContain(disabledTenant);

        var failing = new SecondhandSaleReminderWorker(globalSettings, listingRows, orders, notice -> {
            notifications.notify(notice);
            throw new IllegalStateException("Simulated failure after the inbox insert");
        }, clock, transactions, offerRows);
        failing.dispatch();
        assertThat(reminderCount(due)).isZero();
        assertThat(jdbc.queryForObject("SELECT sale_reminder_count FROM secondhand_listing WHERE id=UUID_TO_BIN(?)",
                Integer.class, due.value())).isZero();

        var first = new SecondhandSaleReminderWorker(globalSettings, listingRows, orders, notifications, clock, transactions, offerRows);
        var second = new SecondhandSaleReminderWorker(globalSettings, listingRows, orders, notifications, clock, transactions, offerRows);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var a = executor.submit(first::dispatch);
            var b = executor.submit(second::dispatch);
            a.get(20, TimeUnit.SECONDS);
            b.get(20, TimeUnit.SECONDS);
        }
        assertThat(reminderCount(due)).isEqualTo(1);
        assertThat(reminderCount(locked)).isZero();
        assertThat(reminderCount(otherSchool)).isZero();
        assertThat(jdbc.queryForObject("SELECT BIN_TO_UUID(recipient_id) FROM notification WHERE target_id=UUID_TO_BIN(?) "
                + "AND kind='secondhand.sale.reminder'", String.class, due.value())).isEqualTo(enabledSeller.actorId().value());
        var inbox = new PlatformNotificationInboxService(inboxRows, clock);
        assertThat(inbox.page(enabledSeller.actorId(), enabledTenant, "REMINDER", true, null, 10).items())
                .singleElement().satisfies(fact -> {
                    assertThat(fact.targetId()).isEqualTo(due);
                    assertThat(fact.targetType()).isEqualTo("listing");
                    assertThat(fact.title()).isEqualTo("请确认商品是否仍在售");
                });
        inbox.markAllRead(enabledSeller.actorId(), enabledTenant, "SYSTEM");
        assertThat(inbox.page(enabledSeller.actorId(), enabledTenant, "REMINDER", true, null, 10).items())
                .extracting(com.feige.v2.platform.notification.NotificationFact::targetId).containsExactly(due);
        assertThat(inbox.markAllRead(enabledSeller.actorId(), enabledTenant, "REMINDER")).isOne();
        assertThat(inbox.page(enabledSeller.actorId(), enabledTenant, "REMINDER", true, null, 10).items()).isEmpty();
        clock.advance(Duration.ofDays(2));
        second.dispatch();
        assertThat(reminderCount(due)).isEqualTo(1);
        clock.advance(Duration.ofDays(1));
        first.dispatch();
        clock.advance(Duration.ofDays(4));
        second.dispatch();
        assertThat(reminderCount(due)).isEqualTo(2);

        transactions.inTransaction(() -> {
            listingRows.findByIdInTenantForUpdate(due, enabledTenant).orElseThrow();
            assertThat(listingRows.recordSaleConfirmation(enabledTenant, due, clock.now())).isTrue();
            return null;
        });
        first.dispatch();
        assertThat(reminderCount(due)).isEqualTo(2);
        clock.advance(Duration.ofDays(2));
        second.dispatch();
        assertThat(reminderCount(due)).isEqualTo(3);
        globalSettings.save(enabledTenant, saleReminderSettings(new SecondhandGlobalSettings.SaleReminder(false, 2, 3, 2)),
                enabledSeller.actorId(), (int) configured.version(), clock.now()).orElseThrow();
        clock.advance(Duration.ofDays(3));
        first.dispatch();
        assertThat(reminderCount(due)).isEqualTo(3);
        assertThat(listings.detail(enabledSeller, due).purchasable()).isTrue();
    }

    @Test
    void saleReminderScanPagesEqualAnchorsAndRelistingRestartsTheCycle() {
        long tenant = TENANT + 32;
        var seller = actor(PublicId.random(), tenant);
        var a = publishForReminder(seller, "在售游标教材甲", "it-reminder-cursor-a");
        var b = publishForReminder(seller, "在售游标教材乙", "it-reminder-cursor-b");
        var now = TimeProvider.system().now();
        var anchor = java.sql.Timestamp.from(now.minus(Duration.ofDays(4)));
        for (PublicId id : List.of(a, b)) {
            jdbc.update("UPDATE secondhand_listing SET created_at=? WHERE id=UUID_TO_BIN(?)", anchor, id.value());
        }
        var cutoff = now.minus(Duration.ofDays(2));
        var first = listingRows.scanSaleReminders(tenant, cutoff, null, 1).getFirst().cursor();
        var second = listingRows.scanSaleReminders(tenant, cutoff, first, 1).getFirst().cursor();
        assertThat(List.of(first.listingId(), second.listingId())).containsExactlyInAnyOrder(a, b);
        assertThat(second.anchor()).isEqualTo(first.anchor());
        assertThat(listingRows.scanSaleReminders(tenant, cutoff, second, 1)).isEmpty();

        listings.remove(seller, new com.feige.v2.commerce.application.SecondhandListingApplicationService.RemoveListing(
                tenant, first.listingId(), null));
        listings.relist(seller, new com.feige.v2.commerce.application.SecondhandListingApplicationService.RelistListing(
                tenant, first.listingId()));
        assertThat(listingRows.scanSaleReminders(tenant, cutoff, null, 10))
                .extracting(item -> item.cursor().listingId()).containsExactly(second.listingId());
    }

    @Test
    void saleExpiryHonorsCategoryWarningGraceAndPreservesConcurrentOrders() throws Exception {
        long tenant = TENANT + 33;
        var seller = actor(PublicId.random(), tenant);
        var buyer = actor(PublicId.random(), tenant);
        var clock = TimeProvider.mutable(Instant.parse("2027-01-04T06:00:00Z"));
        var hide = SecondhandGlobalSettings.SaleExpiryAction.HIDE;
        var remind = SecondhandGlobalSettings.SaleExpiryAction.REMIND_ONLY;
        var books = new SecondhandGlobalSettings.CategorySaleReminder("BOOKS",
                new SecondhandGlobalSettings.SaleReminderRule(true, 2, 7, 1, 3, hide));
        var digital = new SecondhandGlobalSettings.CategorySaleReminder("DIGITAL",
                new SecondhandGlobalSettings.SaleReminderRule(false, 2, 7, 1, 3, hide));
        var rule = new SecondhandGlobalSettings.SaleReminder(true, 90, 7, 1, 3, remind, List.of(books, digital));
        var saved = globalSettings.save(tenant, saleReminderSettings(rule), seller.actorId(), null, clock.now()).orElseThrow();
        var due = publishForReminder(seller, "到期测试教材", "it-expiry-books", "BOOKS", 1);
        var bought = publishForReminder(seller, "占用两件教材", "it-expiry-buy", "BOOKS", 2);
        var confirmed = publishForReminder(seller, "确认继续在售教材", "it-expiry-confirm", "BOOKS", 1);
        var disabled = publishForReminder(seller, "停用分类数码", "it-expiry-disabled", "DIGITAL", 1);
        for (PublicId id : List.of(due, bought, confirmed, disabled)) {
            jdbc.update("UPDATE secondhand_listing SET created_at=? WHERE id=UUID_TO_BIN(?)",
                    java.sql.Timestamp.from(clock.now().minus(Duration.ofDays(4))), id.value());
        }
        var worker = new SecondhandSaleReminderWorker(globalSettings, listingRows, orders, notifications, clock, transactions, offerRows);
        worker.dispatch();
        clock.advance(Duration.ofDays(4));
        worker.dispatch();
        worker.dispatch();
        assertThat(reminderCount(due)).isOne();
        assertThat(reminderCount(disabled)).isZero();
        assertThat(noticeOfKind(due, "secondhand.sale.expiry_warning")).isOne();
        assertThat(listings.detail(buyer, due).purchasable()).isTrue();
        var extendedBooks = new SecondhandGlobalSettings.CategorySaleReminder("BOOKS",
                new SecondhandGlobalSettings.SaleReminderRule(true, 2, 7, 1, 7, hide));
        var extendedRule = new SecondhandGlobalSettings.SaleReminder(true, 90, 7, 1, 3, remind,
                List.of(extendedBooks, digital));
        var extended = globalSettings.save(tenant, saleReminderSettings(extendedRule), seller.actorId(),
                (int) saved.version(), clock.now()).orElseThrow();
        clock.advance(Duration.ofDays(3));
        worker.dispatch();
        assertThat(listings.detail(buyer, due).purchasable())
                .as("The extended grace period starts when the expiry warning was sent").isTrue();
        clock.advance(Duration.ofDays(4).minusSeconds(1));
        transactions.inTransaction(() -> {
            listingRows.findByIdInTenantForUpdate(confirmed, tenant).orElseThrow();
            assertThat(listingRows.recordSaleConfirmation(tenant, confirmed, clock.now())).isTrue();
            return null;
        });
        worker.dispatch();
        assertThat(listings.detail(buyer, due).purchasable()).isTrue();
        clock.advance(Duration.ofSeconds(1));
        try (var executor = Executors.newSingleThreadExecutor()) {
            var scan = transactions.inTransaction(() -> {
                trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(tenant, bought,
                        seller.actorId(), buyer.actorId(), "占用两件教材", Money.ofCnyMinor(1_200), 1,
                        "sale-expiry", null, null), buyer, IdempotencyKey.of("it-expiry-racing-order"));
                var started = new CountDownLatch(1);
                var pending = executor.submit(() -> { started.countDown(); worker.dispatch(); });
                try {
                    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(failure);
                }
                assertThatThrownBy(() -> pending.get(400, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                return pending;
            });
            scan.get(20, TimeUnit.SECONDS);
        }
        worker.dispatch();
        assertThat(listings.detail(buyer, due).saleExpiredAt()).isEqualTo(clock.now());
        assertThat(listings.stockRemaining(tenant, due)).isOne();
        assertThat(listingRows.findPageByTenantForBrowse(tenant, null, null, 10).items())
                .extracting(com.feige.v2.commerce.domain.trade.SecondhandListing::listingId)
                .containsExactlyInAnyOrder(bought, confirmed, disabled);
        assertThat(noticeOfKind(due, "secondhand.sale.expired")).isOne();
        assertThat(noticeOfKind(bought, "secondhand.sale.expired")).isZero();
        assertThat(orders.orderStatsFor(tenant, buyer.actorId()).buyerTotal()).isOne();
        assertThatThrownBy(() -> trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(tenant, due,
                seller.actorId(), buyer.actorId(), "到期测试教材", Money.ofCnyMinor(1_200), 1,
                "sale-expired", null, null), buyer, IdempotencyKey.of("it-expiry-no-order")))
                .isInstanceOf(V2Exception.class);

        var relist = new com.feige.v2.commerce.application.SecondhandListingApplicationService.RelistListing(tenant, due);
        try {
            listings.setExpiryRelistCategoryEnabled(category -> false);
            assertThatThrownBy(() -> listings.relist(seller, relist)).isInstanceOf(V2Exception.class);
            listings.setExpiryRelistCategoryEnabled("BOOKS"::equals);
            assertThat(listings.relist(seller, relist).saleExpiredAt()).isNull();
            assertThat(listings.detail(buyer, due).purchasable()).isTrue();
        } finally {
            listings.setExpiryRelistCategoryEnabled(category -> false);
            globalSettings.save(tenant, saleReminderSettings(SecondhandGlobalSettings.SaleReminder.defaults()),
                    seller.actorId(), (int) extended.version(), clock.now()).orElseThrow();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void saleExpiryAndHistoricalArbitrationSerialize(boolean arbitrationFirst) throws Exception {
        long tenant = TENANT + (arbitrationFirst ? 34 : 35);
        var seller = actor(PublicId.random(), tenant);
        var buyer = actor(PublicId.random(), tenant);
        var clock = TimeProvider.mutable(Instant.parse("2027-01-04T06:00:00Z"));
        var rule = new SecondhandGlobalSettings.SaleReminder(true, 1, 1, 1, 1,
                SecondhandGlobalSettings.SaleExpiryAction.HIDE, List.of());
        var saved = globalSettings.save(tenant, saleReminderSettings(rule), seller.actorId(), null, clock.now())
                .orElseThrow();
        var listing = listings.publish(seller,
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing(
                        tenant, "到期与仲裁并发赠品", "一件已交付，另一件仍在售",
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel.GOOD,
                        Money.ZERO_CNY, null, List.of(),
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy.DM_ONLY,
                        false, null, null, null, null, 2), IdempotencyKey.of("it-expiry-case-listing"));
        var listingId = listing.listingId();
        var placed = trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(tenant, listingId,
                seller.actorId(), buyer.actorId(), listing.title(), Money.ZERO_CNY, 1, "expiry-case", null, null),
                buyer, IdempotencyKey.of("it-expiry-case-order"));
        var orderId = placed.orderId();
        // 交付方式词表在 V73 收敛为 EXPRESS/CAMPUS_PICKUP/IN_PERSON（见 openapi secondhand 段 5047 行）：
        // 免费赠送单只认 CAMPUS_PICKUP 或 IN_PERSON。此前的 FACE_TO_FACE 已停产，用它发货会被服务判
        // 「免费赠送订单仅支持校内自取或当面交付」，2026-12-16 实跑 IT 复现（2 个参数化用例均 ERROR）。
        trades.ship(new TradeApplicationService.ShipOrder(tenant, orderId, "IN_PERSON", null, null,
                null, "expiry-case"), seller);
        trades.confirmReceipt(new TradeApplicationService.ConfirmReceipt(tenant, orderId, null,
                "已收到校内赠品", "expiry-case"), buyer);
        assertThat(orders.hasPendingOrderForListing(tenant, listingId)).isFalse();
        assertThat(listings.stockRemaining(tenant, listingId)).isOne();

        jdbc.update("UPDATE secondhand_listing SET created_at=? WHERE id=UUID_TO_BIN(?)",
                java.sql.Timestamp.from(clock.now().minus(Duration.ofDays(4))), listingId.value());
        var worker = new SecondhandSaleReminderWorker(globalSettings, listingRows, orders, notifications, clock, transactions, offerRows);
        worker.dispatch();
        worker.dispatch();
        assertThat(noticeOfKind(listingId, "secondhand.sale.expiry_warning")).isOne();
        clock.advance(Duration.ofDays(1));

        Runnable file = () -> trades.fileArbitration(new TradeApplicationService.FileArbitration(tenant, orderId,
                seller.actorId(), "对原订单的交付情况申请调解", "expiry-case"), buyer);
        Runnable first = arbitrationFirst ? file : worker::dispatch;
        Runnable second = arbitrationFirst ? worker::dispatch : file;
        try (var executor = Executors.newSingleThreadExecutor()) {
            var pending = transactions.inTransaction(() -> {
                first.run();
                var started = new CountDownLatch(1);
                var concurrent = executor.submit(() -> {
                    started.countDown();
                    second.run();
                });
                try {
                    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(failure);
                }
                assertThatThrownBy(() -> concurrent.get(750, TimeUnit.MILLISECONDS))
                        .as("The second operation waits for the listing transaction")
                        .isInstanceOf(TimeoutException.class);
                return concurrent;
            });
            pending.get(15, TimeUnit.SECONDS);
            var after = orders.findByIdInTenant(orderId, tenant).orElseThrow();
            assertThat(after.orderState().name()).isEqualTo("COMPLETED");
            assertThat(after.hasOpenArbitration()).isTrue();
            assertThat(listings.detail(seller, listingId).purchasable()).isEqualTo(arbitrationFirst);
            assertThat(noticeOfKind(listingId, "secondhand.sale.expired")).isEqualTo(arbitrationFirst ? 0 : 1);
        } finally {
            globalSettings.save(tenant, saleReminderSettings(SecondhandGlobalSettings.SaleReminder.defaults()),
                    seller.actorId(), (int) saved.version(), clock.now()).orElseThrow();
        }
    }

    private static SecondhandGlobalSettings saleReminderSettings(SecondhandGlobalSettings.SaleReminder rule) {
        var defaults = SecondhandGlobalSettings.defaults();
        var operational = defaults.operational();
        return new SecondhandGlobalSettings(defaults.quota(), defaults.membership(), defaults.graduationSeason(),
                defaults.imRetention(), defaults.moderation(), defaults.expiryHandling(),
                defaults.notificationTemplates(), defaults.feePolicy(), new SecondhandGlobalSettings.OperationalSettings(
                        operational.creditRewards(), operational.wantControls(), operational.reviewSla(),
                        operational.publishBounds(), operational.sellerCountPolicy(), rule));
    }

    private static PublicId publishForReminder(ActiveTenant seller, String title, String key) {
        return publishForReminder(seller, title, key, null, 1);
    }

    private static PublicId publishForReminder(ActiveTenant seller, String title, String key, String category, int stock) {
        return listings.publish(seller,
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing(
                        seller.tenantId(), title, "校内在售提醒", com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel.GOOD,
                        Money.ofCnyMinor(1_200), category, List.of(),
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy.DM_ONLY,
                        false, null, null, null, null, stock), IdempotencyKey.of(key)).listingId();
    }

    private static int reminderCount(PublicId listingId) {
        return noticeOfKind(listingId, "secondhand.sale.reminder");
    }

    private static int noticeOfKind(PublicId listingId, String kind) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE kind=? AND target_id=UUID_TO_BIN(?)",
                Integer.class, kind, listingId.value());
    }

    @Test
    void changedCheckoutFeeRequiresConfirmationAndOrderFreezesRequotedAmounts() {
        long tenant = TENANT + 1;
        var seller = actor(PublicId.random(), tenant);
        var buyer = actor(PublicId.random(), tenant);
        Money itemAmount = Money.ofCnyMinor(10_000);
        Money errandFee = Money.ofCnyMinor(300);
        int errandPricingRevision = 7;
        var route = new SecondhandPaymentRoute("WECHAT", "merchant-checkout-it");
        var listing = listings.publish(seller,
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing(
                        tenant, "费用确认教材", "测试报价和扣款快照",
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel.GOOD,
                        itemAmount, null, List.of(),
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy.DM_ONLY,
                        false, null, null, null), IdempotencyKey.of("it-checkout-fee-listing"));
        var original = trades.quoteCheckout(buyer, listing, null, errandFee, errandPricingRevision, route);
        assertThat(original.buyerTotal()).isEqualTo(Money.ofCnyMinor(10_300));
        var defaults = SecondhandGlobalSettings.defaults();
        var rule = new SecondhandGlobalSettings.ChannelFeeRule("WECHAT", true, 0, 60,
                com.feige.v2.commerce.domain.policy.SecondhandChannelFeeCalculator.FeeBasis.PRE_CHANNEL_CHARGE,
                2000, 3000, 5000, 0);
        var configured = new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(), defaults.expiryHandling(),
                defaults.notificationTemplates(), new SecondhandGlobalSettings.FeePolicy(250, 500, 0, 0, List.of(rule)));
        assertThat(globalSettings.save(tenant, configured, seller.actorId(), null, TimeProvider.system().now())).isPresent();
        var key = IdempotencyKey.of("it-checkout-fee-order");
        var stale = new TradeApplicationService.PlaceSecondhandOrder(tenant, listing.listingId(), seller.actorId(),
                buyer.actorId(), listing.title(), itemAmount, 1, "checkout-fee", null, null, errandFee,
                errandPricingRevision, List.of(), listing.version(), listing.version(), null, original.quoteFingerprint(),
                route);
        assertThatThrownBy(() -> trades.placeOrder(stale, buyer, key))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(listings.stockRemaining(tenant, listing.listingId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_fee_snapshot WHERE tenant_id=?",
                Integer.class, tenant)).isZero();

        var clock = TimeProvider.system();
        assertThat(tradeNodeSettings.saveVersioned(tenant, new SecondhandTradeNodeSettings(7, 48, 48, 25),
                seller.actorId(), clock.now(), 0)).isTrue();
        var beforeQuote = clock.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var confirmed = trades.quoteCheckout(buyer, listing, null, errandFee, errandPricingRevision, route);
        assertThat(confirmed.expiresAt()).isBetween(beforeQuote.plusSeconds(25 * 60),
                clock.now().plusSeconds(25 * 60));
        assertThat(tradeNodeSettings.saveVersioned(tenant, new SecondhandTradeNodeSettings(7, 48, 48, 2),
                seller.actorId(), clock.now(), 1)).isTrue();
        var shorter = trades.quoteCheckout(buyer, listing, null, errandFee, errandPricingRevision, route);
        assertThat(shorter.expiresAt()).isBetween(beforeQuote.plusSeconds(2 * 60),
                clock.now().plusSeconds(2 * 60));
        assertThat(confirmed.buyerServiceFee()).isEqualTo(Money.ofCnyMinor(250));
        assertThat(confirmed.errandFee()).isEqualTo(errandFee);
        assertThat(confirmed.buyerTotal()).isEqualTo(Money.ofCnyMinor(10_550));
        var changedRoute = new SecondhandPaymentRoute("WECHAT", "merchant-after-reconfiguration");
        var changed = new TradeApplicationService.PlaceSecondhandOrder(tenant, listing.listingId(), seller.actorId(),
                buyer.actorId(), listing.title(), itemAmount, 1, "checkout-fee", null, null, errandFee,
                errandPricingRevision, List.of(), listing.version(), listing.version(), null,
                confirmed.quoteFingerprint(), changedRoute);
        assertThatThrownBy(() -> trades.placeOrder(changed, buyer, key))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        var accepted = new TradeApplicationService.PlaceSecondhandOrder(tenant, listing.listingId(), seller.actorId(),
                buyer.actorId(), listing.title(), itemAmount, 1, "checkout-fee", null, null, errandFee,
                errandPricingRevision, List.of(), listing.version(), listing.version(), null,
                confirmed.quoteFingerprint(), route);
        var order = trades.placeOrder(accepted, buyer, key);
        var snapshot = feeSnapshots.find(tenant, order.orderId()).orElseThrow();
        assertThat(order.price()).isEqualTo(confirmed.buyerTotal());
        assertThat(snapshot.buyerTotal()).isEqualTo(confirmed.buyerTotal());
        assertThat(snapshot.errandPricingRevision()).isEqualTo(errandPricingRevision);
        assertThat(snapshot.paymentRoute()).isEqualTo(route);
        assertThat(snapshot.channelFeeEstimate().settingsVersion()).isEqualTo(1);
        assertThat(snapshot.channelFeeEstimate().rule()).isEqualTo(rule);
        var estimate = snapshot.channelFeeEstimate().amounts();
        assertThat(estimate.channelCost()).isEqualTo(Money.ofCnyMinor(60));
        assertThat(estimate.shares().buyer()).isEqualTo(Money.ofCnyMinor(12));
        assertThat(estimate.shares().seller()).isEqualTo(Money.ofCnyMinor(18));
        assertThat(estimate.shares().platform()).isEqualTo(Money.ofCnyMinor(30));
        assertThat(estimate.buyerCharge()).isEqualTo(Money.ofCnyMinor(10_562));
        assertThat(trades.replayPlacedOrder(buyer, key, listing.listingId(), itemAmount, null, null, List.of(),
                listing.version(), null, confirmed.quoteFingerprint()).map(replayed -> replayed.orderId()))
                .contains(order.orderId());
        assertThatThrownBy(() -> trades.reprice(new TradeApplicationService.Reprice(tenant, order.orderId(),
                Money.ofCnyMinor(9_900), "checkout-fee-reprice"), seller)).isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        assertThat(feeSnapshots.find(tenant, order.orderId())).contains(snapshot);
    }

    @Test
    void orderKeepsTheExactAcceptedRevisionAfterRepublishAndRestrictsEvidenceToParties() {
        String action = AgreementActionPolicy.SECONDHAND_ORDER_CREATE;
        var priorPolicy = policies.get(action);
        var draft = agreements.createArticle("教材交接条款", "<p>最初条款</p>", "v1", "admin");
        var published = agreements.publish(draft.docKey(), draft.editRevision(), "admin");
        var configured = transactions.inTransaction(() -> policies.replace(action, priorPolicy.editRevision(),
                List.of(new AgreementActionPolicy.Clause(draft.docKey(), true)), "admin"));
        try {
            PublicId buyer = PublicId.random();
            PublicId seller = PublicId.random();
            Money price = Money.ofCnyMinor(200);
            var listing = listings.publish(actor(seller),
                    new com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing(
                            TENANT, "条款版本测试商品", "商品说明",
                            com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel.GOOD,
                            price, null, List.of(),
                            com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy.DM_ONLY,
                            false, null, null, null), IdempotencyKey.of("terms-test-listing"));
            var old = trades.currentOrderTerms().getFirst();
            var key = IdempotencyKey.of("terms-test-order");
            var noConsent = new TradeApplicationService.PlaceSecondhandOrder(TENANT, listing.listingId(), seller,
                    buyer, listing.title(), price, 1, "terms-test", null, null);
            assertThatThrownBy(() -> trades.placeOrder(noConsent, actor(buyer), key))
                    .isInstanceOf(V2Exception.class)
                    .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.CONFLICT);
            var accepted = new TradeApplicationService.PlaceSecondhandOrder(TENANT, listing.listingId(), seller,
                    buyer, listing.title(), price, 1, "terms-test", null, null, null, null,
                    List.of(old.term().revisionId()));
            var order = trades.placeOrder(accepted, actor(buyer), key);
            var revision = agreements.update(draft.docKey(), "教材交接条款", "<p>新版条款</p>",
                    "v2", published.editRevision(), "admin");
            agreements.publish(draft.docKey(), revision.editRevision(), "admin");
            assertThat(trades.currentOrderTerms().getFirst().term().revisionId()).isNotEqualTo(old.term().revisionId());
            assertThat(trades.placeOrder(accepted, actor(buyer), key).orderId()).isEqualTo(order.orderId());
            var evidence = trades.orderTerms(actor(seller), order.orderId()).getFirst();
            assertThat(evidence.term()).isEqualTo(old.term());
            assertThat(evidence.content()).isEqualTo(old.content());
            assertThat(evidence.buyerConsentedAt()).isEqualTo(evidence.boundAt()).isNotNull();
            assertThat(trades.orderTerms(actor(buyer), order.orderId())).containsExactly(evidence);
            var foreignSchoolBuyer = new ActiveTenant(buyer, TENANT + 1, TENANT + 1,
                    com.feige.v2.contracts.tenant.ActorRole.STUDENT, 1L, Set.of());
            assertThatThrownBy(() -> trades.orderTerms(foreignSchoolBuyer, order.orderId()))
                    .isInstanceOf(V2Exception.class)
                    .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
            assertThatThrownBy(() -> trades.orderTerms(actor(PublicId.random()), order.orderId()))
                    .isInstanceOf(V2Exception.class)
                    .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order_agreement WHERE buyer_id=UUID_TO_BIN(?)",
                    Integer.class, buyer.value())).isEqualTo(1);
        } finally {
            transactions.inTransaction(() -> policies.replace(action, configured.editRevision(),
                    priorPolicy.clauses(), "admin"));
        }
    }

    @Test
    @DisplayName("库存不足：QUOTA_EXCEEDED 抛出后，订单/审计/幂等占有全部回滚，同键可安全重试")
    void failedPlaceOrderRollsBackAndSameKeyCanRetry() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        var published = listings.publish(actor(seller),
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing(
                        TENANT, "库存不足回滚商品", "验证失败下单事务回滚",
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel.GOOD,
                        Money.ofCnyMinor(2_500L), null, java.util.List.of(),
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy.DM_ONLY,
                        false, null, null, null),
                IdempotencyKey.of("it-rollback-listing-" + seller.value().substring(0, 8)));
        PublicId listingId = published.listingId();
        assertThat(jdbc.update("UPDATE secondhand_listing_stock SET available = 0 "
                        + "WHERE listing_id = UNHEX(REPLACE(?, '-', '')) AND tenant_id = ?",
                listingId.value(), TENANT)).as("先创建有效商品，再将库存置零").isEqualTo(1);
        String idempotencyKeyValue = "it-rollback-" + listingId.value().substring(0, 8);
        Integer ordersBefore = jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order", Integer.class);
        Integer claimsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM commerce_command_claim", Integer.class);
        Integer movesBefore = jdbc.queryForObject("SELECT COUNT(*) FROM trade_order_move", Integer.class);
        Integer reservationsBefore = jdbc.queryForObject(
                "SELECT COUNT(*) FROM secondhand_listing_reservation", Integer.class);
        Integer snapshotsBefore = jdbc.queryForObject(
                "SELECT COUNT(*) FROM secondhand_order_listing_snapshot", Integer.class);

        assertThatThrownBy(() -> trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(
                        TENANT, listingId, seller, buyer, published.title(), Money.ofCnyMinor(2_500L), 1,
                        "trace-it", null, null), actor(buyer), IdempotencyKey.of(idempotencyKeyValue)))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.QUOTA_EXCEEDED);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order", Integer.class))
                .as("孤儿订单必须随事务回滚消失").isEqualTo(ordersBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM commerce_command_claim", Integer.class))
                .as("幂等占有必须回滚：同键可以安全重试，而不是永久 IDEMPOTENT_REPLAY")
                .isEqualTo(claimsBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trade_order_move", Integer.class))
                .as("审计与业务写同事务，必须一起消失").isEqualTo(movesBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_listing_reservation", Integer.class))
                .isEqualTo(reservationsBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order_listing_snapshot", Integer.class))
                .isEqualTo(snapshotsBefore);

        assertThat(jdbc.update("UPDATE secondhand_listing_stock SET available = 1 "
                        + "WHERE listing_id = UNHEX(REPLACE(?, '-', '')) AND tenant_id = ?",
                listingId.value(), TENANT)).isEqualTo(1);
        var retried = trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(
                        TENANT, listingId, seller, buyer, published.title(), Money.ofCnyMinor(2_500L), 1,
                        "trace-it", null, null), actor(buyer), IdempotencyKey.of(idempotencyKeyValue));
        assertThat(retried).as("失败事务释放幂等键后，同键重试应创建订单").isNotNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order", Integer.class))
                .isEqualTo(ordersBefore + 1);
    }

    @Test
    @DisplayName("对照组：发布落库存行 → 下单全部落库 → 单件售罄（发布→下单真库闭环，不再手工种行）")
    void successfulPlaceOrderPersistsEverything() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        Money price = Money.ofCnyMinor(1_000L);
        PublicId mediaId = PublicId.random();
        PublicId secondMediaId = PublicId.random();
        jdbc.update("""
                INSERT INTO media_object (id, tenant_id, owner_id, object_key, dedupe_key, mime_type, byte_size,
                    sha256, magic_sniffed, moderation_state, created_at)
                VALUES (UUID_TO_BIN(?), ?, UUID_TO_BIN(?), ?, ?, 'image/png', 32,
                    REPEAT('a', 64), 'image/png', 'APPROVED', UTC_TIMESTAMP(6))
                """, mediaId.value(), TENANT, seller.value(), "snapshot/" + mediaId.value(), mediaId.value());
        jdbc.update("""
                INSERT INTO media_object (id, tenant_id, owner_id, object_key, dedupe_key, mime_type, byte_size,
                    sha256, magic_sniffed, moderation_state, created_at)
                VALUES (UUID_TO_BIN(?), ?, UUID_TO_BIN(?), ?, ?, 'image/png', 32,
                    REPEAT('b', 64), 'image/png', 'APPROVED', UTC_TIMESTAMP(6))
                """, secondMediaId.value(), TENANT, seller.value(),
                "snapshot/" + secondMediaId.value(), secondMediaId.value());

        // 发布即落库存行（available=1，发布链路自身职责），不再手工 INSERT 遮蔽这一步。
        var published = listings.publish(actor(seller),
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing(
                        TENANT, "真库发布闭环商品", "发布→下单→售罄全程走真实链路",
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel.GOOD,
                        price, null, List.of(mediaId, secondMediaId),
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy.DM_ONLY, false, null, null, null),
                IdempotencyKey.of("it-publish-" + seller.value().substring(0, 8)));
        PublicId listingId = published.listingId();
        Integer ordersBefore = jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order", Integer.class);
        Integer claimsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM commerce_command_claim", Integer.class);
        assertThat(jdbc.queryForObject(
                "SELECT available FROM secondhand_listing_stock WHERE listing_id = UNHEX(REPLACE(?, '-', ''))",
                Integer.class, listingId.value())).as("发布后立即可售").isEqualTo(1);

        var placed = trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(
                        TENANT, listingId, seller, buyer, published.title(), price, 1, "trace-it", null, null),
                actor(buyer), IdempotencyKey.of("it-success-" + listingId.value().substring(0, 8)));

        assertThat(placed.orderState().name()).isEqualTo("RESERVED");
        var original = trades.orderEvidence(actor(buyer), placed.orderId()).listingSnapshot().orElseThrow();
        assertThat(original.listingVersion()).isEqualTo(published.version());
        assertThat(original.description()).isEqualTo(published.description());
        assertThat(original.conditionLevel()).isEqualTo(published.conditionLevel());
        assertThat(original.imageCount()).isEqualTo(2);
        assertThat(original.mediaIds()).containsExactly(mediaId, secondMediaId);
        var changed = new AesGcmCipher(CIPHER_KEY).encrypt("成交后调整".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                "secondhand-listing:" + listingId.value() + ":description");
        assertThat(jdbc.update("""
                UPDATE secondhand_listing SET description_ciphertext = ?, media_ids = NULL, version = version + 1
                WHERE tenant_id = ? AND id = UUID_TO_BIN(?)
                """, changed, TENANT, listingId.value())).isEqualTo(1);
        assertThat(listingRows.findByIdInTenant(listingId, TENANT).orElseThrow().description()).isEqualTo("成交后调整");
        assertThat(trades.orderEvidence(actor(seller), placed.orderId()).listingSnapshot()).contains(original);
        assertThatThrownBy(() -> trades.orderEvidence(actor(PublicId.random()), placed.orderId()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThatThrownBy(() -> trades.orderEvidence(new ActiveTenant(buyer, TENANT + 1, TENANT + 1,
                com.feige.v2.contracts.tenant.ActorRole.STUDENT, 1L, Set.of()), placed.orderId()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThat(mediaRows.hasLiveReferences(mediaId, listingId)).isTrue();
        Integer orderRows = jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order", Integer.class);
        assertThat(orderRows).as("成功路径：订单真实落库").isEqualTo(ordersBefore + 1);
        Integer claimRows = jdbc.queryForObject("SELECT COUNT(*) FROM commerce_command_claim", Integer.class);
        // 发布 + 下单各占一行幂等占有，成功路径都保留（重放按 scoped_key 返回首次结果，
        // 由 SecondhandListingLifecycleTest/TradeApplicationService 单测覆盖重放分支）
        assertThat(claimRows).as("成功路径：发布与下单的幂等占有各自保留").isEqualTo(claimsBefore + 1);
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

    @Test
    void categoryDisclosureIsEncryptedAndFrozenAtTheConfirmedListingRevision() throws Exception {
        long tenant = 7851L;
        var seller = ActiveTenant.of(tenant, PublicId.random());
        var buyer = ActiveTenant.of(tenant, PublicId.random());
        Money price = Money.ofCnyMinor(1_900);
        var defaults = SecondhandGlobalSettings.defaults();
        var template = new SecondhandGlobalSettings.CategoryDisclosureTemplate("HEADPHONES", true, 8, List.of(
                new SecondhandGlobalSettings.DisclosureField("ACCESSORY", "配件", SecondhandGlobalSettings.DisclosureFieldType.TEXT,
                        true, null, 32, List.of(), false)));
        globalSettings.save(tenant, new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(),
                defaults.expiryHandling(), defaults.notificationTemplates(), defaults.feePolicy(), defaults.operational(),
                new SecondhandGlobalSettings.CategoryDisclosureTemplates(List.of(template))),
                seller.actorId(), null, Instant.now()).orElseThrow();
        var original = new com.feige.v2.commerce.application.SecondhandListingApplicationService.DisclosureSubmission(
                8, List.of(new SecondhandListing.DisclosureAnswer("ACCESSORY", "缺充电盒", List.of())));
        var listing = listings.publish(seller, new PublishListing(tenant, "二手耳机", "正常使用",
                SecondhandListing.ConditionLevel.GOOD, price, "HEADPHONES", List.of(), SecondhandListing.ContactPolicy.DM_ONLY,
                false, null, null, null, null, 2, original), IdempotencyKey.of("it-disclosure-publish"));
        assertThat(listingRows.findByIdInTenant(listing.listingId(), tenant).orElseThrow().categoryDisclosure())
                .isEqualTo(listing.categoryDisclosure());

        assertThatThrownBy(() -> trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(tenant,
                        listing.listingId(), seller.actorId(), buyer.actorId(), listing.title(), price, 1,
                        "disclosure", null, null), buyer, IdempotencyKey.of("it-disclosure-legacy-checkout")))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);

        var order = trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(tenant,
                listing.listingId(), seller.actorId(), buyer.actorId(), listing.title(), price, 1,
                "disclosure", null, null, Money.ZERO_CNY, null, List.of(), listing.version(), listing.version()),
                buyer, IdempotencyKey.of("it-disclosure-confirmed-checkout"));
        var revised = new com.feige.v2.commerce.application.SecondhandListingApplicationService.DisclosureSubmission(
                8, List.of(new SecondhandListing.DisclosureAnswer("ACCESSORY", "已补购充电盒", List.of())));
        var updated = listings.update(seller, new com.feige.v2.commerce.application.SecondhandListingApplicationService.UpdateListing(
                tenant, listing.listingId(), null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, revised), IdempotencyKey.of("it-disclosure-edit"));
        assertThat(updated.categoryDisclosure()).isNotEqualTo(listing.categoryDisclosure());
        assertThat(trades.orderEvidence(buyer, order.orderId()).listingSnapshot().orElseThrow().categoryDisclosure())
                .isEqualTo(listing.categoryDisclosure());
        assertThat(jdbc.queryForObject("SELECT disclosure_ciphertext FROM secondhand_order_listing_snapshot"
                        + " WHERE tenant_id = ? AND order_id = UUID_TO_BIN(?)", byte[].class, tenant, order.orderId().value()))
                .isNotEmpty().isNotEqualTo("缺充电盒".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThatThrownBy(() -> {
            try (var connection = MYSQL.createConnection("")) {
                ScriptUtils.executeSqlScript(connection,
                        new ClassPathResource("db/migration/rollback/U258__secondhand_listing_disclosure.sql"));
            }
        }).isInstanceOf(RuntimeException.class);
    }

    @Test
    void rollback257RefusesToDropARecordedListingSnapshot() throws Exception {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        var listing = listings.publish(actor(seller), new PublishListing(TENANT, "不可回滚快照商品",
                "买家已经下单后，回滚必须拒绝删除这份交易证据", SecondhandListing.ConditionLevel.GOOD,
                Money.ofCnyMinor(1_000L), null, List.of(), SecondhandListing.ContactPolicy.DM_ONLY,
                false, null, null, null), IdempotencyKey.of("it-snapshot-undo-listing-" + seller.value()));
        var order = trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(TENANT,
                listing.listingId(), seller, buyer, listing.title(), Money.ofCnyMinor(1_000L), 1,
                "snapshot-undo", null, null), actor(buyer),
                IdempotencyKey.of("it-snapshot-undo-order-" + listing.listingId().value()));
        assertThat(trades.orderEvidence(actor(buyer), order.orderId()).listingSnapshot()).isPresent();

        assertThatThrownBy(() -> {
            try (var connection = MYSQL.createConnection("")) {
                ScriptUtils.executeSqlScript(connection,
                        new ClassPathResource("db/migration/rollback/U257__secondhand_order_listing_snapshot.sql"));
            }
        }).isInstanceOf(RuntimeException.class);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order_listing_snapshot "
                + "WHERE tenant_id = ? AND order_id = UUID_TO_BIN(?)", Integer.class, TENANT,
                order.orderId().value())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order_listing_snapshot_image",
                Integer.class)).isZero();
    }

    @Test
    void orderImageRetentionPolicyIsFrozenOnlyIntoNewOrderSnapshots() {
        var retentionRows = new JooqSecondhandOrderImageRetentionRepository(
                DSL.using(V2TestSchemas.dataSource(MYSQL), SQLDialect.MYSQL));
        assertThat(retentionRows.saveSettings(TENANT,
                new com.feige.v2.commerce.domain.policy.SecondhandOrderImageRetentionSettings(30),
                PublicId.random(), Instant.now(), 0)).isTrue();
        trades.setOrderImageRetentionSettings(tenant -> retentionRows.settings(tenant)
                .map(com.feige.v2.commerce.port.SecondhandOrderImageRetentionPort.SettingsSnapshot::settings)
                .orElse(com.feige.v2.commerce.domain.policy.SecondhandOrderImageRetentionSettings.DEFAULTS));

        PublicId seller = PublicId.random();
        PublicId buyer = PublicId.random();
        var listing = listings.publish(actor(seller), new PublishListing(TENANT, "保留策略冻结测试",
                "新订单只冻结创建时的学校策略", SecondhandListing.ConditionLevel.GOOD,
                Money.ofCnyMinor(1_000), null, List.of(), SecondhandListing.ContactPolicy.DM_ONLY,
                false, null, null, null), IdempotencyKey.of("image-retention-listing"));
        var order = trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(TENANT,
                listing.listingId(), seller, buyer, listing.title(), Money.ofCnyMinor(1_000), 1,
                "image-retention", null, null), actor(buyer), IdempotencyKey.of("image-retention-order"));
        var frozen = jdbc.queryForObject("SELECT image_release_after FROM secondhand_order_listing_snapshot "
                + "WHERE tenant_id=? AND order_id=UUID_TO_BIN(?)", java.time.LocalDateTime.class,
                TENANT, order.orderId().value());
        assertThat(frozen).isNotNull().isAfter(java.time.LocalDateTime.now().plusDays(29));

        assertThat(retentionRows.saveSettings(TENANT,
                new com.feige.v2.commerce.domain.policy.SecondhandOrderImageRetentionSettings(0),
                PublicId.random(), Instant.now(), 1)).isTrue();
        assertThat(jdbc.queryForObject("SELECT image_release_after FROM secondhand_order_listing_snapshot "
                + "WHERE tenant_id=? AND order_id=UUID_TO_BIN(?)", java.time.LocalDateTime.class,
                TENANT, order.orderId().value())).isEqualTo(frozen);
    }

    @Test
    void orderPreparedBeforeDelistingCannotReserveTheRemainingStock() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        Money price = Money.ofCnyMinor(1_000L);
        var published = listings.publish(actor(seller),
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing(
                        TENANT, "待下架商品", "模拟按在售商品生成下单请求后，卖家先下架",
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel.GOOD,
                        price, null, List.of(),
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy.DM_ONLY,
                        false, null, null, null), IdempotencyKey.of("it-delisting-listing"));
        PublicId listingId = published.listingId();
        var prepared = new TradeApplicationService.PlaceSecondhandOrder(TENANT, listingId, seller, buyer,
                published.title(), price, 1, "trace-delisting", null, null);
        var removed = listings.remove(actor(seller),
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.RemoveListing(
                        TENANT, listingId, null));
        assertThat(removed.state().name()).isEqualTo("REMOVED");

        assertThatThrownBy(() -> trades.placeOrder(prepared, actor(buyer), IdempotencyKey.of("it-delisting-order")))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        assertThat(listings.stockRemaining(TENANT, listingId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order WHERE listing_id=UUID_TO_BIN(?)",
                Integer.class, listingId.value())).isZero();
    }

    @Test
    void listingPriceChangedAfterCheckoutPreparationRequiresFreshConfirmation() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        Money initialPrice = Money.ofCnyMinor(1_000);
        var published = listings.publish(actor(seller),
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing(
                        TENANT, "改价确认教材", "测试卖家在提交前调整商品价格",
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel.GOOD,
                        initialPrice, null, List.of(),
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy.DM_ONLY,
                        false, null, null, null), IdempotencyKey.of("it-price-change-listing"));
        PublicId listingId = published.listingId();
        var prepared = new TradeApplicationService.PlaceSecondhandOrder(TENANT, listingId, seller, buyer,
                published.title(), initialPrice, 1, "trace-price-change", null, null);
        var updated = listings.update(actor(seller),
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.UpdateListing(
                        TENANT, listingId, null, null, null, 800L, "CNY", null, null,
                        null, null, null, null, null),
                IdempotencyKey.of("it-price-change-edit"));
        assertThat(updated.price()).isEqualTo(Money.ofCnyMinor(800));
        var key = IdempotencyKey.of("it-price-change-order");

        assertThatThrownBy(() -> trades.placeOrder(prepared, actor(buyer), key))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        var staleRevision = new TradeApplicationService.PlaceSecondhandOrder(TENANT, listingId, seller, buyer,
                published.title(), updated.price(), 1, "trace-price-change", null, null, Money.ZERO_CNY,
                null, List.of(), published.version(), published.version());
        assertThatThrownBy(() -> trades.placeOrder(staleRevision, actor(buyer), key))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(listings.stockRemaining(TENANT, listingId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order WHERE listing_id=UUID_TO_BIN(?)",
                Integer.class, listingId.value())).isZero();

        var confirmed = new TradeApplicationService.PlaceSecondhandOrder(TENANT, listingId, seller, buyer,
                updated.title(), updated.price(), 1, "trace-price-change", null, null, Money.ZERO_CNY,
                null, List.of(), updated.version(), updated.version());
        var placed = trades.placeOrder(confirmed, actor(buyer), key);
        assertThat(placed.price()).isEqualTo(updated.price());
        assertThat(trades.placeOrder(confirmed, actor(buyer), key).orderId()).isEqualTo(placed.orderId());
        assertThat(trades.replayPlacedOrder(actor(buyer), key, listingId, updated.price(), null, null,
                List.of(), updated.version()).map(order -> order.orderId())).contains(placed.orderId());
        assertThatThrownBy(() -> trades.replayPlacedOrder(actor(buyer), key, listingId, updated.price(), null,
                null, List.of(), published.version())).isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.IDEMPOTENT_KEY_REUSED);
    }

    @Test
    void saleConfirmationIsSellerScopedAndDoesNotChangeListingOrOrderState() {
        var seller = actor(PublicId.random());
        var buyer = actor(PublicId.random());
        var price = Money.ofCnyMinor(1_200);
        var listing = listings.publish(seller,
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing(
                        TENANT, "确认在售教材", "确认时间与排序和修订隔离",
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel.GOOD,
                        price, null, List.of(),
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy.DM_ONLY,
                        false, null, null, null), IdempotencyKey.of("it-sale-confirm-listing"));
        var id = listing.listingId();
        var key = IdempotencyKey.of("it-sale-confirm-seller");
        assertThat(listings.detail(seller, id).lastConfirmedOnSaleAt()).isNull();
        assertThatThrownBy(() -> listings.confirmStillOnSale(buyer, id, key))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThatThrownBy(() -> listings.confirmStillOnSale(actor(seller.actorId(), TENANT + 2), id, key))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThat(listings.detail(seller, id).lastConfirmedOnSaleAt()).isNull();
        var first = listings.confirmStillOnSale(seller, id, key);
        var refreshed = listings.detail(seller, id);
        assertThat(refreshed.lastConfirmedOnSaleAt()).isEqualTo(first);
        assertThat(refreshed.version()).isEqualTo(listing.version());
        assertThat(refreshed.createdAt()).isEqualTo(listing.createdAt());
        assertThat(refreshed.updatedAt()).isEqualTo(listing.updatedAt());
        assertThat(listings.stockRemaining(TENANT, id)).isEqualTo(1);

        var order = trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(TENANT, id,
                seller.actorId(), buyer.actorId(), listing.title(), price, 1, "sale-confirm", null, null,
                Money.ZERO_CNY, null, List.of(), listing.version(), listing.version()),
                buyer, IdempotencyKey.of("it-sale-confirm-order"));
        assertThat(order.price()).isEqualTo(price);
        assertThat(listings.confirmStillOnSale(seller, id, key)).isEqualTo(first);
        assertThatThrownBy(() -> listings.confirmStillOnSale(seller, id, IdempotencyKey.of("it-sale-confirm-again")))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        assertThat(listings.detail(seller, id).state().name()).isEqualTo("LOCKED");

        trades.cancel(new TradeApplicationService.CancelOrder(TENANT, order.orderId(), null,
                "确认测试结束", "sale-confirm"), buyer);
        listings.remove(seller, new com.feige.v2.commerce.application.SecondhandListingApplicationService.RemoveListing(
                TENANT, id, null));
        listings.delete(seller, new com.feige.v2.commerce.application.SecondhandListingApplicationService.DeleteListing(
                TENANT, id));
        assertThatThrownBy(() -> listings.confirmStillOnSale(seller, id, key))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    void saleConfirmationWaitsForAnInFlightPurchase() throws Exception {
        var seller = actor(PublicId.random());
        var buyer = actor(PublicId.random());
        var price = Money.ofCnyMinor(1_200);
        var listing = listings.publish(seller,
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing(
                        TENANT, "并发确认用教材", "买家先占最后一件库存",
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel.GOOD,
                        price, null, List.of(),
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy.DM_ONLY,
                        false, null, null, null), IdempotencyKey.of("it-sale-confirm-race-listing"));
        var id = listing.listingId();
        var confirmationStarted = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var confirmation = transactions.inTransaction(() -> {
                trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(TENANT, id,
                        seller.actorId(), buyer.actorId(), listing.title(), price, 1, "sale-confirm-race", null, null),
                        buyer, IdempotencyKey.of("it-sale-confirm-race-order"));
                var pending = executor.submit(() -> {
                    confirmationStarted.countDown();
                    return listings.confirmStillOnSale(seller, id, IdempotencyKey.of("it-sale-confirm-race-seller"));
                });
                try {
                    assertThat(confirmationStarted.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(error);
                }
                assertThatThrownBy(() -> pending.get(500, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                return pending;
            });
            assertThatThrownBy(() -> confirmation.get(10, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .cause().isInstanceOfSatisfying(V2Exception.class,
                            error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        }
        assertThat(listings.detail(seller, id).lastConfirmedOnSaleAt()).isNull();
        assertThat(listings.stockRemaining(TENANT, id)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order WHERE listing_id=UUID_TO_BIN(?)",
                Integer.class, id.value())).isEqualTo(1);
    }

    @Test
    void offlineSaleClosesOnlyUnreservedStockAndKeepsPlatformHistory() throws Exception {
        var seller = actor(PublicId.random());
        var buyer = actor(PublicId.random());
        var price = Money.ofCnyMinor(2_000);
        var listing = listings.publish(seller,
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing(
                        TENANT, "线下售出测试教材", "只处理没有平台订单的剩余库存",
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel.GOOD,
                        price, null, List.of(),
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy.DM_ONLY,
                        false, null, null, null, null, 2), IdempotencyKey.of("it-offline-listing"));
        var id = listing.listingId();
        var key = IdempotencyKey.of("it-offline-seller");
        assertThatThrownBy(() -> listings.markSoldOffline(buyer, id, listing.version(), key))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThatThrownBy(() -> listings.markSoldOffline(actor(seller.actorId(), TENANT + 2), id, listing.version(), key))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);

        var buy = new TradeApplicationService.PlaceSecondhandOrder(TENANT, id, seller.actorId(), buyer.actorId(),
                listing.title(), price, 1, "offline-sale", null, null);
        var order = trades.placeOrder(buy, buyer, IdempotencyKey.of("it-offline-pending"));
        assertThat(listings.detail(seller, id).purchasable()).isTrue();
        assertThatThrownBy(() -> listings.markSoldOffline(seller, id, listing.version(), key))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        assertThat(listings.stockRemaining(TENANT, id)).isEqualTo(1);
        assertThat(listings.detail(seller, id).soldOfflineAt()).isNull();

        trades.cancel(new TradeApplicationService.CancelOrder(TENANT, order.orderId(), null,
                "取消待支付测试单", "offline-sale"), buyer);
        jdbc.update("UPDATE secondhand_order_arbitration SET has_open_case=TRUE "
                + "WHERE tenant_id=? AND order_id=UUID_TO_BIN(?)", TENANT, order.orderId().value());
        assertThatThrownBy(() -> listings.markSoldOffline(seller, id, listing.version(), key))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        jdbc.update("UPDATE secondhand_order_arbitration SET has_open_case=FALSE "
                + "WHERE tenant_id=? AND order_id=UUID_TO_BIN(?)", TENANT, order.orderId().value());
        assertThatThrownBy(() -> listings.markSoldOffline(seller, id, listing.version() + 1, key))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        var soldAt = listings.markSoldOffline(seller, id, listing.version(), key);
        assertThat(listings.markSoldOffline(seller, id, listing.version(), key)).isEqualTo(soldAt);
        var sold = listings.detail(buyer, id);
        assertThat(sold.state().name()).isEqualTo("SOLD");
        assertThat(sold.soldOfflineAt()).isEqualTo(soldAt);
        assertThat(sold.version()).isEqualTo(listing.version() + 1);
        assertThat(listings.stockRemaining(TENANT, id)).isZero();
        assertThat(listings.myListings(seller,
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.ListingPage(null, 20,
                        com.feige.v2.commerce.port.SecondhandListingRepository.SellerState.OFFLINE_SOLD)).items())
                .extracting(com.feige.v2.commerce.domain.trade.SecondhandListing::listingId).containsExactly(id);
        assertThatThrownBy(() -> trades.placeOrder(buy, buyer, IdempotencyKey.of("it-offline-after-sale")))
                .isInstanceOf(V2Exception.class);
        assertThat(orders.findById(order.orderId()).orElseThrow().orderState().name()).isEqualTo("CANCELLED");
        assertThat(orders.orderStatsFor(TENANT, seller.actorId()).sellerCompleted()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order WHERE listing_id=UUID_TO_BIN(?)",
                Integer.class, id.value())).isEqualTo(1);

        try (var connection = V2TestSchemas.dataSource(MYSQL).getConnection()) {
            var rollback = new org.springframework.core.io.ClassPathResource(
                    "db/migration/rollback/U245__secondhand_listing_sold_offline.sql");
            assertThatThrownBy(() -> org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(
                    connection, rollback))
                    .isInstanceOf(org.springframework.jdbc.datasource.init.ScriptStatementFailedException.class)
                    .hasRootCauseInstanceOf(java.sql.SQLException.class);
        }
        assertThat(listings.detail(seller, id).soldOfflineAt()).isEqualTo(soldAt);
    }

    @Test
    void pendingPurchaseCannotOvertakeAnOfflineSale() throws Exception {
        var seller = actor(PublicId.random());
        var buyer = actor(PublicId.random());
        var price = Money.ofCnyMinor(2_100);
        var listing = listings.publish(seller,
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing(
                        TENANT, "并发线下售出教材", "先登记线下售出，再提交平台下单",
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel.GOOD,
                        price, null, List.of(),
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy.DM_ONLY,
                        false, null, null, null), IdempotencyKey.of("it-offline-race-listing"));
        var id = listing.listingId();
        var started = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var purchase = transactions.inTransaction(() -> {
                listings.markSoldOffline(seller, id, listing.version(), IdempotencyKey.of("it-offline-race-seller"));
                var pending = executor.submit(() -> {
                    started.countDown();
                    return trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(TENANT, id,
                            seller.actorId(), buyer.actorId(), listing.title(), price, 1, "offline-race", null, null),
                            buyer, IdempotencyKey.of("it-offline-race-buyer"));
                });
                try {
                    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(error);
                }
                assertThatThrownBy(() -> pending.get(500, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                return pending;
            });
            assertThatThrownBy(() -> purchase.get(10, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .cause().isInstanceOfSatisfying(V2Exception.class,
                            error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        }
        assertThat(listings.detail(seller, id).soldOfflineAt()).isNotNull();
        assertThat(listings.stockRemaining(TENANT, id)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order WHERE listing_id=UUID_TO_BIN(?)",
                Integer.class, id.value())).isZero();
    }

    @Test
    void sellerStockAdjustmentRejectsStaleAvailabilityAndKeepsOrderReservations() {
        var seller = actor(PublicId.random());
        var buyer = actor(PublicId.random());
        Money price = Money.ofCnyMinor(500);
        var published = listings.publish(seller,
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing(
                        TENANT, "库存调整用教材", "同款教材",
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel.GOOD,
                        price, null, List.of(),
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy.DM_ONLY,
                        false, null, null, null, null, 3), IdempotencyKey.of("it-stock-adjust-listing"));
        var listingId = published.listingId();
        var order = trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(TENANT, listingId,
                seller.actorId(), buyer.actorId(), published.title(), price, 1, "stock-adjustment", null, null),
                buyer, IdempotencyKey.of("it-stock-adjust-order"));
        var stale = stockEdit(published, 3, 5);
        var key = IdempotencyKey.of("it-stock-adjust-seller");
        assertThatThrownBy(() -> listings.update(seller, stale, key))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(listings.stockRemaining(TENANT, listingId)).isEqualTo(2);
        assertThat(listings.detail(seller, listingId).version()).isEqualTo(published.version());
        var renewed = stockEdit(published, 2, 1);
        assertThatThrownBy(() -> listings.update(buyer, renewed, key))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);
        var updated = listings.update(seller, renewed, key);
        assertThat(updated.version()).isEqualTo(published.version() + 1);
        assertThat(listings.stockRemaining(TENANT, listingId)).isEqualTo(1);
        assertThatThrownBy(() -> listings.update(seller, renewed, key))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        trades.cancel(new TradeApplicationService.CancelOrder(TENANT, order.orderId(), null,
                "库存调整后取消", "stock-adjustment"), buyer);
        assertThat(listings.stockRemaining(TENANT, listingId)).isEqualTo(2);
    }

    private static com.feige.v2.commerce.application.SecondhandListingApplicationService.UpdateListing stockEdit(
            com.feige.v2.commerce.domain.trade.SecondhandListing listing, int observed, int desired) {
        var adjustment = new com.feige.v2.commerce.application.SecondhandListingApplicationService.StockAdjustment(
                listing.version(), observed, desired);
        return new com.feige.v2.commerce.application.SecondhandListingApplicationService.UpdateListing(
                TENANT, listing.listingId(), null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, adjustment);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    @DisplayName("100 个买家同时下单：只允许库存以内的预占成功")
    void concurrentOrdersConsumeConfiguredStockWithoutOverselling(int stock) throws Exception {
        PublicId seller = PublicId.random();
        var published = listings.publish(actor(seller),
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing(
                        TENANT, "并发测试库存教材", "每本可独立成交",
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel.GOOD,
                        Money.ofCnyMinor(500), null, List.of(),
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy.DM_ONLY,
                        false, null, null, null, null, stock),
                IdempotencyKey.of("it-stock-three-" + seller.value().substring(0, 8)));
        PublicId listingId = published.listingId();
        var buyers = java.util.stream.IntStream.range(0, 100).mapToObj(index -> PublicId.random()).toList();
        ExecutorService executor = Executors.newFixedThreadPool(buyers.size());
        CountDownLatch ready = new CountDownLatch(buyers.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            var outcomes = buyers.stream().map((buyer) -> CompletableFuture.supplyAsync(() -> {
                ready.countDown();
                try {
                    if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("并发购买闸门超时");
                    trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(TENANT, listingId, seller,
                                    buyer, published.title(), Money.ofCnyMinor(500), 1,
                                    "trace-multi-stock", null, null),
                            actor(buyer), IdempotencyKey.of("it-multi-stock-" + buyer.value()));
                    return new PlaceOutcome(true, null);
                } catch (V2Exception error) {
                    return new PlaceOutcome(false, error.errorCode());
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("多库存购买线程被中断", error);
                }
            }, executor)).toList();
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            CompletableFuture.allOf(outcomes.toArray(CompletableFuture<?>[]::new)).get(45, TimeUnit.SECONDS);
            var result = outcomes.stream().map(CompletableFuture::join).toList();
            assertThat(result.stream().filter(PlaceOutcome::succeeded).count()).isEqualTo(stock);
            assertThat(result.stream().filter(outcome -> !outcome.succeeded())
                    .map(PlaceOutcome::errorCode)).hasSize(100 - stock).containsOnly(ErrorCode.QUOTA_EXCEEDED);
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT available FROM secondhand_listing_stock "
                + "WHERE listing_id = UNHEX(REPLACE(?, '-', ''))", Integer.class, listingId.value())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_listing_reservation "
                + "WHERE listing_id = UNHEX(REPLACE(?, '-', '')) AND state = 'ACTIVE'",
                Integer.class, listingId.value())).isEqualTo(stock);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order WHERE listing_id=UUID_TO_BIN(?)",
                Integer.class, listingId.value())).isEqualTo(stock);
        assertThat(jdbc.queryForObject("SELECT state FROM secondhand_listing "
                + "WHERE id = UNHEX(REPLACE(?, '-', ''))", String.class, listingId.value()))
                .isEqualTo("LOCKED");
    }

    @Test
    void buyerReservationLimitSerializesAcrossListingsAndAllowsReplayAndRelease() throws Exception {
        long school = 98136L;
        long otherSchool = 98137L;
        var seller = actor(PublicId.random(), school);
        var buyer = actor(PublicId.random(), school);
        var defaults = SecondhandGlobalSettings.defaults();
        var ops = defaults.operational();
        var configured = new SecondhandGlobalSettings(defaults.quota(), defaults.membership(), defaults.graduationSeason(),
                defaults.imRetention(), defaults.moderation(), defaults.expiryHandling(), defaults.notificationTemplates(),
                defaults.feePolicy(), new SecondhandGlobalSettings.OperationalSettings(ops.creditRewards(), ops.wantControls(),
                        ops.reviewSla(), ops.publishBounds(), ops.sellerCountPolicy(), ops.saleReminder(),
                        ops.freeGiftPolicy(), 1));
        globalSettings.save(school, configured, seller.actorId(), null, Instant.now()).orElseThrow();
        globalSettings.save(otherSchool, configured, seller.actorId(), null, Instant.now()).orElseThrow();
        var first = buyerLimitCommand(seller, buyer, "a");
        var second = buyerLimitCommand(seller, buyer, "b");
        var firstKey = IdempotencyKey.of("buyer-quota-claim-a");
        var secondKey = IdempotencyKey.of("buyer-quota-claim-b");
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var firstResult = executor.submit(() -> tryPurchaseAfter(start, buyer, first, firstKey));
            var secondResult = executor.submit(() -> tryPurchaseAfter(start, buyer, second, secondKey));
            start.countDown();
            var a = firstResult.get(20, TimeUnit.SECONDS);
            var b = secondResult.get(20, TimeUnit.SECONDS);
            assertThat(java.util.Arrays.asList(a, b)).containsExactlyInAnyOrder(null, ErrorCode.QUOTA_EXCEEDED);
            var selected = a == ErrorCode.QUOTA_EXCEEDED ? second : first;
            var selectedKey = a == ErrorCode.QUOTA_EXCEEDED ? secondKey : firstKey;
            var pending = a == ErrorCode.QUOTA_EXCEEDED ? first : second;
            var pendingKey = a == ErrorCode.QUOTA_EXCEEDED ? firstKey : secondKey;
            var order = trades.placeOrder(selected, buyer, selectedKey);
            assertThat(trades.placeOrder(selected, buyer, selectedKey).orderId()).isEqualTo(order.orderId());
            var foreignBuyer = actor(buyer.actorId(), otherSchool);
            var foreign = buyerLimitCommand(actor(seller.actorId(), otherSchool), foreignBuyer, "foreign");
            assertThat(trades.placeOrder(foreign, foreignBuyer, IdempotencyKey.of("buyer-quota-foreign")).freeGift()).isTrue();
            trades.cancel(new TradeApplicationService.CancelOrder(school, order.orderId(), null,
                    "买家取消占用", "quota-test"), buyer);
            assertThat(trades.placeOrder(pending, buyer, pendingKey).freeGift()).isTrue();
        }
    }

    private TradeApplicationService.PlaceSecondhandOrder buyerLimitCommand(ActiveTenant seller, ActiveTenant buyer,
            String suffix) {
        long school = seller.tenantId();
        var gift = listings.publish(seller, new PublishListing(school, "赠送占单测试 " + suffix, "校内自取",
                SecondhandListing.ConditionLevel.GOOD, Money.ZERO_CNY, "BOOKS", List.of(),
                SecondhandListing.ContactPolicy.DM_ONLY, false, "图书馆门口", null, SecondhandListing.TradeMode.F2F),
                IdempotencyKey.of("buyer-quota-listing-" + suffix));
        return new TradeApplicationService.PlaceSecondhandOrder(school, gift.listingId(), seller.actorId(),
                buyer.actorId(), gift.title(), Money.ZERO_CNY, 1, "quota-test", null, null);
    }

    private ErrorCode tryPurchaseAfter(CountDownLatch start, ActiveTenant buyer,
            TradeApplicationService.PlaceSecondhandOrder command, IdempotencyKey key) throws InterruptedException {
        if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("下单并发闸门超时");
        try {
            trades.placeOrder(command, buyer, key);
            return null;
        } catch (V2Exception failure) {
            return failure.errorCode();
        }
    }

    @Test
    void homeFeedCapsTheFirstWindowAndContinuesWithoutDuplicateOrCrossSchoolGoods() {
        long school = 98146L;
        var seller = actor(PublicId.random(), school);
        var different = actor(PublicId.random(), school);
        var third = actor(PublicId.random(), school);
        var viewer = actor(PublicId.random(), school);
        saveHomeDisplay(seller, new SecondhandHomeDisplay(3, 3, 1, true), null);
        var first = exclusiveListing(seller, 1, "featured-first");
        var deferred = exclusiveListing(seller, 1, "featured-deferred");
        var featuredOther = exclusiveListing(different, 1, "featured-other");
        var fill = exclusiveListing(third, 1, "featured-fill");
        var zeroStock = exclusiveListing(third, 1, "featured-zero-stock");
        var foreign = exclusiveListing(actor(seller.actorId(), school + 1), 1, "featured-foreign");

        rankHome(zeroStock, 1);
        rankHome(first, 2);
        rankHome(deferred, 3);
        rankHome(featuredOther, 4);
        rankHome(foreign, 1);
        jdbc.update("UPDATE secondhand_listing_stock SET available=0 WHERE listing_id=UUID_TO_BIN(?)",
                zeroStock.listingId().value());
        var start = listings.browseHome(viewer, new ListingPage(null, 2));
        assertThat(start.page().items()).extracting(SecondhandListing::listingId)
                .containsExactly(first.listingId(), featuredOther.listingId());
        assertThat(start.badges()).containsOnlyKeys(first.listingId(), featuredOther.listingId());
        assertThat(start.badges().values()).containsOnly("FEATURED");
        String cursor = start.page().nextCursor();
        assertThat(cursor.length()).isLessThanOrEqualTo(512);

        exclusiveListing(third, 1, "featured-newer-than-anchor");
        var next = listings.browseHome(viewer, new ListingPage(cursor, 2));
        assertThat(next.page().items()).extracting(SecondhandListing::listingId)
                .containsExactly(fill.listingId(), deferred.listingId());
        assertThat(next.badges()).containsOnlyKeys(fill.listingId()).containsEntry(fill.listingId(), "FILL");
        assertThat(next.page().hasMore()).isFalse();
        saveHomeDisplay(actor(seller.actorId(), school + 1), new SecondhandHomeDisplay(3, 3, 1, true), null);
        assertThatThrownBy(() -> listings.browseHome(actor(viewer.actorId(), school + 1), new ListingPage(cursor, 2)))
                .isInstanceOfSatisfying(V2Exception.class, error ->
                        assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> listings.browseHome(viewer, new ListingPage(cursor + "x", 2)))
                .isInstanceOfSatisfying(V2Exception.class, error ->
                        assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        rankHome(featuredOther, 0);
        assertThatThrownBy(() -> listings.browseHome(viewer, new ListingPage(cursor, 2)))
                .isInstanceOfSatisfying(V2Exception.class, error ->
                        assertThat(error.errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT));
    }

    @Test
    void scarceHomeInventoryKeepsTheCapAndReturnsDeferredItemsOnTheNextPage() {
        long school = 98149L;
        var seller = actor(PublicId.random(), school);
        var buyer = actor(PublicId.random(), school);
        saveHomeDisplay(seller, new SecondhandHomeDisplay(4, 6, 1, false), null);
        var older = exclusiveListing(seller, 1, "short-older");
        var newer = exclusiveListing(seller, 1, "short-newer");
        rankHome(older, 1);

        var first = listings.browseHome(buyer, new ListingPage(null, 20));
        assertThat(first.page().items()).extracting(SecondhandListing::listingId).containsExactly(older.listingId());
        assertThat(first.badges()).containsEntry(older.listingId(), "FEATURED");
        assertThat(first.page().hasMore()).isTrue();
        var next = listings.browseHome(buyer, new ListingPage(first.page().nextCursor(), 20));
        assertThat(next.page().items()).extracting(SecondhandListing::listingId).containsExactly(newer.listingId());
        assertThat(next.page().hasMore()).isFalse();
        assertThat(next.badges()).isEmpty();

        saveHomeDisplay(seller, SecondhandHomeDisplay.defaults(), 1);
        assertThatThrownBy(() -> listings.browseHome(buyer, new ListingPage(first.page().nextCursor(), 20)))
                .isInstanceOfSatisfying(V2Exception.class, error ->
                        assertThat(error.errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT));
        var latest = listings.browseHome(buyer, new ListingPage(null, 20));
        assertThat(latest.page().items()).extracting(SecondhandListing::listingId)
                .containsExactly(newer.listingId(), older.listingId());
        assertThat(latest.badges()).isEmpty();
    }

    private void rankHome(SecondhandListing listing, int rank) {
        jdbc.update("UPDATE secondhand_listing SET `rank`=? WHERE id=UUID_TO_BIN(?)", rank, listing.listingId().value());
    }

    private void saveHomeDisplay(ActiveTenant seller, SecondhandHomeDisplay home, Integer version) {
        var defaults = SecondhandGlobalSettings.defaults();
        var ops = defaults.operational();
        var configured = new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(), defaults.expiryHandling(),
                defaults.notificationTemplates(), defaults.feePolicy(), new SecondhandGlobalSettings.OperationalSettings(
                        ops.creditRewards(), ops.wantControls(), ops.reviewSla(), ops.publishBounds(), ops.sellerCountPolicy(),
                        ops.saleReminder(), ops.freeGiftPolicy(), 0, 0, true, false, ops.searchAliases(), home));
        globalSettings.save(seller.tenantId(), configured, seller.actorId(), version, Instant.now()).orElseThrow();
    }

    @Test
    void exclusiveAcceptedOfferProtectsLastUnitAndConvertsToTheWinningOrder() {
        long school = 98140L;
        var seller = actor(PublicId.random(), school);
        var holder = actor(PublicId.random(), school);
        var other = actor(PublicId.random(), school);
        configureExclusiveOffers(seller, 1, 0);
        var item = exclusiveListing(seller, 2, "convert");
        var another = buyerLimitCommand(seller, holder, "exclusive-quota");

        var offer = offerService.makeOffer(holder, item.listingId(), 800, "CNY", null, item.version(),
                IdempotencyKey.of("exclusive-fixture-offer")).offer();
        var accepted = offerService.accept(seller, offer.id(), IdempotencyKey.of("exclusive-accept-first")).offer();
        assertThat(accepted.exclusiveReservation()).isTrue();
        assertThatThrownBy(() -> trades.placeOrder(another, holder, IdempotencyKey.of("exclusive-other-listing")))
                .isInstanceOfSatisfying(V2Exception.class, failure ->
                        assertThat(failure.errorCode()).isEqualTo(ErrorCode.QUOTA_EXCEEDED));
        jdbc.update("UPDATE secondhand_global_setting SET settings_json=JSON_SET(settings_json, "
                + "'$.operational.exclusiveOffersEnabled', CAST('false' AS JSON)) WHERE tenant_id=?", school);
        var first = new TradeApplicationService.PlaceSecondhandOrder(school, item.listingId(), seller.actorId(),
                other.actorId(), item.title(), item.price(), 1, "exclusive", null, null);
        trades.placeOrder(first, other, IdempotencyKey.of("exclusive-other-stock"));
        var competingBuyer = actor(PublicId.random(), school);
        var competing = new TradeApplicationService.PlaceSecondhandOrder(school, item.listingId(), seller.actorId(),
                competingBuyer.actorId(), item.title(), item.price(), 1, "exclusive", null, null);
        assertThatThrownBy(() -> trades.placeOrder(competing, competingBuyer, IdempotencyKey.of("exclusive-denied-order")))
                .isInstanceOfSatisfying(V2Exception.class, failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThatThrownBy(() -> offerService.find(actor(holder.actorId(), school + 1), offer.id()))
                .isInstanceOfSatisfying(V2Exception.class, failure ->
                        assertThat(failure.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));

        var current = listingRows.findByIdInTenant(item.listingId(), school).orElseThrow();
        var quote = trades.quoteCheckout(holder, current, accepted, Money.ZERO_CNY, null, null);
        var conversion = new TradeApplicationService.PlaceSecondhandOrder(school, item.listingId(), seller.actorId(),
                holder.actorId(), item.title(), accepted.amount(), 1, "exclusive", null, null, Money.ZERO_CNY,
                null, List.of(), current.version(), current.version(), accepted.id(), quote.quoteFingerprint());
        var key = IdempotencyKey.of("exclusive-conversion-order");
        var order = trades.placeOrder(conversion, holder, key);
        assertThat(trades.placeOrder(conversion, holder, key).orderId()).isEqualTo(order.orderId());
        var consumed = offerService.find(holder, offer.id());
        assertThat(consumed.state().name()).isEqualTo("CONSUMED");
        assertThat(consumed.orderId()).isEqualTo(order.orderId());
        assertThat(jdbc.queryForObject("SELECT available FROM secondhand_listing_stock WHERE listing_id=UUID_TO_BIN(?)",
                Integer.class, item.listingId().value())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order WHERE listing_id=UUID_TO_BIN(?)",
                Integer.class, item.listingId().value())).isEqualTo(2);
    }

    @Test
    void exclusiveWithdrawalAndExpiryReleaseStockAndRespectCooldownAndNotifications() {
        long school = 98142L;
        var seller = actor(PublicId.random(), school);
        var holder = actor(PublicId.random(), school);
        var other = actor(PublicId.random(), school);
        configureExclusiveOffers(seller, 1, 15);
        var item = exclusiveListing(seller, 1, "release");
        var id = item.listingId();
        var offer = offerService.makeOffer(holder, id, 800, "CNY", null, item.version(),
                IdempotencyKey.of("exclusive-release-offer")).offer();
        offerService.accept(seller, offer.id(), IdempotencyKey.of("exclusive-release-accept"));
        var accepted = offerService.find(holder, offer.id());
        assertThat(restock.state(holder, id).exclusiveUntil()).isNull();
        assertThat(restock.state(other, id).exclusiveUntil()).isEqualTo(accepted.expiresAt());
        assertThat(restock.set(other, id, true, IdempotencyKey.of("exclusive-release-subscribe")).canSubscribe()).isTrue();
        var due = restock.due(100).stream().filter(row -> row.listingId().equals(id)).findFirst().orElseThrow();
        restock.dispatch(due, (userId, tenant) -> actor(userId, tenant));
        assertThat(noticeOfKind(id, "secondhand.sale.restock")).isZero();

        var cancelKey = IdempotencyKey.of("exclusive-release-cancel");
        assertThat(offerService.cancel(holder, offer.id(), cancelKey).offer().state().name()).isEqualTo("CANCELLED");
        assertThat(offerService.cancel(holder, offer.id(), cancelKey).offer().state().name()).isEqualTo("CANCELLED");
        var newOffer = offerService.makeOffer(holder, id, 780, "CNY", null, item.version(),
                IdempotencyKey.of("exclusive-release-repeat")).offer();
        assertThatThrownBy(() -> offerService.accept(seller, newOffer.id(), IdempotencyKey.of("exclusive-repeat-denied")))
                .isInstanceOfSatisfying(V2Exception.class, error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        jdbc.update("UPDATE secondhand_restock_subscription SET next_check_at=UTC_TIMESTAMP(6) "
                + "WHERE tenant_id=? AND listing_id=UUID_TO_BIN(?)", school, id.value());
        restock.dispatch(due, (userId, tenant) -> actor(userId, tenant));
        restock.dispatch(due, (userId, tenant) -> actor(userId, tenant));
        assertThat(noticeOfKind(id, "secondhand.sale.restock")).isEqualTo(1);

        var alternative = offerService.makeOffer(other, id, 810, "CNY", null, item.version(),
                IdempotencyKey.of("exclusive-expiring-offer")).offer();
        offerService.accept(seller, alternative.id(), IdempotencyKey.of("exclusive-expiring-accept"));
        jdbc.update("UPDATE secondhand_offer SET expires_at=UTC_TIMESTAMP(6) - INTERVAL 1 SECOND WHERE id=UUID_TO_BIN(?)",
                alternative.id().value());
        var buyerAfterExpiry = actor(PublicId.random(), school);
        var ordinary = new TradeApplicationService.PlaceSecondhandOrder(school, id, seller.actorId(),
                buyerAfterExpiry.actorId(), item.title(), item.price(), 1, "exclusive-expired", null, null);
        // 购买时尚未扫掉 ACCEPTED 行，只按原截止时间释放。
        assertThat(restock.state(buyerAfterExpiry, id).exclusiveUntil()).isNull();
        assertThat(trades.placeOrder(ordinary, buyerAfterExpiry, IdempotencyKey.of("exclusive-expired-order")).listingId()).isEqualTo(id);
    }

    @Test
    void sellerCannotMarkExclusiveStockSoldOfflineWhileTheWindowIsActive() {
        long school = 98144L;
        var seller = actor(PublicId.random(), school);
        var buyer = actor(PublicId.random(), school);
        configureExclusiveOffers(seller, 0, 0);
        var item = exclusiveListing(seller, 1, "seller");
        var offer = offerService.makeOffer(buyer, item.listingId(), 800, "CNY", null, item.version(),
                IdempotencyKey.of("exclusive-offer-seller-guard")).offer();
        offerService.accept(seller, offer.id(), IdempotencyKey.of("exclusive-accept-seller-guard"));
        var offlineKey = IdempotencyKey.of("exclusive-offline-seller-guard");
        assertThatThrownBy(() -> listings.markSoldOffline(seller, item.listingId(), item.version(), offlineKey))
                .isInstanceOfSatisfying(V2Exception.class, error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThatThrownBy(() -> listings.remove(seller,
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.RemoveListing(
                        school, item.listingId(), null)))
                .isInstanceOfSatisfying(V2Exception.class, error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        offerService.cancel(buyer, offer.id(), IdempotencyKey.of("exclusive-cancel-seller-guard"));
        assertThat(listings.markSoldOffline(seller, item.listingId(), item.version(), offlineKey)).isNotNull();
    }

    @Test
    void saleExpiryWaitsForAnExclusiveOfferToEndBeforeHidingTheListing() {
        long school = 98145L;
        var seller = actor(PublicId.random(), school);
        var buyer = actor(PublicId.random(), school);
        var clock = TimeProvider.mutable(Instant.now());
        var reminderRule = new SecondhandGlobalSettings.SaleReminder(true, 1, 1, 1, 1,
                SecondhandGlobalSettings.SaleExpiryAction.HIDE, List.of());
        configureExclusiveOffers(seller, 0, 0, reminderRule);
        var item = exclusiveListing(seller, 1, "sale-expiry");
        PublicId id = item.listingId();
        jdbc.update("UPDATE secondhand_listing SET created_at=? WHERE id=UUID_TO_BIN(?)",
                java.sql.Timestamp.from(clock.now().minus(Duration.ofDays(4))), id.value());
        transactions.inTransaction(() -> {
            var candidate = listingRows.findSaleReminderForUpdate(school, id).orElseThrow();
            assertThat(listingRows.recordSaleReminder(school, id, candidate.anchor(),
                    clock.now().minus(Duration.ofDays(3)), 1)).isTrue();
            assertThat(listingRows.recordSaleExpiryWarning(school, id, candidate.anchor(),
                    clock.now().minus(Duration.ofDays(2)), clock.now().minus(Duration.ofDays(1)))).isTrue();
            return null;
        });
        var offer = offerService.makeOffer(buyer, id, 800, "CNY", null, item.version(),
                IdempotencyKey.of("exclusive-expiry-scan-offer")).offer();
        offerService.accept(seller, offer.id(), IdempotencyKey.of("exclusive-expiry-scan-accept"));
        var worker = new SecondhandSaleReminderWorker(globalSettings, listingRows, orders, notifications, clock,
                transactions, offerRows);
        worker.dispatch();
        assertThat(listingRows.findByIdInTenant(id, school).orElseThrow().purchasable()).isTrue();
        assertThat(noticeOfKind(id, "secondhand.sale.expired")).isZero();
        clock.advance(Duration.ofHours(3));
        worker.dispatch();
        assertThat(listingRows.findByIdInTenant(id, school).orElseThrow().state()).isEqualTo(SecondhandListing.State.REMOVED);
        assertThat(noticeOfKind(id, "secondhand.sale.expired")).isOne();
    }

    @Test
    void concurrentSellerAcceptsAndOpenPurchaseShareLastUnit() throws Exception {
        long school = 98143L;
        var seller = actor(PublicId.random(), school);
        var firstBuyer = actor(PublicId.random(), school);
        var secondBuyer = actor(PublicId.random(), school);
        var regularBuyer = actor(PublicId.random(), school);
        configureExclusiveOffers(seller, 0, 0);
        var item = exclusiveListing(seller, 1, "race");
        var first = offerService.makeOffer(firstBuyer, item.listingId(), 800, "CNY", null, item.version(),
                IdempotencyKey.of("exclusive-race-offer-one")).offer();
        var second = offerService.makeOffer(secondBuyer, item.listingId(), 850, "CNY", null, item.version(),
                IdempotencyKey.of("exclusive-race-offer-two")).offer();
        var regular = new TradeApplicationService.PlaceSecondhandOrder(school, item.listingId(), seller.actorId(),
                regularBuyer.actorId(), item.title(), item.price(), 1, "exclusive-race", null, null);
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(3)) {
            var firstResult = workers.submit(() -> tryAcceptAfter(start, seller, first.id(), "one"));
            var secondResult = workers.submit(() -> tryAcceptAfter(start, seller, second.id(), "two"));
            var purchaseResult = workers.submit(() -> tryPurchaseAfter(start, regularBuyer, regular,
                    IdempotencyKey.of("exclusive-race-order")));
            start.countDown();
            var outcomes = java.util.stream.Stream.of(firstResult.get(15, TimeUnit.SECONDS),
                    secondResult.get(15, TimeUnit.SECONDS), purchaseResult.get(15, TimeUnit.SECONDS)).toList();
            assertThat(outcomes).containsExactlyInAnyOrder(null, ErrorCode.CONFLICT, ErrorCode.CONFLICT);
        }
    }

    private ErrorCode tryAcceptAfter(CountDownLatch start, ActiveTenant seller, PublicId offer, String suffix)
            throws InterruptedException {
        if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("议价并发闸门超时");
        try {
            offerService.accept(seller, offer, IdempotencyKey.of("exclusive-race-accept-" + suffix));
            return null;
        } catch (V2Exception failure) {
            return failure.errorCode();
        }
    }

    private void configureExclusiveOffers(ActiveTenant seller, int limit, int cooldown) {
        configureExclusiveOffers(seller, limit, cooldown, SecondhandGlobalSettings.SaleReminder.defaults());
    }

    private void configureExclusiveOffers(ActiveTenant seller, int limit, int cooldown,
                                          SecondhandGlobalSettings.SaleReminder reminder) {
        var defaults = SecondhandGlobalSettings.defaults();
        var ops = defaults.operational();
        var configured = new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(), defaults.expiryHandling(),
                defaults.notificationTemplates(), defaults.feePolicy(), new SecondhandGlobalSettings.OperationalSettings(
                        ops.creditRewards(), ops.wantControls(), ops.reviewSla(), ops.publishBounds(), ops.sellerCountPolicy(),
                        reminder, ops.freeGiftPolicy(), limit, cooldown, true, true));
        globalSettings.save(seller.tenantId(), configured, seller.actorId(), null, Instant.now()).orElseThrow();
    }

    private SecondhandListing exclusiveListing(ActiveTenant seller, int units, String suffix) {
        return listings.publish(seller, new PublishListing(seller.tenantId(), "独占购买教材 " + suffix, "校园自取",
                SecondhandListing.ConditionLevel.GOOD, Money.ofCnyMinor(1000), "BOOKS", List.of(),
                SecondhandListing.ContactPolicy.DM_ONLY, false, "图书馆门口", null,
                SecondhandListing.TradeMode.F2F, 0, units), IdempotencyKey.of("exclusive-listing-" + suffix));
    }

    @Test
    void restockSubscriptionsSendOnceAfterReleaseAndRespectWithdrawalAndSchool() throws Exception {
        long school = 98139L;
        var seller = actor(PublicId.random(), school);
        var buyer = actor(PublicId.random(), school);
        var waiting = actor(PublicId.random(), school);
        var withdrawn = actor(PublicId.random(), school);
        var command = buyerLimitCommand(seller, buyer, "restock");
        var opened = trades.placeOrder(command, buyer, IdempotencyKey.of("restock-take-stock"));
        var listing = opened.listingId();
        var subscribeKey = IdempotencyKey.of("restock-watch-active");
        assertThat(restock.set(waiting, listing, true, subscribeKey).subscribed()).isTrue();
        assertThat(restock.set(waiting, listing, true, subscribeKey).subscribed()).isTrue();
        var foreign = actor(waiting.actorId(), school + 1);
        assertThatThrownBy(() -> restock.set(foreign, listing, true, IdempotencyKey.of("restock-foreign")))
                .isInstanceOfSatisfying(V2Exception.class, error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        var withdrawnKey = IdempotencyKey.of("restock-watch-withdrawn");
        restock.set(withdrawn, listing, true, withdrawnKey);
        restock.set(withdrawn, listing, false, IdempotencyKey.of("restock-withdraw"));
        assertThat(restock.set(withdrawn, listing, true, withdrawnKey).subscribed()).isFalse();
        var expired = actor(PublicId.random(), school);
        restock.set(expired, listing, true, IdempotencyKey.of("restock-watch-expired"));
        jdbc.update("UPDATE secondhand_restock_subscription SET expires_at=UTC_TIMESTAMP(6) - INTERVAL 1 SECOND "
                + "WHERE tenant_id=? AND subscriber_id=UUID_TO_BIN(?)", school, expired.actorId().value());
        var expiredCandidate = restock.due(100).stream().filter(row -> row.subscriberId().equals(expired.actorId()))
                .findFirst().orElseThrow();
        restock.dispatch(expiredCandidate, (userId, tenant) -> actor(userId, tenant));
        assertThat(restock.state(expired, listing).subscribed()).isFalse();

        var candidates = restock.due(100);
        assertThat(candidates.stream().filter(row -> row.listingId().equals(listing))).hasSize(1);
        var reservation = candidates.stream().filter(row -> row.listingId().equals(listing)).findFirst().orElseThrow();
        restock.dispatch(reservation, (userId, tenant) -> actor(userId, tenant));
        assertThat(noticeOfKind(listing, "secondhand.sale.restock")).isZero();
        var removedMember = actor(PublicId.random(), school);
        restock.set(removedMember, listing, true, IdempotencyKey.of("restock-member-removed"));
        trades.cancel(new TradeApplicationService.CancelOrder(school, opened.orderId(), null,
                "取消并恢复库存", "restock-test"), buyer);
        jdbc.update("UPDATE secondhand_restock_subscription SET next_check_at=UTC_TIMESTAMP(6) "
                + "WHERE tenant_id=? AND listing_id=UUID_TO_BIN(?)", school, listing.value());
        var removedCandidate = restock.due(100).stream()
                .filter(row -> row.subscriberId().equals(removedMember.actorId())).findFirst().orElseThrow();
        restock.dispatch(removedCandidate, (userId, tenant) -> {
            throw ErrorCode.TENANT_SWITCH_NOT_ALLOWED.of("测试账号已离开学校");
        });
        try (var executors = Executors.newFixedThreadPool(2)) {
            var first = executors.submit(() -> restock.dispatch(reservation, (userId, tenant) -> actor(userId, tenant)));
            var second = executors.submit(() -> restock.dispatch(reservation, (userId, tenant) -> actor(userId, tenant)));
            first.get(15, TimeUnit.SECONDS);
            second.get(15, TimeUnit.SECONDS);
        }
        assertThat(noticeOfKind(listing, "secondhand.sale.restock")).isEqualTo(1);
        assertThat(restock.state(waiting, listing).subscribed()).isFalse();
    }

    @Test
    void buyerCancellationCooldownUsesOnlyTheBuyersOwnCancellationOfTheSameListing() {
        long school = 98138L;
        var seller = actor(PublicId.random(), school);
        var buyer = actor(PublicId.random(), school);
        globalSettings.save(school, SecondhandGlobalSettings.defaults(), seller.actorId(), null, Instant.now()).orElseThrow();
        jdbc.update("UPDATE secondhand_global_setting SET settings_json=JSON_SET(settings_json, "
                + "'$.operational.buyerCancellationCooldownMinutes', 15) WHERE tenant_id=?", school);
        var command = buyerLimitCommand(seller, buyer, "cooldown");
        var opened = trades.placeOrder(command, buyer, IdempotencyKey.of("buyer-cooldown-initial"));
        trades.cancel(new TradeApplicationService.CancelOrder(school, opened.orderId(), null,
                "买家取消占用", "cooldown-test"), buyer);
        var retryKey = IdempotencyKey.of("buyer-cooldown-retry");
        assertThatThrownBy(() -> trades.placeOrder(command, buyer, retryKey))
                .isInstanceOfSatisfying(V2Exception.class, error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        var current = listingRows.findByIdInTenant(command.listingId(), school).orElseThrow();
        assertThatThrownBy(() -> trades.quoteCheckout(buyer, current, null, Money.ZERO_CNY, null, null))
                .isInstanceOfSatisfying(V2Exception.class, error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        var another = buyerLimitCommand(seller, buyer, "cooldown-other");
        assertThat(trades.placeOrder(another, buyer, IdempotencyKey.of("buyer-cooldown-other")).freeGift()).isTrue();
        var peer = actor(PublicId.random(), school);
        var peerCommand = new TradeApplicationService.PlaceSecondhandOrder(school, command.listingId(),
                seller.actorId(), peer.actorId(), command.itemTitle(), Money.ZERO_CNY, 1, "cooldown-test", null, null);
        var peerOrder = trades.placeOrder(peerCommand, peer, IdempotencyKey.of("buyer-cooldown-peer"));
        var administrator = new ActiveTenant(peer.actorId(), school, school,
                com.feige.v2.contracts.tenant.ActorRole.SCHOOL_ADMIN, 1L, Set.of());
        trades.cancel(new TradeApplicationService.CancelOrder(school, peerOrder.orderId(), "test-approval",
                "管理员取消占用", "cooldown-test"), administrator);
        var peerRetry = trades.placeOrder(peerCommand, peer, IdempotencyKey.of("buyer-cooldown-peer-again"));
        trades.close(new TradeApplicationService.CloseOrder(school, peerRetry.orderId(), null,
                "关闭未成交订单", "cooldown-test"), peer);
        jdbc.update("UPDATE trade_order_move SET moved_at=moved_at - INTERVAL 20 MINUTE "
                + "WHERE tenant_id=? AND aggregate_id=UUID_TO_BIN(?) AND action='secondhand.cancel'",
                school, opened.orderId().value());
        assertThat(trades.placeOrder(command, buyer, retryKey).freeGift()).isTrue();
    }

    @Test
    void giftPolicyStopsNewClaimsWithoutInvalidatingAnExistingOrder() {
        long school = 98135L;
        var seller = actor(PublicId.random(), school);
        var buyer = actor(PublicId.random(), school);
        var laterBuyer = actor(PublicId.random(), school);
        var gift = listings.publish(seller, new PublishListing(school, "免费赠送教材", "校内自取",
                SecondhandListing.ConditionLevel.GOOD, Money.ZERO_CNY, "BOOKS", List.of(),
                SecondhandListing.ContactPolicy.DM_ONLY, false, "图书馆门口", null,
                SecondhandListing.TradeMode.F2F, 0, 2), IdempotencyKey.of("gift-policy-publish"));
        var firstClaim = new TradeApplicationService.PlaceSecondhandOrder(school, gift.listingId(),
                seller.actorId(), buyer.actorId(), gift.title(), Money.ZERO_CNY, 1, "gift-policy", null, null);
        var firstKey = IdempotencyKey.of("gift-policy-first-claim");
        var established = trades.placeOrder(firstClaim, buyer, firstKey);

        var defaults = SecondhandGlobalSettings.defaults();
        var ops = defaults.operational();
        var restricted = new SecondhandGlobalSettings(defaults.quota(), defaults.membership(), defaults.graduationSeason(),
                defaults.imRetention(), defaults.moderation(), defaults.expiryHandling(), defaults.notificationTemplates(),
                defaults.feePolicy(), new SecondhandGlobalSettings.OperationalSettings(ops.creditRewards(),
                        ops.wantControls(), ops.reviewSla(), ops.publishBounds(), ops.sellerCountPolicy(),
                        ops.saleReminder(), new SecondhandGlobalSettings.FreeGiftPolicy(true, List.of("BOOKS"))));
        var saved = globalSettings.save(school, restricted, seller.actorId(), null, Instant.now()).orElseThrow();
        var laterClaim = new TradeApplicationService.PlaceSecondhandOrder(school, gift.listingId(),
                seller.actorId(), laterBuyer.actorId(), gift.title(), Money.ZERO_CNY, 1, "gift-policy", null, null);
        var laterKey = IdempotencyKey.of("gift-policy-later-claim");
        var current = listingRows.findByIdInTenant(gift.listingId(), school).orElseThrow();
        assertThatThrownBy(() -> trades.quoteCheckout(laterBuyer, current, null, Money.ZERO_CNY, null, null))
                .isInstanceOfSatisfying(V2Exception.class, error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
        assertThatThrownBy(() -> trades.placeOrder(laterClaim, laterBuyer, laterKey))
                .isInstanceOfSatisfying(V2Exception.class, error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
        assertThat(trades.placeOrder(firstClaim, buyer, firstKey).orderId()).isEqualTo(established.orderId());
        assertThat(jdbc.queryForObject("SELECT available FROM secondhand_listing_stock "
                        + "WHERE tenant_id=? AND listing_id=UUID_TO_BIN(?)",
                Integer.class, school, gift.listingId().value())).isEqualTo(1);

        globalSettings.save(school, defaults, seller.actorId(), (int) saved.version(), Instant.now()).orElseThrow();
        assertThat(trades.placeOrder(laterClaim, laterBuyer, laterKey).freeGift()).isTrue();
    }

    @Test
    @DisplayName("并发领取同一件免费赠送商品：只允许一人成功且订单/预约/库存一致")
    void concurrentFreeGiftClaimsAllowOnlyOneBuyer() throws Exception {
        PublicId seller = PublicId.random();
        PublicId firstBuyer = PublicId.random();
        PublicId secondBuyer = PublicId.random();
        var published = listings.publish(actor(seller),
                new com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing(
                        TENANT, "并发领取免费赠送", "真库双人竞争只允许一位领取",
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel.GOOD,
                        Money.ZERO_CNY, null, java.util.List.of(),
                        com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy.DM_ONLY,
                        false, null, null, null),
                IdempotencyKey.of("it-gift-listing-" + seller.value().substring(0, 8)));
        PublicId listingId = published.listingId();
        Integer ordersBefore = jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order", Integer.class);
        Integer reservationsBefore = jdbc.queryForObject(
                "SELECT COUNT(*) FROM secondhand_listing_reservation", Integer.class);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            CompletableFuture<PlaceOutcome> first = giftClaim(executor, ready, start, listingId, published.title(),
                    seller, firstBuyer, "it-gift-claim-a-" + listingId.value().substring(0, 8));
            CompletableFuture<PlaceOutcome> second = giftClaim(executor, ready, start, listingId, published.title(),
                    seller, secondBuyer, "it-gift-claim-b-" + listingId.value().substring(0, 8));

            assertThat(ready.await(10, TimeUnit.SECONDS)).as("两个领取请求都已到达并发闸门").isTrue();
            start.countDown();
            PlaceOutcome firstOutcome = first.get(30, TimeUnit.SECONDS);
            PlaceOutcome secondOutcome = second.get(30, TimeUnit.SECONDS);

            assertThat(java.util.List.of(firstOutcome, secondOutcome).stream().filter(PlaceOutcome::succeeded).count())
                    .as("单件赠送库存只允许一个并发领取成功").isEqualTo(1);
            assertThat(java.util.List.of(firstOutcome, secondOutcome).stream()
                    .filter(outcome -> !outcome.succeeded()).map(PlaceOutcome::errorCode))
                    .containsExactly(ErrorCode.QUOTA_EXCEEDED);
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).as("领取线程已退出").isTrue();
        }

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order", Integer.class))
                .as("失败方订单与事务一同回滚").isEqualTo(ordersBefore + 1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_order "
                        + "WHERE listing_id = UNHEX(REPLACE(?, '-', '')) AND tenant_id = ? AND free_gift = 1",
                Integer.class, listingId.value(), TENANT)).as("唯一成功订单必须保留赠送标记").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_listing_reservation "
                        + "WHERE listing_id = UNHEX(REPLACE(?, '-', '')) AND tenant_id = ? AND state = 'ACTIVE'",
                Integer.class, listingId.value(), TENANT)).as("只保留一条有效库存预约").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT available FROM secondhand_listing_stock "
                        + "WHERE listing_id = UNHEX(REPLACE(?, '-', '')) AND tenant_id = ?",
                Integer.class, listingId.value(), TENANT)).as("唯一领取后库存恰好归零").isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_listing_reservation", Integer.class))
                .as("预约总量只增加一条").isEqualTo(reservationsBefore + 1);

        var createdAt = jdbc.queryForObject("SELECT created_at FROM secondhand_order "
                        + "WHERE listing_id = UNHEX(REPLACE(?, '-', '')) AND tenant_id = ?",
                java.time.LocalDateTime.class, listingId.value(), TENANT);
        var deadline = jdbc.queryForObject("SELECT gift_claim_deadline_at FROM secondhand_order "
                        + "WHERE listing_id = UNHEX(REPLACE(?, '-', '')) AND tenant_id = ?",
                java.time.LocalDateTime.class, listingId.value(), TENANT);
        assertThat(deadline).as("下单时按学校当前 2 小时设置冻结领取截止时刻")
                .isEqualTo(createdAt.plusHours(2));
        tradeNodeSettings.saveVersioned(TENANT, SecondhandTradeNodeSettings.of(7, 48, 1), PublicId.random(),
                java.time.Instant.now(), 1);
        assertThat(orders.findDueFreeGiftClaims(createdAt.toInstant(java.time.ZoneOffset.UTC).plusSeconds(90 * 60L),
                null, 20).items()).as("缩短后台设置不能追溯到期已创建订单").isEmpty();
        assertThat(orders.findDueFreeGiftClaims(deadline.toInstant(java.time.ZoneOffset.UTC), null, 20).items())
                .singleElement().satisfies(candidate -> {
                    assertThat(candidate.order().listingId()).isEqualTo(listingId);
                    assertThat(candidate.deadline()).isEqualTo(deadline.toInstant(java.time.ZoneOffset.UTC));
                });
    }

    private CompletableFuture<PlaceOutcome> giftClaim(ExecutorService executor, CountDownLatch ready,
            CountDownLatch start, PublicId listingId, String title, PublicId seller, PublicId buyer,
            String idempotencyKey) {
        return CompletableFuture.supplyAsync(() -> {
            ready.countDown();
            try {
                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("并发领取闸门超时");
                }
                trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(TENANT, listingId, seller, buyer,
                        title, Money.ZERO_CNY, 1, "trace-gift-it", null, null), actor(buyer),
                        IdempotencyKey.of(idempotencyKey));
                return new PlaceOutcome(true, null);
            } catch (V2Exception error) {
                return new PlaceOutcome(false, error.errorCode());
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("并发领取线程被中断", error);
            }
        }, executor);
    }

    private record PlaceOutcome(boolean succeeded, ErrorCode errorCode) {
    }
}
