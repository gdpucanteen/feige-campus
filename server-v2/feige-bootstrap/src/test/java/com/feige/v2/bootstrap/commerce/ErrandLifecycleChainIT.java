package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.sql.DataSource;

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
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.money.JooqLedgerRepository;
import com.feige.v2.infrastructure.db.money.JooqPaymentOrderRepository;
import com.feige.v2.infrastructure.db.money.JooqSettlementRepository;
import com.feige.v2.infrastructure.db.money.JooqWalletRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.SettlementSubmission;
import com.feige.v2.commerce.config.CommerceConfiguration;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.port.SettlementCommandPort.Outcome;
import com.feige.v2.infrastructure.db.money.JooqCallbackInboxRepository;
import com.feige.v2.infrastructure.db.money.JooqCompensationCaseRepository;
import com.feige.v2.infrastructure.db.money.JooqMoneyAuditTrail;
import com.feige.v2.infrastructure.db.money.JooqMoneyDurableJobRepository;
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
 * 跑腿单全生命周期真库 IT（VC-157）。
 *
 * <p>VC-150 之前跑腿单在真 MySQL 上<b>根本无法诞生</b>（rider_income_minor 非空约束
 * 与聚合"NULL=未固化"契约互斥，读写同死）；本类是 V24 修复意义的终极验证——
 * 完整业务链在真库上一次走通：
 *
 * <pre>下单 → 渠道支付（bizId 绑定跑腿单）→ 交易域收单 → 骑手接单 → 取货 → 送达
 *  → 完成固化收益 → RIDER_EARNING 命令入队 → 资金域出账 → 结算回执 SETTLED</pre>
 *
 * <p>幂等性质同步钉死：同一完成命令重复投递，队列只落一行、回执重放版本不变。
 * 单元层 {@code ErrandSettlementIdempotencyTest} 已穷举权限与状态机；本类补真库跨上下文闭环。
 *
 * <p><b>骑手账户不预置</b>（P0-3 回归点）：完成事务必须自己把骑手的"待结算收益"账户开出来。
 * 修复前本类在这里手工 {@code openWallet(tenant, rider)}，真库断点被替身与播种双双掩住。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("跑腿全生命周期（真库）：下单→支付→接单→取送→完成固化收益→资金出账→SETTLED")
class ErrandLifecycleChainIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9401L;
    private static final String MERCHANT = "156009401";
    private static final Money FEE = Money.ofCnyMinor(1_200L);
    private static final byte[] CIPHER_KEY = "errand-lifecycle-it-key-01234567".getBytes();
    private static final byte[] CURSOR_SECRET = "errand-lifecycle-it-cursor-0123456".getBytes();

    /** 与 {@code ErrandOrderStateMachineTest} 同参数的合法快照；证据 DISABLED（IT 无真实媒体事实）。 */
    private static final com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy V4_POLICY =
            new com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy(1,
                    com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy.disabled(),
                    com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy.disabled(),
                    30, 48, 5, 180, 7, false);

    private static JdbcTemplate jdbc;
    private static ErrandApplicationService errands;
    private static PaymentApplicationService moneyPayments;
    private static SettlementApplicationService moneySettlements;
    private static JooqLedgerRepository ledgerStore;
    private static MoneyIdGenerator ids;
    private static org.jooq.DSLContext dsl;
    private static TimeProvider time;
    private static JooqUnitOfWork unitOfWork;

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
        time = TimeProvider.system();
        var cipher = new AesGcmCipher(CIPHER_KEY);
        unitOfWork = new JooqUnitOfWork(dsl);
        var cursors = new com.feige.v2.kernel.pagination.CursorCodec(CURSOR_SECRET, Duration.ofMinutes(30));
        ids = new MoneyIdGenerator(time, new SecureRandom());

        ledgerStore = new JooqLedgerRepository(dsl, cursors, time);
        var wallets = new JooqWalletRepository(dsl, time);
        LedgerApplicationService ledger = new LedgerApplicationService(ledgerStore, wallets, ids, time,
                MoneyPolicy.defaults(), unitOfWork);
        DomainEventPublisher events = event -> {
        };
        com.feige.v2.commerce.port.DomainEventPublisher commerceEvents = event -> {
        };
        moneyPayments = new PaymentApplicationService(new JooqPaymentOrderRepository(dsl, cursors, time),
                new JooqCallbackInboxRepository(dsl, cipher),
                new JooqCompensationCaseRepository(dsl, cipher),
                new com.feige.v2.infrastructure.db.money.JooqIdempotentCommandRepository(dsl, cipher,
                        Duration.ofDays(7)),
                ledger, new StubGateway(), events,
                new JooqMoneyDurableJobRepository(dsl, time),
                new JooqMoneyAuditTrail(dsl, cipher),
                MoneyPolicy.defaults(), MerchantRouting.forWechatFamily(Map.of(MERCHANT, TENANT),
                        Map.of(TENANT, MERCHANT)), unitOfWork, time, ids);
        moneySettlements = new SettlementApplicationService(new JooqSettlementRepository(dsl, cursors, time),
                ledger, events, new JooqMoneyAuditTrail(dsl, cipher), unitOfWork, time, ids);

        var configuration = CommerceConfiguration.productionDefaults(PublicId.random());
        var services = configuration.compose(
                V4CommercePortBundles.full(dsl, cipher, time, commerceEvents), unitOfWork);
        errands = services.errands();
        errands.setCampusZoneService(new com.feige.v2.commerce.application.ErrandCampusZoneService(
                new com.feige.v2.infrastructure.db.commerce.JooqErrandCampusZoneRepository(dsl),
                new com.feige.v2.infrastructure.db.commerce.JooqErrandCampusPolicyRepository(dsl), time,
                unitOfWork));
    }

    @Test
    @DisplayName("全生命周期：下单→渠道支付→接单→取送→完成固化收益→RIDER_EARNING 出账→SETTLED；重复完成幂等")
    void errandLifecycleEndToEndOnRealDatabase() {
        long tenant = TENANT;
        PublicId publisher = PublicId.random();
        PublicId rider = PublicId.random();
        ActiveTenant publisherActor = actor(publisher, ActorRole.STUDENT);
        ActiveTenant riderActor = actor(rider, ActorRole.STUDENT);
        ActiveTenant adminActor = actor(PublicId.random(), ActorRole.SCHOOL_ADMIN);
        LedgerAccount publisherWallet = openWallet(tenant, publisher);
        // 骑手账户刻意不预置：完成事务必须自己"缺才开"出收款方账户（P0-3 回归点）。
        // 旧代码在这里 openWallet(tenant, rider)，把缺陷掩得干干净净。
        LedgerAccount escrow = openPlatformEscrow(tenant);
        openPlatformCash(tenant);
        Money escrowStart = balance(escrow.accountId());
        seedRiderProfile(tenant, rider);

        // ① 下单：跑腿单从此可以在真库上诞生（V24 之前 insert 写 NULL 即死）。
        // V4 起开单必须冻结履约策略快照；本 IT 走收货码/管理员完成路径，证据策略整体 DISABLED
        // （媒体上下文在 IT 里没有真实上传事实可挂）。
        Instant now = Instant.now();
        ErrandOrder placed = errands.placeOrder(new ErrandApplicationService.PlaceErrandOrder(tenant,
                PublicId.random(), 1, 800, now.minusSeconds(60), now.plusSeconds(3_600),
                "一号宿舍楼", "图书馆", "CATERING", null, null, FEE, V4_POLICY, "trace-it"), publisherActor,
                IdempotencyKey.of("it-elp-" + UUID.randomUUID()));
        assertThat(placed.orderState().name()).isEqualTo("UNPAID");

        // ② 渠道支付（biz 归属=这张跑腿单）：money 捕获后 escrow 持有全额。
        PaymentApplicationService.CreatePaymentResult payment = moneyPayments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(tenant, publisher,
                        publisherWallet.accountId(), escrow.accountId(), MERCHANT, PaymentChannel.WECHAT,
                        FEE, "ERRAND", placed.orderId(), IdempotencyKey.of("it-elp-pay-" + UUID.randomUUID()),
                        "trace-it-pay"));
        moneyPayments.invokeChannelCreate(payment.paymentOrderId());
        PaymentOrder latest = moneyPayments.requireOrder(payment.paymentOrderId());
        moneyPayments.handleCallback(new PaymentGatewayPort.ChannelCallback(latest.tenantId(),
                latest.orderId(), latest.channel(), latest.channelTransactionId(), MERCHANT, latest.amount(),
                PaymentGatewayPort.ChannelPayOutcome.PAID, java.time.Instant.now(),
                "notify-" + latest.orderId(), "digest-" + latest.orderId(), "raw-" + latest.orderId(),
                "sig-elp-valid"));
        assertThat(balance(escrow.accountId()).subtract(escrowStart)).as("支付捕获后 escrow 新增全额")
                .isEqualTo(FEE);

        // ③ 交易域消费支付成功通知 → ④ 骑手接单（V4 强制定位同意 + 首点）/取货/送达。
        ErrandOrder paid = errands.consumePaymentSucceeded(new ErrandApplicationService.PaymentSucceededNotice(
                tenant, placed.orderId(), payment.paymentOrderId(), FEE, "payment-msg-1", "t"));
        assertThat(paid.paymentState().name()).isEqualTo("PAID");
        Instant acceptAt = Instant.now();
        ErrandOrder.LocationConsent consent = new ErrandOrder.LocationConsent(1, "rider-consent-it",
                acceptAt, 30.658601D, 104.063361D, 20, acceptAt);
        ErrandOrder accepted = errands.accept(new ErrandApplicationService.AcceptErrand(tenant,
                placed.orderId(), consent, "t"), riderActor);
        assertThat(accepted.orderState().name()).isEqualTo("ACCEPTED");
        errands.markPickedUp(new ErrandApplicationService.RecordPickup(tenant, placed.orderId(),
                "PICKUP-1", null, "t"), riderActor);
        ErrandOrder delivered = errands.markDelivered(new ErrandApplicationService.RecordDelivery(tenant,
                placed.orderId(), "DELIVERY-1", null, "t"), riderActor);
        assertThat(delivered.orderState().name()).isEqualTo("DELIVERED_AWAITING_CONFIRMATION");

        // ⑤ 完成固化收益：管理员人工完结（V4 起用户"确认完成"入口移除），产出 RIDER_EARNING 命令入队。
        ErrandApplicationService.CompletionResult completion = errands.adminComplete(
                new ErrandApplicationService.AdminComplete(tenant, placed.orderId(), true, "AP-IT-COMPLETE",
                        "IT 管理员人工完结", "t"), adminActor);
        assertThat(completion.order().orderState().name()).isEqualTo("COMPLETED_ADMIN");
        assertThat(completion.submission().outcome()).as("收益命令被资金上下文受理入队")
                .isEqualTo(Outcome.ACCEPTED);
        SettlementCommand earning = completion.submission().command();
        assertThat(earning.businessEventId()).isEqualTo(placed.orderId().value() + ":RIDER_EARNING");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce_settlement_command WHERE business_event_id = ?", Integer.class,
                earning.businessEventId())).as("收益命令真实落库队列表").isEqualTo(1);

        // ⑥ 资金域消费收益命令：骑手待结算收益账户到账净收益，escrow 余额留存佣金。
        // payeeAccountId 即完成事务"缺才开"出来的那个账户（本 IT 未给骑手预置任何账户）。
        SettlementApplicationService.SettlementResult result = moneySettlements.settle(earning, PublicId.random());
        assertThat(result.fundsMovedNow()).as("收益真实出账一次").isTrue();
        assertThat(balance(earning.payeeAccountId())).as("骑手待结算收益账户到账净收益").isEqualTo(earning.amount());
        assertThat(accountKind(earning.payeeAccountId())).as("收益落待结算收益科目，不落可消费钱包（P2-32 分账）")
                .isEqualTo("RIDER_EARNING");
        assertThat(balance(escrow.accountId()).subtract(escrowStart)).as("escrow 相对起始余额留存佣金")
                .isEqualTo(FEE.subtract(earning.amount()));

        // ⑦ 结算回执 → SETTLED；重复完成命令纯幂等（队列不再增行）。
        ErrandOrder settled = errands.recordSettlementResult(new ErrandApplicationService.SettlementReceipt(
                tenant, placed.orderId(), earning.businessEventId(), true, "结算回执", "t"));
        assertThat(settled.settlementState()).isEqualTo(SettlementState.SETTLED);

        ErrandApplicationService.CompletionResult replay = errands.adminComplete(
                new ErrandApplicationService.AdminComplete(tenant, placed.orderId(), true, "AP-IT-REPLAY",
                        "重复完结（重放同一条命令）", "t"), adminActor);
        assertThat(replay.submission().command().businessEventId()).isEqualTo(earning.businessEventId());
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce_settlement_command WHERE business_event_id = ?", Integer.class,
                earning.businessEventId())).as("重复完成不再产生第二行队列命令").isEqualTo(1);
    }

    @Test
    @DisplayName("MySQL：暂停新业务期间在途支付回调仍幂等入账，存量单可处理且恢复后可新发单")
    void schoolPauseDoesNotSwallowInFlightPaymentCallbackAndResumeRestoresPublishing() {
        jdbc.update("INSERT INTO school (id, aggregate_id, code, name, status, student_verification_enabled, "
                        + "access_policy_mode, policy_version, created_at, updated_at) "
                        + "VALUES (?, UNHEX(REPLACE(?, '-', '')), ?, ?, 'ACTIVE', 0, 'OFF', 1, "
                        + "UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)) ON DUPLICATE KEY UPDATE name = VALUES(name)",
                TENANT, PublicId.random().value(), "errand-lifecycle-it-" + TENANT, "跑腿生命周期集成测试学校");
        PublicId publisher = PublicId.random();
        ActiveTenant publisherActor = actor(publisher, ActorRole.STUDENT);
        LedgerAccount publisherWallet = openWallet(TENANT, publisher);
        LedgerAccount escrow = openPlatformEscrow(TENANT);
        openPlatformCash(TENANT);
        Money pauseEscrowStart = balance(escrow.accountId());

        Instant now = Instant.now();
        ErrandOrder placed = errands.placeOrder(new ErrandApplicationService.PlaceErrandOrder(TENANT,
                PublicId.random(), 1, 800, now.minusSeconds(60), now.plusSeconds(3_600),
                "一号宿舍楼", "图书馆", "CATERING", null, null, FEE, V4_POLICY, "trace-pause-it"),
                publisherActor, IdempotencyKey.of("it-elp-pause-" + UUID.randomUUID()));
        PaymentApplicationService.CreatePaymentResult payment = moneyPayments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(TENANT, publisher,
                        publisherWallet.accountId(), escrow.accountId(), MERCHANT, PaymentChannel.WECHAT,
                        FEE, "ERRAND", placed.orderId(), IdempotencyKey.of("it-elp-pause-pay-" + UUID.randomUUID()),
                        "trace-pause-pay"));
        moneyPayments.invokeChannelCreate(payment.paymentOrderId());
        PaymentOrder inFlight = moneyPayments.requireOrder(payment.paymentOrderId());

        var campusPolicy = new com.feige.v2.commerce.application.ErrandCampusZoneService(
                new com.feige.v2.infrastructure.db.commerce.JooqErrandCampusZoneRepository(dsl),
                new com.feige.v2.infrastructure.db.commerce.JooqErrandCampusPolicyRepository(dsl), time,
                unitOfWork);
        campusPolicy.updateSchoolPolicy(TENANT,
                new com.feige.v2.commerce.application.ErrandCampusZoneService.CampusPolicyChange(
                        false, false, "UTC", 0, "暂停新业务测试", null), PublicId.random());

        PaymentGatewayPort.ChannelCallback lateCallback = new PaymentGatewayPort.ChannelCallback(
                inFlight.tenantId(), inFlight.orderId(), inFlight.channel(), inFlight.channelTransactionId(),
                MERCHANT, inFlight.amount(), PaymentGatewayPort.ChannelPayOutcome.PAID, Instant.now(),
                "notify-pause-" + inFlight.orderId(), "digest-pause-" + inFlight.orderId(),
                "raw-pause-" + inFlight.orderId(), "sig-pause-valid");
        moneyPayments.handleCallback(lateCallback);
        moneyPayments.handleCallback(lateCallback);
        assertThat(balance(escrow.accountId()).subtract(pauseEscrowStart)).as("重复回调只捕获一次")
                .isEqualTo(FEE);
        assertThat(balance(publisherWallet.accountId())).as("重复回调只扣款一次").isEqualTo(Money.ZERO_CNY);

        assertThatThrownBy(() -> errands.placeOrder(new ErrandApplicationService.PlaceErrandOrder(TENANT,
                PublicId.random(), 1, 800, now.minusSeconds(60), now.plusSeconds(3_600),
                "一号宿舍楼", "图书馆", "CATERING", null, null, FEE, V4_POLICY, "trace-paused-new"),
                publisherActor, IdempotencyKey.of("it-elp-paused-new-" + UUID.randomUUID())))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(com.feige.v2.kernel.error.ErrorCode.CONFLICT));

        ErrandOrder paid = errands.consumePaymentSucceeded(new ErrandApplicationService.PaymentSucceededNotice(
                TENANT, placed.orderId(), payment.paymentOrderId(), FEE, "payment-pause-msg", "trace-pause"));
        assertThat(paid.paymentState().name()).isEqualTo("PAID");
        assertThat(errands.findForParticipant(TENANT, placed.orderId(), publisherActor).paymentState().name())
                .isEqualTo("PAID");
        PublicId rider = PublicId.random();
        seedRiderProfile(TENANT, rider);
        ActiveTenant riderActor = actor(rider, ActorRole.STUDENT);
        Instant acceptAt = Instant.now();
        ErrandOrder.LocationConsent consent = new ErrandOrder.LocationConsent(1, "rider-consent-pause-it",
                acceptAt, 30.658601D, 104.063361D, 20, acceptAt);
        assertThatThrownBy(() -> errands.accept(new ErrandApplicationService.AcceptErrand(TENANT,
                placed.orderId(), consent, "trace-paused-accept"), riderActor))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(com.feige.v2.kernel.error.ErrorCode.CONFLICT));

        campusPolicy.updateSchoolPolicy(TENANT,
                new com.feige.v2.commerce.application.ErrandCampusZoneService.CampusPolicyChange(
                        true, true, "UTC", 1, "恢复新业务测试", null), PublicId.random());
        ErrandOrder resumed = errands.placeOrder(new ErrandApplicationService.PlaceErrandOrder(TENANT,
                PublicId.random(), 1, 800, now.minusSeconds(60), now.plusSeconds(3_600),
                "一号宿舍楼", "图书馆", "CATERING", null, null, FEE, V4_POLICY, "trace-resumed-new"),
                publisherActor, IdempotencyKey.of("it-elp-resumed-new-" + UUID.randomUUID()));
        assertThat(resumed.orderState().name()).isEqualTo("UNPAID");

        Instant resumedAcceptAt = Instant.now();
        ErrandOrder.LocationConsent resumedConsent = new ErrandOrder.LocationConsent(1,
                "rider-consent-resumed-it", resumedAcceptAt, 30.658601D, 104.063361D, 20, resumedAcceptAt);
        ErrandOrder acceptedAfterResume = errands.accept(new ErrandApplicationService.AcceptErrand(TENANT,
                placed.orderId(), resumedConsent, "trace-resumed-accept"), riderActor);
        assertThat(acceptedAfterResume.orderState().name()).isEqualTo("ACCEPTED");
    }

    // ------------------------------------------------------------------ 夹具

    private ActiveTenant actor(PublicId actorId, ActorRole role) {
        return new ActiveTenant(actorId, TENANT, TENANT, role, 1L, Set.of());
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

    /** 骑手资质：BASIC（等级 1 ≥ 订单要求）、已审批、无停用、全天服务时段。 */
    private void seedRiderProfile(long tenant, PublicId rider) {
        // P2-27：在线开关（online）默认 0，接单资格评估在"等级/距离/配额"之前先判在线——
        // 不置 1 时骑手会被判 RIDER_OFFLINE（其不达标凭证的 riderTier 恒为 0），
        // 接单在 ErrandOrder 侧会冒成"等级不足"的误导性错误。本 IT 走的是接单主路径，必须在线。
        jdbc.update("INSERT INTO errand_rider_profile (account_id, tenant_id, qualification_level, approved_at,"
                + " online, version) VALUES (UNHEX(REPLACE(?, '-', '')), ?, 'BASIC', NOW(6), 1, 1)",
                rider.value(), tenant);
    }

    private Money balance(PublicId accountId) {
        return ledgerStore.balancesOf(java.util.List.of(new com.feige.v2.money.domain.ledger.AccountSlot(
                        accountId, LedgerBalanceSlot.AVAILABLE)))
                .get(new com.feige.v2.money.domain.ledger.AccountSlot(accountId, LedgerBalanceSlot.AVAILABLE))
                .balance();
    }

    private String accountKind(PublicId accountId) {
        return jdbc.queryForObject("SELECT kind FROM ledger_account WHERE id = UNHEX(REPLACE(?, '-', ''))",
                String.class, accountId.value());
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
                    java.util.Map.of("prepayId", "PREPAY-ELP-IT"));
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
