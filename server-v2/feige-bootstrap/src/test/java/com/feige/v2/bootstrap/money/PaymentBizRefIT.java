package com.feige.v2.bootstrap.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.money.JooqCallbackInboxRepository;
import com.feige.v2.infrastructure.db.money.JooqCompensationCaseRepository;
import com.feige.v2.infrastructure.db.money.JooqIdempotentCommandRepository;
import com.feige.v2.infrastructure.db.money.JooqLedgerRepository;
import com.feige.v2.infrastructure.db.money.JooqMoneyAuditTrail;
import com.feige.v2.infrastructure.db.money.JooqMoneyDurableJobRepository;
import com.feige.v2.infrastructure.db.money.JooqPaymentOrderRepository;
import com.feige.v2.infrastructure.db.money.JooqRefundOrderRepository;
import com.feige.v2.infrastructure.db.money.JooqSettlementRepository;
import com.feige.v2.infrastructure.db.money.JooqChannelStatementRepository;
import com.feige.v2.infrastructure.db.money.JooqChannelStatementStore;
import com.feige.v2.infrastructure.db.money.JooqWalletRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.MoneyDurableJobWorker;
import com.feige.v2.money.application.MoneyIdGenerator;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.ReconciliationApplicationService;
import com.feige.v2.money.application.RefundApplicationService;
import com.feige.v2.money.application.SettlementApplicationService;
import com.feige.v2.money.application.StatementApplicationService;
import com.feige.v2.money.config.MerchantRouting;
import com.feige.v2.money.config.MoneyPolicy;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.PaymentState;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.port.DurableJobPort;
import com.feige.v2.money.port.DomainEventPublisher;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * {@code payment_order.biz_type / biz_id}（V23 补列）在真实 MySQL 上的写入→回读→业务归属保持验证。
 *
 * <p>这两列是支付单与业务主体（跑腿单/二手单/充值等）的唯一关联事实：契约
 * {@code PaymentOrder.bizType/bizId} 必填它们（openapi 八类枚举），仓储 insert 与
 * compareAndSet 两条写路径都带列，读路径 {@code map()} 折回聚合。此前只有单元层穿线
 * （MockConnection 只证明语句形状），列名/空值折算/状态迁移后归属保持这类只有真库能证明的
 * 事没有判据——本类补的就是这一段（八人执行计划 §24 W2 待做第 2 条）。
 *
 * <p>用例各占一个租户，互不污染；幂等键逐条随机，不与同容器其他用例串台。
 * 商户路由按用例租户登记（{@code merchantOf}），充值单允许无业务主体是 {@code
 * V2PaymentController} 充值分支的既有语义，这里把它钉进真库判据。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("支付单业务归属 biz_type/biz_id（真库）：带归属落库回读 / 充值可空 / 未登记类型拒收 / 状态推进不丢归属")
class PaymentBizRefIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final byte[] CURSOR_SECRET = "payment-biz-it-cursor-secret-012".getBytes();
    private static final byte[] CIPHER_KEY = "payment-biz-it-aes-key-012345678".getBytes();

    private static JdbcTemplate jdbc;
    private static PaymentApplicationService payments;
    private static JooqPaymentOrderRepository orders;
    private static JooqLedgerRepository ledgerStore;
    private static JooqWalletRepository wallets;
    private static JooqMoneyDurableJobRepository jobs;
    private static MoneyDurableJobWorker worker;
    private static MoneyIdGenerator ids;
    private static StubGateway gatewayField;

    @BeforeAll
    static void wireAgainstRealDatabase() {
        // 池化 + ThreadLocalTransactionProvider：与生产 V2JooqTransactionConfiguration 同构。
        // 本类那条"拒收必须发生在落库前：不留半张订单"在空边界装配下才会真红，改回
        // DSL.using(dataSource, dialect) 会让装配自证先让整个类起不来（见 V2TestSchemas）。
        javax.sql.DataSource dataSource = V2TestSchemas.pooledDataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        var dsl = V2TestSchemas.transactionalDsl(dataSource);
        TimeProvider time = TimeProvider.system();
        var unitOfWork = new JooqUnitOfWork(dsl);
        AesGcmCipher cipher = new AesGcmCipher(CIPHER_KEY);
        CursorCodec cursors = new CursorCodec(CURSOR_SECRET, Duration.ofMinutes(30));
        ids = new MoneyIdGenerator(time, new SecureRandom());
        jobs = new JooqMoneyDurableJobRepository(dsl, time);
        ledgerStore = new JooqLedgerRepository(dsl, cursors, time);
        wallets = new JooqWalletRepository(dsl, time);
        LedgerApplicationService ledger = new LedgerApplicationService(ledgerStore, wallets, ids, time,
                MoneyPolicy.defaults(), unitOfWork);
        orders = new JooqPaymentOrderRepository(dsl, cursors, time);
        var idempotency = new JooqIdempotentCommandRepository(dsl, cipher, Duration.ofDays(7));
        StubGateway gateway = new StubGateway();
        gatewayField = gateway;
        DomainEventPublisher events = event -> {
        };
        payments = new PaymentApplicationService(orders, new JooqCallbackInboxRepository(dsl, cipher),
                new JooqCompensationCaseRepository(dsl, cipher), idempotency, ledger, gateway, events, jobs,
                new JooqMoneyAuditTrail(dsl, cipher), MoneyPolicy.defaults(), merchantRouting(), unitOfWork, time,
                ids);
        var refunds = new RefundApplicationService(orders, new JooqRefundOrderRepository(dsl),
                new JooqCompensationCaseRepository(dsl, cipher), idempotency, ledger, gateway, events, jobs,
                new JooqMoneyAuditTrail(dsl, cipher), MoneyPolicy.defaults(), unitOfWork, time, ids);
        var statements = new StatementApplicationService(gateway, new JooqChannelStatementStore(dsl), orders,
                jobs, new JooqMoneyAuditTrail(dsl, cipher), MoneyPolicy.defaults(), unitOfWork, time, ids);
        var reconciliations = new ReconciliationApplicationService(orders,
                new JooqRefundOrderRepository(dsl), new JooqSettlementRepository(dsl, cursors, time), wallets,
                ledger, new JooqCompensationCaseRepository(dsl, cipher),
                new JooqChannelStatementRepository(dsl, cursors, time), events,
                new JooqMoneyAuditTrail(dsl, cipher), unitOfWork, time, ids);
        worker = new MoneyDurableJobWorker(jobs, payments, refunds, statements, reconciliations,
                MoneyPolicy.defaults(), time);
        // 装配自证：本类"拒收必须发生在落库前：不留半张订单"这类断言，空边界下只会看到真的没留。
        V2TestSchemas.assertUnitOfWorkBoundaryIsLive(dataSource, dsl, unitOfWork, "probe_payment_boundary");
    }

    /** 各用例租户各自登记商户号：路由表缺位的租户过不了资金校验（9706-9708 供 BUG-01/V96 用例）。 */
    private static MerchantRouting merchantRouting() {
        Map<String, Long> merchantToTenant = Map.of(
                "156009701", 9701L, "156009702", 9702L, "156009703", 9703L, "156009704", 9704L,
                "156009705", 9705L, "156009706", 9706L, "156009707", 9707L, "156009708", 9708L);
        Map<Long, String> tenantToMerchant = Map.of(
                9701L, "156009701", 9702L, "156009702", 9703L, "156009703", 9704L, "156009704",
                9705L, "156009705", 9706L, "156009706", 9707L, "156009707", 9708L, "156009708");
        return MerchantRouting.forWechatFamily(merchantToTenant, tenantToMerchant);
    }

    @Test
    @DisplayName("带业务归属下单：biz_type/biz_id 落列、经仓储回读成聚合事实、原始行 HEX 比对一致")
    void bizRefRoundTripsThroughRealDatabase() {
        long tenant = 9701L;
        PublicId owner = PublicId.random();
        LedgerAccount wallet = openWallet(tenant, owner);
        PublicId bizId = PublicId.random();

        PaymentApplicationService.CreatePaymentResult created = payments.createPayment(command(
                tenant, owner, wallet, "ERRAND", bizId, "it-biz-roundtrip"));

        var found = orders.findById(created.paymentOrderId());
        assertThat(found).as("下单后必须能按主键回读").isPresent();
        assertThat(found.orElseThrow().bizType()).as("业务类型列必须原样折回聚合").isEqualTo("ERRAND");
        assertThat(found.orElseThrow().bizId()).as("业务单号列必须原样折回聚合").isEqualTo(bizId);

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT biz_type, HEX(biz_id) AS biz_id_hex FROM payment_order WHERE id = ?",
                UuidBytes.toBytes(created.paymentOrderId().uuid()));
        assertThat(row.get("biz_type")).as("原始行的 biz_type 列").isEqualTo("ERRAND");
        assertThat(row.get("biz_id_hex")).as("原始行的 biz_id 列（16 字节 BINARY）")
                .isEqualTo(bizId.uuid().toString().replace("-", "").toUpperCase());
    }

    @Test
    @DisplayName("充值场景业务归属可空：null/null 原样落库回读，不得折算成占位字符串或零 UUID")
    void topUpBizRefStaysNull() {
        long tenant = 9702L;
        PublicId owner = PublicId.random();
        LedgerAccount wallet = openWallet(tenant, owner);

        PaymentApplicationService.CreatePaymentResult created = payments.createPayment(command(
                tenant, owner, wallet, null, null, "it-biz-topup"));

        var found = orders.findById(created.paymentOrderId());
        assertThat(found).isPresent();
        assertThat(found.orElseThrow().bizType()).as("充值单允许没有业务主体：回读必须是 null").isNull();
        assertThat(found.orElseThrow().bizId()).isNull();
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT biz_type, biz_id FROM payment_order WHERE id = ?",
                UuidBytes.toBytes(created.paymentOrderId().uuid()));
        assertThat(row.get("biz_type")).isNull();
        assertThat(row.get("biz_id")).isNull();
    }

    @Test
    @DisplayName("未登记业务类型在命令边界被拒（契约枚举闸门），且不得留下半张订单行")
    void unregisteredBizTypeRejected() {
        long tenant = 9703L;
        PublicId owner = PublicId.random();
        LedgerAccount wallet = openWallet(tenant, owner);

        V2Exception thrown = null;
        try {
            payments.createPayment(command(tenant, owner, wallet, "NOT_REGISTERED", PublicId.random(),
                    "it-biz-reject"));
        } catch (V2Exception ex) {
            thrown = ex;
        }
        assertThat(thrown).as("契约八类之外的业务类型必须被拒").isNotNull();
        assertThat(thrown.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment_order WHERE tenant_id = ?", Integer.class, tenant))
                .as("拒收必须发生在落库前：不留半张订单").isZero();
    }

    @Test
    @DisplayName("渠道推进走 compareAndSet：业务归属在状态迁移后不丢（更新路径也带列）")
    void bizRefSurvivesChannelInvocation() {
        long tenant = 9704L;
        PublicId owner = PublicId.random();
        LedgerAccount wallet = openWallet(tenant, owner);
        PublicId bizId = PublicId.random();

        PaymentApplicationService.CreatePaymentResult created = payments.createPayment(command(
                tenant, owner, wallet, "SECONDHAND", bizId, "it-biz-cas"));
        payments.invokeChannelCreate(created.paymentOrderId());

        var after = orders.findById(created.paymentOrderId());
        assertThat(after).isPresent();
        assertThat(after.orElseThrow().state()).as("渠道调用后订单应已 AUTHORIZED")
                .isEqualTo(PaymentState.AUTHORIZED);
        assertThat(after.orElseThrow().bizType()).as("CAS 更新不得丢业务类型").isEqualTo("SECONDHAND");
        assertThat(after.orElseThrow().bizId()).as("CAS 更新不得丢业务单号").isEqualTo(bizId);
    }

    @Test
    @DisplayName("充值 E2E（§24 W2-3）：下单排队 → worker 领取调渠道 → 回调确认 → 钱包到账 → 详情直出 biz 归属")
    void topUpEndToEndThroughWorkerCallbackAndDetail() {
        long tenant = 9705L;
        PublicId owner = PublicId.random();
        LedgerAccount wallet = openWallet(tenant, owner);
        // 捕获事实要求平台备付金户（cash）与入账钱包同在。
        ledgerStore.openAccount(LedgerAccount.openPlatformAccount(ids.next(), tenant,
                LedgerAccountType.USER_WALLET,
                com.feige.v2.money.domain.ledger.AccountNature.ASSET, "CNY"));

        PaymentApplicationService.CreatePaymentResult created = payments.createPayment(command(
                tenant, owner, wallet, "WALLET_TOP_UP", wallet.accountId(), "it-biz-e2e"));
        assertThat(orders.findById(created.paymentOrderId()).orElseThrow().state())
                .isEqualTo(PaymentState.CREATED);

        MoneyDurableJobWorker.DrainOutcome drained = worker.drain(
                DurableJobPort.Kind.CHANNEL_CREATE_PAYMENT, "worker-e2e", 50, Duration.ofSeconds(30));
        assertThat(drained.succeeded()).as("渠道调用任务被 worker 真实领取执行").isGreaterThanOrEqualTo(1);
        assertThat(orders.findById(created.paymentOrderId()).orElseThrow().state())
                .isEqualTo(PaymentState.AUTHORIZED);

        PaymentOrder latest = payments.requireOrder(created.paymentOrderId());
        payments.handleCallback(new PaymentGatewayPort.ChannelCallback(latest.tenantId(), latest.orderId(),
                latest.channel(), latest.channelTransactionId(), "156009705", latest.amount(),
                PaymentGatewayPort.ChannelPayOutcome.PAID, Instant.now(), "notify-" + latest.orderId(),
                "digest-" + latest.orderId(), "raw-" + latest.orderId(), "sig-e2e-valid"));

        PaymentOrder detail = orders.findById(created.paymentOrderId()).orElseThrow();
        assertThat(detail.state()).as("回调确认后订单已支付").isEqualTo(PaymentState.PAID);
        assertThat(detail.bizType()).as("详情直出 biz 归属：充值类型").isEqualTo("WALLET_TOP_UP");
        assertThat(detail.bizId()).as("详情直出 biz 归属：钱包账户").isEqualTo(wallet.accountId());
        assertThat(wallets.find(wallet.accountId()).orElseThrow().available())
                .as("钱包恰好到账一次").isEqualTo(Money.ofCnyMinor(2_000L));
    }

    // ------------------------------------------------------------------ BUG-01 / V96：担保 live 唯一

    @Test
    @DisplayName("V96 真库并发：同一担保 bizId 两路直插，只允许一张 live 单，输家 409 担保冲突（不是 500）")
    void escrowLiveUniqueRejectsConcurrentDuplicateInsert() throws Exception {
        long tenant = 9706L;
        PublicId owner = PublicId.random();
        LedgerAccount wallet = openWallet(tenant, owner);
        LedgerAccount payee = openWallet(tenant, PublicId.random());
        PublicId bizId = PublicId.random();
        PaymentOrder first = escrowOrder(tenant, owner, wallet, payee, bizId);
        PaymentOrder second = escrowOrder(tenant, owner, wallet, payee, bizId);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<V2Exception>> results = new ArrayList<>();
        for (PaymentOrder order : List.of(first, second)) {
            results.add(pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                try {
                    orders.insert(order);
                    return null;
                } catch (V2Exception ex) {
                    return ex;
                }
            }));
        }
        try {
            assertThat(ready.await(5, TimeUnit.SECONDS)).as("两个插入线程都就绪").isTrue();
            go.countDown();
            List<V2Exception> failures = new ArrayList<>();
            int successes = 0;
            for (Future<V2Exception> result : results) {
                V2Exception failure = result.get(10, TimeUnit.SECONDS);
                if (failure == null) {
                    successes++;
                } else {
                    failures.add(failure);
                }
            }
            assertThat(successes).as("V96 唯一键只允许一张 live 担保支付单").isEqualTo(1);
            assertThat(failures).hasSize(1);
            assertThat(failures.get(0).errorCode())
                    .as("输家必须是稳定 409 领域错误，不是 500；detail=%s", failures.get(0).detail())
                    .isEqualTo(ErrorCode.PAYMENT_STATE_TRANSITION_DENIED);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("""
                        SELECT COUNT(*) FROM payment_order
                        WHERE tenant_id = ? AND biz_type = 'SECONDHAND' AND biz_id = ?
                          AND state IN ('CREATED', 'AUTHORIZED', 'PAID')""",
                Integer.class, tenant, UuidBytes.toBytes(bizId.uuid())))
                .as("库里恰好一张 live 担保支付单").isEqualTo(1);
    }

    @Test
    @DisplayName("V96 真库并发：同一 bizId 两个不同幂等键并发 createPayment，恰好一张单，输家 409")
    void concurrentCreatePaymentForSameEscrowBizYieldsOneOrder() throws Exception {
        long tenant = 9707L;
        PublicId owner = PublicId.random();
        LedgerAccount wallet = openWallet(tenant, owner);
        PublicId bizId = PublicId.random();
        PaymentApplicationService.CreatePaymentCommand one = command(
                tenant, owner, wallet, "SECONDHAND", bizId, "it-biz-race-a");
        PaymentApplicationService.CreatePaymentCommand two = command(
                tenant, owner, wallet, "SECONDHAND", bizId, "it-biz-race-b");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<V2Exception>> results = new ArrayList<>();
        for (PaymentApplicationService.CreatePaymentCommand cmd : List.of(one, two)) {
            results.add(pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                try {
                    payments.createPayment(cmd);
                    return null;
                } catch (V2Exception ex) {
                    return ex;
                }
            }));
        }
        try {
            assertThat(ready.await(5, TimeUnit.SECONDS)).as("两个下单线程都就绪").isTrue();
            go.countDown();
            List<V2Exception> failures = new ArrayList<>();
            int successes = 0;
            for (Future<V2Exception> result : results) {
                V2Exception failure = result.get(10, TimeUnit.SECONDS);
                if (failure == null) {
                    successes++;
                } else {
                    failures.add(failure);
                }
            }
            assertThat(successes).as("同一担保 bizId 只能有一笔支付受理成功").isEqualTo(1);
            assertThat(failures).hasSize(1);
            assertThat(failures.get(0).errorCode())
                    .as("另一路必须是 409 担保重复受理/状态冲突；detail=%s", failures.get(0).detail())
                    .isEqualTo(ErrorCode.PAYMENT_STATE_TRANSITION_DENIED);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("""
                        SELECT COUNT(*) FROM payment_order
                        WHERE tenant_id = ? AND biz_type = 'SECONDHAND' AND biz_id = ?
                          AND state IN ('CREATED', 'AUTHORIZED', 'PAID')""",
                Integer.class, tenant, UuidBytes.toBytes(bizId.uuid())))
                .as("并发后库里仍只有一张 live 担保支付单").isEqualTo(1);
    }

    @Test
    @DisplayName("V96 只约束担保业务：同一钱包两笔充值（biz 为 null）可并存")
    void topUpsRemainMultipleWithoutBizRef() {
        long tenant = 9708L;
        PublicId owner = PublicId.random();
        LedgerAccount wallet = openWallet(tenant, owner);

        PaymentApplicationService.CreatePaymentResult first = payments.createPayment(command(
                tenant, owner, wallet, null, null, "it-topup-coexist-a"));
        PaymentApplicationService.CreatePaymentResult second = payments.createPayment(command(
                tenant, owner, wallet, null, null, "it-topup-coexist-b"));

        assertThat(first.paymentOrderId()).isNotEqualTo(second.paymentOrderId());
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment_order WHERE tenant_id = ? AND biz_type IS NULL", Integer.class, tenant))
                .as("充值多笔并存语义不受 V96 约束").isEqualTo(2);
    }

    // ------------------------------------------------------------------ 夹具

    private PaymentApplicationService.CreatePaymentCommand command(long tenant, PublicId owner,
                                                                   LedgerAccount wallet, String bizType,
                                                                   PublicId bizId, String keyTag) {
        return new PaymentApplicationService.CreatePaymentCommand(tenant, owner, wallet.accountId(),
                wallet.accountId(), merchantOf(tenant), PaymentChannel.WECHAT, Money.ofCnyMinor(2_000L),
                bizType, bizId, IdempotencyKey.of(keyTag + "-" + UUID.randomUUID()), keyTag + "-trace");
    }

    /** 商户路由：路由表按租户登记商户号（与既有资金 IT 同族构造）。 */
    private static String merchantOf(long tenant) {
        return "15600" + tenant;
    }

    /** 直接经仓储开户：本类测的是业务归属列，开户路径由资金账本竖切片用例覆盖。 */
    private LedgerAccount openWallet(long tenant, PublicId owner) {
        return ledgerStore.openAccount(LedgerAccount.open(ids.next(), tenant, LedgerAccountType.USER_WALLET,
                owner, "CNY"));
    }

    /** 担保型支付单（SECONDHAND + 同一 bizId）：供 V96 live 唯一键的并发直插用例使用。 */
    private PaymentOrder escrowOrder(long tenant, PublicId owner, LedgerAccount wallet, LedgerAccount payee,
                                     PublicId bizId) {
        return PaymentOrder.create(ids.next(), tenant, owner, wallet.accountId(), payee.accountId(),
                merchantOf(tenant), PaymentChannel.WECHAT, Money.ofCnyMinor(2_000L), Duration.ofMinutes(30),
                Instant.now(), "trace-v96", "SECONDHAND", bizId, null);
    }

    /** 真库之外的唯一替身：渠道是外部系统，这里只脚本化"受理"。 */
    private static final class StubGateway implements PaymentGatewayPort {

        private final List<String> calls = new ArrayList<>();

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
            calls.add("create:" + order.orderId());
            return new PaymentGatewayPort.CheckoutTicket(order.orderId().value(), order.expiresAt(),
                    Map.of("prepayId", "PREPAY-BIZ-IT"));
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
