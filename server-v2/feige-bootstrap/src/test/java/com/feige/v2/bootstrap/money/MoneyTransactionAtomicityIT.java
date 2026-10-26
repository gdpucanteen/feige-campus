package com.feige.v2.bootstrap.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import java.util.function.Supplier;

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
import com.feige.v2.infrastructure.db.money.JooqWalletRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.MoneyIdGenerator;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.config.MoneyPolicy;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerLeg;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.PaymentState;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.port.GatewayUnavailableException;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.testutil.V2TestSchemas;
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

/**
 * 资金多步写的<b>原子性</b>在真实 MySQL 上的验证（money 接 {@code UnitOfWork} 的验收证据）。
 *
 * <p>为什么必须真库：回滚是数据库能力，内存端口上"passthrough + 顺序写"永远绿。
 * 这里用"动作已跑完、提交前炸掉"的装饰器把回滚逼出来——补上门禁前这些写是分次自动提交的，
 * 半路崩溃会留下"有订单没任务""分录已落而收件行未判定"这类无法自愈的资金差异。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("资金多步写原子性（真库）：下单 / 收款确认 / 同键并发")
class MoneyTransactionAtomicityIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9803L;
    private static final String MERCHANT = "1560009803";
    private static final byte[] CURSOR_SECRET = "money-tx-it-cursor-secret-0123456".getBytes();
    private static final byte[] CIPHER_KEY = "feige-money-tx-it-aes-key-012345".getBytes();

    private static JdbcTemplate jdbc;
    private static org.jooq.DSLContext dsl;
    private static MoneyIdGenerator ids;
    private static LedgerApplicationService ledgerApp;
    private static JooqMoneyDurableJobRepository jobs;
    private static StubGateway gateway;
    private static JooqUnitOfWork unitOfWork;

    @BeforeAll
    static void wireAgainstRealDatabase() {
        DriverManagerDataSource flywaySource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(flywaySource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(flywaySource);
        // 与生产同构：池化 DataSource + Hikari 钉住 READ COMMITTED + ThreadLocalTransactionProvider。
        // 三样都不可省：非池化的 DriverManagerDataSource 在嵌套工作单元下会把共享连接直接关掉
        // （"No operations allowed after connection closed"），而 MySQL 默认的 RR 快照
        // 会让幂等重放读不到并发动作刚提交的行（本用例第三版实测 404）。
        com.zaxxer.hikari.HikariConfig pool = new com.zaxxer.hikari.HikariConfig();
        pool.setJdbcUrl(MYSQL.getJdbcUrl());
        pool.setUsername(MYSQL.getUsername());
        pool.setPassword(MYSQL.getPassword());
        pool.setTransactionIsolation("TRANSACTION_READ_COMMITTED");
        pool.setMaximumPoolSize(4);
        javax.sql.DataSource dataSource = new com.zaxxer.hikari.HikariDataSource(pool);
        org.jooq.impl.DefaultConfiguration jooqConfiguration = new org.jooq.impl.DefaultConfiguration();
        jooqConfiguration.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(dataSource));
        jooqConfiguration.setTransactionProvider(new org.jooq.impl.ThreadLocalTransactionProvider(
                jooqConfiguration.connectionProvider()));
        jooqConfiguration.set(SQLDialect.MYSQL);
        dsl = DSL.using(jooqConfiguration);
        TimeProvider time = TimeProvider.system();
        AesGcmCipher cipher = new AesGcmCipher(CIPHER_KEY);
        CursorCodec cursors = new CursorCodec(CURSOR_SECRET, Duration.ofMinutes(30));
        ids = new MoneyIdGenerator(time, new SecureRandom());
        // 全链路共用一个事务边界实例（与生产一样：UnitOfWork 是单例 Bean）。
        unitOfWork = new JooqUnitOfWork(dsl);
        jobs = new JooqMoneyDurableJobRepository(dsl, time);
        ledgerApp = new LedgerApplicationService(new JooqLedgerRepository(dsl, cursors, time),
                new JooqWalletRepository(dsl, time), ids, time, MoneyPolicy.defaults(), unitOfWork);
        gateway = new StubGateway();
    }

    @Test
    @DisplayName("提交前崩溃：订单、两张任务、幂等占有、审计一起消失（不留任何半成品）")
    void createPaymentRollsBackEveryStep() {
        PublicId owner = PublicId.random();
        PublicId walletId = openWallet(owner);
        // 崩溃发生在边界内最后一步，因此"订单已插入"这件事根本不该被提交。
        PaymentApplicationService payments = payments(new ExplodingBeforeCommit(unitOfWork));
        long ordersBefore = count("payment_order");
        long jobsBefore = count("durable_job");
        long reservationsBefore = count("idempotency_record");
        long auditsBefore = count("security_event");

        assertThatThrownBy(() -> payments.createPayment(command(owner, walletId, 5_000L, "it-key-" + System.nanoTime())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("提交前崩溃");

        assertThat(count("payment_order")).as("订单必须一起回滚").isEqualTo(ordersBefore);
        assertThat(count("durable_job")).as("任务不能比订单先存在，也不能独自幸存").isEqualTo(jobsBefore);
        assertThat(count("idempotency_record"))
                .as("幂等占有跟着回滚：否则那把键会永远 IDEMPOTENT_REPLAY").isEqualTo(reservationsBefore);
        assertThat(count("security_event")).as("审计事实不得单独落地").isEqualTo(auditsBefore);
    }

    @Test
    @DisplayName("收款确认在边界内失败（落账失败）：订单 CAS、分录、收件行判定、事件审计全部回滚")
    void inBoundaryFailureRollsBackOrderStateAndEntries() {
        PublicId owner = PublicId.random();
        PublicId walletId = openWallet(owner);
        // 失败点刻意落在"订单已经 CAS 成 PAID 之后"：在落账这一步注入失败。平台现金户自 P0-A 起
        // 缺则自动开（空库首笔收款自我完备），不能再靠"本租户没有备付金科目"制造失败。
        LedgerApplicationService failingLedger = new LedgerApplicationService(
                new JooqLedgerRepository(dsl, new CursorCodec(CURSOR_SECRET, Duration.ofMinutes(30)),
                        TimeProvider.system()),
                new JooqWalletRepository(dsl, TimeProvider.system()), ids, TimeProvider.system(),
                MoneyPolicy.defaults(), unitOfWork) {
            @Override
            public PostResult post(String businessEventId, long tenantId, List<LedgerLeg> legs,
                                   PublicId operatorId) {
                throw ErrorCode.LEDGER_INSUFFICIENT_BALANCE.of("边界内注入的落账失败");
            }
        };
        PaymentApplicationService good = payments(unitOfWork, failingLedger);
        PublicId orderId = good.createPayment(command(owner, walletId, 6_400L, "it-key-" + System.nanoTime()))
                .paymentOrderId();
        PaymentOrder order = good.requireOrder(orderId);
        assertThat(order.state()).isEqualTo(PaymentState.CREATED);

        long entriesBefore = count("money_ledger_entry");
        long inboxesBefore = count("payment_callback_inbox");
        long walletVersionBefore = walletVersion(walletId);
        long auditsBefore = count("security_event");
        // 没有整体回滚时，库里就留下"订单显示已收款、账本里没有这笔钱"的差异——正是资金事故的形状。
        assertThatThrownBy(() -> good.handleCallback(paidCallback(order)))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .extracting(error -> ((com.feige.v2.kernel.error.V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.LEDGER_INSUFFICIENT_BALANCE);

        assertThat(good.requireOrder(orderId).state())
                .as("订单不能停在已收款但账本没有事实的状态").isEqualTo(PaymentState.CREATED);
        assertThat(count("money_ledger_entry")).as("分录要么全成要么全无").isEqualTo(entriesBefore);
        assertThat(count("payment_callback_inbox"))
                .as("收件行未判定才不会把后续重投当成重放").isEqualTo(inboxesBefore);
        assertThat(walletVersion(walletId)).as("钱包投影不能被单腿推进").isEqualTo(walletVersionBefore);
        assertThat(count("security_event")).as("审计与业务写同边界：回滚后不该留下一条「这笔已收款」的审计")
                .isEqualTo(auditsBefore);
    }

    @Test
    @DisplayName("同一把幂等键并发下单：库里只有一张订单，两个调用者拿到同一个订单号")
    void concurrentSameKeyProducesSingleOrder() throws Exception {
        PublicId owner = PublicId.random();
        PublicId walletId = openWallet(owner);
        IdempotencyKey key = IdempotencyKey.of("it-race-" + UUID.randomUUID().toString().substring(0, 13));
        PaymentApplicationService payments = payments(unitOfWork);
        long before = count("payment_order");
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (int thread = 0; thread < 2; thread++) {
                futures.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    try {
                        return payments.createPayment(command(owner, walletId, 3_200L, key)).paymentOrderId();
                    } catch (RuntimeException ex) {
                        return ex;
                    }
                }));
            }
            start.countDown();
            List<Object> outcomes = new ArrayList<>();
            for (Future<Object> future : futures) {
                outcomes.add(future.get(60, TimeUnit.SECONDS));
            }
            assertThat(outcomes).allMatch(outcome -> outcome instanceof PublicId)
                    .as("并发同键不该抛非领域异常：" + outcomes);
            assertThat(outcomes).extracting(outcome -> (PublicId) outcome)
                    .allMatch(((PublicId) outcomes.get(0))::equals);
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("payment_order") - before).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 装配与造数

    private PaymentApplicationService payments(UnitOfWork unitOfWork) {
        return payments(unitOfWork, ledgerApp);
    }

    private PaymentApplicationService payments(UnitOfWork unitOfWork, LedgerApplicationService ledger) {
        TimeProvider time = TimeProvider.system();
        AesGcmCipher cipher = new AesGcmCipher(CIPHER_KEY);
        CursorCodec cursors = new CursorCodec(CURSOR_SECRET, Duration.ofMinutes(30));
        var orders = new JooqPaymentOrderRepository(dsl, cursors, time);
        var cases = new JooqCompensationCaseRepository(dsl, cipher);
        var idempotency = new JooqIdempotentCommandRepository(dsl, cipher, Duration.ofDays(7));
        return new PaymentApplicationService(orders, new JooqCallbackInboxRepository(dsl, cipher), cases,
                idempotency, ledger, gateway, event -> {
                }, jobs, new JooqMoneyAuditTrail(dsl, cipher), MoneyPolicy.defaults(),
                com.feige.v2.money.config.MerchantRouting.none(), unitOfWork, time, ids);
    }

    /**
     * 只开用户钱包；平台现金户由收款路径按需自动开（P0-A）。边界内失败的注入点因此改在
     * 落账调用上（见 {@link #inBoundaryFailureRollsBackOrderStateAndEntries()}）。
     */
    private PublicId openWallet(PublicId owner) {
        return ledgerApp.openAccount(
                LedgerAccount.open(ids.next(), TENANT, LedgerAccountType.USER_WALLET, owner, "CNY")).accountId();
    }

    private PaymentApplicationService.CreatePaymentCommand command(PublicId owner, PublicId walletId, long minor,
                                                                  String key) {
        return new PaymentApplicationService.CreatePaymentCommand(TENANT, owner, walletId, walletId, MERCHANT,
                PaymentChannel.WECHAT, Money.ofCnyMinor(minor), null, null, IdempotencyKey.of(key), "trace-tx");
    }

    private PaymentApplicationService.CreatePaymentCommand command(PublicId owner, PublicId walletId, long minor,
                                                                  IdempotencyKey key) {
        return new PaymentApplicationService.CreatePaymentCommand(TENANT, owner, walletId, walletId, MERCHANT,
                PaymentChannel.WECHAT, Money.ofCnyMinor(minor), null, null, key, "trace-tx");
    }

    private PaymentGatewayPort.ChannelCallback paidCallback(PaymentOrder order) {
        return new PaymentGatewayPort.ChannelCallback(TENANT, order.orderId(), PaymentChannel.WECHAT,
                order.orderId().value(), MERCHANT, order.amount(), PaymentGatewayPort.ChannelPayOutcome.PAID,
                Instant.now(), "notify-" + order.orderId(), "digest-" + order.orderId(), "{}",
                StubGateway.SIGNATURE);
    }

    private long count(String table) {
        Long value = jdbc.queryForObject("select count(*) from " + table, Long.class);
        return value == null ? 0L : value;
    }

    /** 钱包投影行的版本：分录落地时它会跟着推进，因此回滚必须让它回到原值。 */
    private long walletVersion(PublicId accountId) {
        Long value = jdbc.queryForObject("select version from ledger_account where id = ?", Long.class,
                UuidBytes.toBytes(accountId.uuid()));
        return value == null ? -1L : value;
    }

    /**
     * "提交前崩溃"装饰器：只在<b>最外层</b>边界炸（内层账本边界照常提交到保存点），
     * 这样测的就是"外层提交失败时，边界内的所有写一起消失"，而不是嵌套保存点行为。
     */
    private static final class ExplodingBeforeCommit implements UnitOfWork {

        private final UnitOfWork delegate;
        private int depth;

        ExplodingBeforeCommit(UnitOfWork delegate) {
            this.delegate = delegate;
        }

        @Override
        public <T> T inTransaction(Supplier<T> action) {
            depth++;
            if (depth > 1) {
                try {
                    return delegate.inTransaction(action);
                } finally {
                    depth--;
                }
            }
            try {
                return delegate.inTransaction(() -> {
                    T result = action.get();
                    throw new IllegalStateException("模拟提交前崩溃（多步资金写必须整体回滚）");
                });
            } finally {
                depth--;
            }
        }
    }

    /** 渠道替身：本用例只关心回滚，外呼结果一律"受理"。 */
    private static final class StubGateway implements PaymentGatewayPort {

        static final String SIGNATURE = "sig-stub";

        @Override
        public boolean supports(PaymentChannel channel) {
            return true;
        }

        @Override
        public boolean verifySignature(ChannelCallback callback) {
            return true;
        }

        @Override
        public CheckoutTicket createPayment(PaymentOrder order) {
            return new CheckoutTicket(order.orderId().value(), order.expiresAt(), Map.of("prepayId", "P-STUB"));
        }

        @Override
        public PaymentStatus queryPayment(PaymentOrder order) {
            return new PaymentStatus(ChannelPayOutcome.PENDING, order.orderId().value(), order.amount(), null);
        }

        @Override
        public RefundReceipt refund(RefundOrder refund) {
            throw new GatewayUnavailableException("本用例不退款", new IllegalStateException("unused"), false);
        }

        @Override
        public RefundReceipt queryRefund(String outRefundNo) {
            throw new UnsupportedOperationException("IT 网关替身不触发退款查询");
        }

        @Override
        public RefundReceipt refundLatePayment(PaymentOrder order) {
            throw new UnsupportedOperationException("IT 网关替身不触发晚付退款");
        }

        @Override
        public StatementPage fetchStatement(PaymentChannel channel, String merchantId,
                                            java.time.LocalDate statementDate, String cursor) {
            throw new UnsupportedOperationException("IT 网关替身不触发账单拉取");
        }
    }
}
