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
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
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
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.MoneyIdGenerator;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.SettlementApplicationService;
import com.feige.v2.money.config.MerchantRouting;
import com.feige.v2.money.config.MoneyPolicy;
import com.feige.v2.money.domain.ledger.AccountSlot;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.domain.wallet.WalletAccount;
import com.feige.v2.money.port.DomainEventPublisher;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.testutil.V2TestSchemas;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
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

/**
 * 真库并发结算（VC-155，§24 W2 余项）：单元台架（{@code ConcurrentRefundTest}，串行化事务替身）
 * 证明的是"恰好一次资金事实"这条性质的<b>语义</b>；事务<b>真正交叠</b>时数据库怎么裁决——
 * {@code uk_settlement_event} 唯一键阻塞、READ COMMITTED 判重、撞键映射 {@code
 * SETTLEMENT_ALREADY_DONE}、输家事务回滚——只有真 MySQL 能给证据。
 *
 * <p>四线程投递同一条 {@code ESCROW_RELEASE} 命令：赢家真实出账入账，其余调用方的合法表现是
 * 幂等重放（fundsMovedNow=false、0 分录）或 {@code SETTLEMENT_ALREADY_DONE}/
 * {@code OPTIMISTIC_LOCK_CONFLICT}（撞键/版本冲突），与单元台架同一套判据，
 * 但这里的每一次重放/拒绝都发生在真实的事务竞争里。
 *
 * <p>接线与生产同构：Hikari 池化 + READ COMMITTED + ThreadLocalTransactionProvider
 * （照 {@code MoneyTransactionAtomicityIT}，三样都不可省）。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("真库并发结算：四线程投递同一 ESCROW_RELEASE，资金只动一次，落败方幂等重放或被拒")
class ConcurrentSettlementIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9601L;
    private static final String MERCHANT = "156009601";
    private static final byte[] CURSOR_SECRET = "concurrent-settle-it-cursor-0123456".getBytes();
    private static final byte[] CIPHER_KEY = "concurrent-settle-key-0123456789".getBytes();

    private static JdbcTemplate jdbc;
    private static PaymentApplicationService payments;
    private static SettlementApplicationService settlements;
    private static LedgerApplicationService ledger;
    private static JooqWalletRepository wallets;
    private static JooqLedgerRepository ledgerStore;
    private static MoneyIdGenerator ids;
    private static ExecutorService pool;

    @BeforeAll
    static void wireAgainstRealDatabase() {
        DriverManagerDataSource flywaySource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(flywaySource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(flywaySource);
        // 与生产同构：池化 + READ COMMITTED + ThreadLocal 事务提供者（照 MoneyTransactionAtomicityIT）。
        com.zaxxer.hikari.HikariConfig hikari = new com.zaxxer.hikari.HikariConfig();
        hikari.setJdbcUrl(MYSQL.getJdbcUrl());
        hikari.setUsername(MYSQL.getUsername());
        hikari.setPassword(MYSQL.getPassword());
        hikari.setTransactionIsolation("TRANSACTION_READ_COMMITTED");
        hikari.setMaximumPoolSize(8);
        javax.sql.DataSource dataSource = new com.zaxxer.hikari.HikariDataSource(hikari);
        org.jooq.impl.DefaultConfiguration configuration = new org.jooq.impl.DefaultConfiguration();
        configuration.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(dataSource));
        configuration.setTransactionProvider(new org.jooq.impl.ThreadLocalTransactionProvider(
                configuration.connectionProvider()));
        configuration.set(SQLDialect.MYSQL);
        var dsl = DSL.using(configuration);
        TimeProvider time = TimeProvider.system();
        AesGcmCipher cipher = new AesGcmCipher(CIPHER_KEY);
        CursorCodec cursors = new CursorCodec(CURSOR_SECRET, Duration.ofMinutes(30));
        ids = new MoneyIdGenerator(time, new SecureRandom());
        var unitOfWork = new JooqUnitOfWork(dsl);
        ledgerStore = new JooqLedgerRepository(dsl, cursors, time);
        wallets = new JooqWalletRepository(dsl, time);
        ledger = new LedgerApplicationService(ledgerStore, wallets, ids, time, MoneyPolicy.defaults(),
                unitOfWork);
        var orders = new JooqPaymentOrderRepository(dsl, cursors, time);
        var settlementRepo = new JooqSettlementRepository(dsl, cursors, time);
        DomainEventPublisher events = event -> {
        };
        payments = new PaymentApplicationService(orders, new JooqCallbackInboxRepository(dsl, cipher),
                new JooqCompensationCaseRepository(dsl, cipher),
                new JooqIdempotentCommandRepository(dsl, cipher, Duration.ofDays(7)), ledger, new StubGateway(),
                events, new JooqMoneyDurableJobRepository(dsl, time), new JooqMoneyAuditTrail(dsl, cipher),
                MoneyPolicy.defaults(), MerchantRouting.forWechatFamily(Map.of(MERCHANT, TENANT),
                        Map.of(TENANT, MERCHANT)), unitOfWork, time, ids);
        settlements = new SettlementApplicationService(settlementRepo, ledger, events,
                new JooqMoneyAuditTrail(dsl, cipher), unitOfWork, time, ids);
        pool = Executors.newFixedThreadPool(4);
    }

    @AfterAll
    static void tearDown() {
        if (pool != null) {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("四线程结算同一担保放款：恰好一次真实资金移动，落败方重放或 SETTLEMENT_ALREADY_DONE")
    void concurrentSettleOnRealDatabaseMovesFundsExactlyOnce() throws Exception {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId operator = PublicId.random();
        LedgerAccount buyerWallet = openWallet(buyer);
        LedgerAccount escrow = openPlatformEscrow();
        openPlatformCash();
        LedgerAccount sellerWallet = openWallet(seller);

        // 铺垫资金事实：充值给买家钱包 1000（渠道收款入账），再担保下单把 1000 压进 escrow。
        PublicId topUp = createAndPay(topUpCommand(buyer, buyerWallet.accountId()));
        PublicId escrowOrder = createAndPay(escrowCommand(buyer, buyerWallet.accountId(), escrow.accountId()));
        assertThat(balance(buyerWallet.accountId())).as("充值入账后买家钱包").isEqualTo(Money.ofCnyMinor(1_000L));
        assertThat(balance(escrow.accountId())).as("担保付款后 escrow 持有全额").isEqualTo(Money.ofCnyMinor(1_000L));

        SettlementCommand release = new SettlementCommand("vc155-" + UUID.randomUUID(),
                SettlementCommand.SettlementKind.ESCROW_RELEASE, escrowOrder, "test_aggregate", TENANT,
                escrow.accountId(), sellerWallet.accountId(), Money.ofCnyMinor(1_000L), Instant.now(),
                "trace-vc155");

        List<Future<Outcome<SettlementApplicationService.SettlementResult>>> attempts = new ArrayList<>();
        CountDownLatch start = new CountDownLatch(1);
        for (int index = 0; index < 4; index++) {
            attempts.add(pool.submit(() -> {
                start.await();
                try {
                    return Outcome.ok(settlements.settle(release, operator));
                } catch (V2Exception ex) {
                    return Outcome.fail(ex.errorCode());
                }
            }));
        }
        start.countDown();
        List<Outcome<SettlementApplicationService.SettlementResult>> results = new ArrayList<>();
        for (Future<Outcome<SettlementApplicationService.SettlementResult>> future : attempts) {
            results.add(future.get(30, TimeUnit.SECONDS));
        }

        assertThat(results.stream().filter(Outcome::succeeded).filter(o -> o.value().fundsMovedNow()).count())
                .as("真库事务交叠下仍然恰好一次真实资金移动")
                .isEqualTo(1L);
        assertThat(results).filteredOn(outcome -> !outcome.succeeded())
                .allMatch(outcome -> outcome.errorCode() == ErrorCode.SETTLEMENT_ALREADY_DONE
                        || outcome.errorCode() == ErrorCode.OPTIMISTIC_LOCK_CONFLICT)
                .as("若出现落败方，只能是撞键（uk_settlement_event）或版本被抢先推进");
        assertThat(results.stream().filter(Outcome::succeeded).map(o -> o.value().settlementId()).distinct())
                .as("所有拿到成功的调用方必须指向同一笔结算事实")
                .hasSize(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM settlement_record WHERE business_event_id = ?", Integer.class,
                release.businessEventId())).as("同一业务事件只落一行结算记录").isEqualTo(1);

        // 资金事实：卖家钱包 +1000，escrow 归零——多投递没有产生任何多余分录。
        assertThat(balance(sellerWallet.accountId())).as("卖家钱包恰好到账一次").isEqualTo(Money.ofCnyMinor(1_000L));
        assertThat(balance(escrow.accountId())).as("escrow 放款后归零").isEqualTo(Money.ofCnyMinor(0L));
        // 买家应用内钱包不经手：担保收款来自渠道（postCaptureFact = 借 cash、贷 escrow），
        // 钱包里的充值余额原封不动。
        assertThat(balance(buyerWallet.accountId())).as("买家钱包不经手担保资金")
                .isEqualTo(Money.ofCnyMinor(1_000L));
        assertThat(wallets.find(sellerWallet.accountId()).orElseThrow().available())
                .as("钱包投影与账本余额一致").isEqualTo(Money.ofCnyMinor(1_000L));
    }

    @Test
    @DisplayName("单边 AI 额度冲回（payee-only）：真实序列 充值→购买→冲回，分录平衡、钱包回款")
    void aiTokenRefundSingleSideSettlesBalanced() {
        PublicId user = PublicId.random();
        LedgerAccount userWallet = openWallet(user);
        // 对账科目：额度购买确认收入、冲回出账，都要求平台收入户已开户。
        ledgerStore.openAccount(LedgerAccount.openPlatformAccount(ids.next(), 9601L,
                LedgerAccountType.PLATFORM_REVENUE,
                com.feige.v2.money.domain.ledger.AccountNature.REVENUE, "CNY"));

        // 真实序列①：渠道充值给钱包 1000 分（复用既有 createAndPay 链）。
        createAndPay(topUpCommand(user, userWallet.accountId()));
        assertThat(balance(userWallet.accountId())).isEqualTo(Money.ofCnyMinor(1_000L));

        // 真实序列②：AI 额度购买扣 1000（单边 payer=钱包），收入科目 +1000。
        settlements.settle(new SettlementCommand("vc155-ai-purchase-" + UUID.randomUUID(),
                SettlementCommand.SettlementKind.AI_TOKEN_PURCHASE, PublicId.random(), "test_aggregate", 9601L,
                userWallet.accountId(), null, Money.ofCnyMinor(1_000L), java.time.Instant.now(), "t"),
                PublicId.random());
        assertThat(balance(userWallet.accountId())).isEqualTo(Money.ofCnyMinor(0L));

        // 真实序列③：对账冲回多扣的 1000（payee-only，与 AiApplicationService 同形状）：
        // 收入出账（DEBIT）+ 钱包回款（CREDIT），分录必须平衡。
        SettlementApplicationService.SettlementResult refund = settlements.settle(
                new SettlementCommand("vc155-ai-refund-" + UUID.randomUUID(),
                        SettlementCommand.SettlementKind.AI_TOKEN_REFUND, PublicId.random(), "test_aggregate",
                        9601L, null, userWallet.accountId(), Money.ofCnyMinor(1_000L), java.time.Instant.now(),
                        "t"),
                PublicId.random());
        assertThat(refund.fundsMovedNow()).as("单边冲回真实出账一次").isTrue();
        assertThat(balance(userWallet.accountId())).as("冲回到账用户钱包").isEqualTo(Money.ofCnyMinor(1_000L));
    }

    // ------------------------------------------------------------------ 夹具

    private record Outcome<T>(T value, ErrorCode errorCode) {

        static <T> Outcome<T> ok(T value) {
            return new Outcome<>(value, null);
        }

        static <T> Outcome<T> fail(ErrorCode errorCode) {
            return new Outcome<>(null, errorCode);
        }

        boolean succeeded() {
            return errorCode == null;
        }
    }

    private PaymentApplicationService.CreatePaymentCommand command(PublicId buyer, PublicId walletId,
                                                                   PublicId payeeId, String keyTag) {
        return new PaymentApplicationService.CreatePaymentCommand(TENANT, buyer, walletId, payeeId, MERCHANT,
                PaymentChannel.WECHAT, Money.ofCnyMinor(1_000L), null, null,
                IdempotencyKey.of(keyTag + "-" + UUID.randomUUID()), keyTag + "-trace");
    }

    private PaymentApplicationService.CreatePaymentCommand topUpCommand(PublicId buyer, PublicId walletId) {
        return command(buyer, walletId, walletId, "it-cs-topup");
    }

    private PaymentApplicationService.CreatePaymentCommand escrowCommand(PublicId buyer, PublicId walletId,
                                                                         PublicId escrowId) {
        return command(buyer, walletId, escrowId, "it-cs-escrow");
    }

    /** 下单 → 渠道受理（替身）→ 回调确认支付：订单进入 PAID，资金事实落账。 */
    private PublicId createAndPay(PaymentApplicationService.CreatePaymentCommand command) {
        PaymentApplicationService.CreatePaymentResult created = payments.createPayment(command);
        payments.invokeChannelCreate(created.paymentOrderId());
        PaymentOrder latest = payments.requireOrder(created.paymentOrderId());
        payments.handleCallback(new PaymentGatewayPort.ChannelCallback(latest.tenantId(), latest.orderId(),
                latest.channel(), latest.channelTransactionId(), MERCHANT, latest.amount(),
                PaymentGatewayPort.ChannelPayOutcome.PAID, Instant.now(), "notify-" + latest.orderId(),
                "digest-" + latest.orderId(), "raw-" + latest.orderId(), "sig-vc155-valid"));
        return created.paymentOrderId();
    }

    private LedgerAccount openWallet(PublicId owner) {
        return ledgerStore.openAccount(LedgerAccount.open(ids.next(), TENANT, LedgerAccountType.USER_WALLET,
                owner, "CNY"));
    }

    private LedgerAccount openPlatformEscrow() {
        return ledgerStore.openAccount(LedgerAccount.openPlatformAccount(ids.next(), TENANT,
                LedgerAccountType.PLATFORM_ESCROW, com.feige.v2.money.domain.ledger.AccountNature.LIABILITY,
                "CNY"));
    }

    /** 平台备付金（渠道收款先落这里）：捕获事实要求它与 escrow 同在。 */
    private LedgerAccount openPlatformCash() {
        return ledgerStore.openAccount(LedgerAccount.openPlatformAccount(ids.next(), TENANT,
                LedgerAccountType.USER_WALLET, com.feige.v2.money.domain.ledger.AccountNature.ASSET, "CNY"));
    }

    private Money balance(PublicId accountId) {
        return ledgerStore.balancesOf(List.of(new AccountSlot(accountId, LedgerBalanceSlot.AVAILABLE)))
                .get(new AccountSlot(accountId, LedgerBalanceSlot.AVAILABLE)).balance();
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
                    Map.of("prepayId", "PREPAY-CS-IT"));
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
