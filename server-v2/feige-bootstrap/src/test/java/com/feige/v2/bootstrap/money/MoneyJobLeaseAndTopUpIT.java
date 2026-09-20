package com.feige.v2.bootstrap.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.money.JooqCallbackInboxRepository;
import com.feige.v2.infrastructure.db.money.JooqChannelStatementRepository;
import com.feige.v2.infrastructure.db.money.JooqChannelStatementStore;
import com.feige.v2.infrastructure.db.money.JooqCompensationCaseRepository;
import com.feige.v2.infrastructure.db.money.JooqIdempotentCommandRepository;
import com.feige.v2.infrastructure.db.money.JooqLedgerRepository;
import com.feige.v2.infrastructure.db.money.JooqMoneyAuditTrail;
import com.feige.v2.infrastructure.db.money.JooqMoneyDurableJobRepository;
import com.feige.v2.infrastructure.db.money.JooqPaymentOrderRepository;
import com.feige.v2.infrastructure.db.money.JooqRefundOrderRepository;
import com.feige.v2.infrastructure.db.money.JooqSettlementRepository;
import com.feige.v2.infrastructure.db.money.JooqWalletRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.MoneyDurableJobWorker;
import com.feige.v2.money.application.MoneyIdGenerator;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.RefundApplicationService;
import com.feige.v2.money.application.StatementApplicationService;
import com.feige.v2.money.application.ReconciliationApplicationService;
import com.feige.v2.money.config.MerchantRouting;
import com.feige.v2.money.config.MoneyPolicy;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.PaymentState;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.port.DurableJobPort.DurableJob;
import com.feige.v2.money.port.DurableJobPort.Kind;
import com.feige.v2.money.port.DomainEventPublisher;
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
 * 资金任务租约与充值下单在<b>真实 MySQL</b> 上的验证。
 *
 * <p>单测（MockConnection）只能证明语句形状；"两个 worker 会不会领到同一张任务"这件事的真语义
 * 来自 {@code FOR UPDATE SKIP LOCKED} + 条件 UPDATE + 唯一索引，全都在数据库里。这也是渠道调用
 * 唯一的重复防线：领了同一张任务的两个 worker 会各自向渠道发一次扣款请求。
 *
 * <p>时间全部显式传给 {@code claimDue}（它的 {@code now} 是入参而不是墙钟），因此"租约未到期不可接管、
 * 到期后可接管、退避期内不可领、退避结束可领"这四条都能在同一个容器里确定性复现，不需要睡任何一秒。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("资金任务租约 / 退避 / 名字空间隔离 + 充值下单（真库）")
class MoneyJobLeaseAndTopUpIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9801L;
    private static final String MERCHANT = "1560009801";
    private static final Instant T0 = Instant.parse("2026-09-20T03:00:00Z");
    private static final Duration LEASE = Duration.ofSeconds(30);
    private static final byte[] CURSOR_SECRET = "money-job-it-cursor-secret-012345".getBytes();
    /** AesGcmCipher 校验的是字节数（32 正好），字符串少一个字符就在装配期炸掉。 */
    private static final byte[] CIPHER_KEY = "feige-money-job-it-aes-key-01234".getBytes();

    private static JdbcTemplate jdbc;
    private static JooqMoneyDurableJobRepository jobs;
    private static JooqLedgerRepository ledgerStore;
    private static MoneyIdGenerator ids;
    private static PaymentApplicationService payments;
    private static MoneyDurableJobWorker worker;
    private static StubGateway gateway;

    @BeforeAll
    static void wireAgainstRealDatabase() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        var dsl = DSL.using(dataSource, SQLDialect.MYSQL);
        TimeProvider time = TimeProvider.system();
        // 真库用例一律用真事务边界：这里的"要么全成要么全无"才是交付时会发生的事。
        var unitOfWork = new JooqUnitOfWork(dsl);
        AesGcmCipher cipher = new AesGcmCipher(CIPHER_KEY);
        CursorCodec cursors = new CursorCodec(CURSOR_SECRET, Duration.ofMinutes(30));
        ids = new MoneyIdGenerator(time, new SecureRandom());
        jobs = new JooqMoneyDurableJobRepository(dsl, time);
        ledgerStore = new JooqLedgerRepository(dsl, cursors, time);
        LedgerApplicationService ledger = new LedgerApplicationService(ledgerStore,
                new JooqWalletRepository(dsl, time), ids, time, MoneyPolicy.defaults(), unitOfWork);
        var orders = new JooqPaymentOrderRepository(dsl, cursors, time);
        var cases = new JooqCompensationCaseRepository(dsl, cipher);
        var idempotency = new JooqIdempotentCommandRepository(dsl, cipher, Duration.ofDays(7));
        var audit = new JooqMoneyAuditTrail(dsl, cipher);
        gateway = new StubGateway();
        DomainEventPublisher events = event -> {
        };
        MerchantRouting routing = MerchantRouting.forWechatFamily(Map.of(MERCHANT, TENANT),
                Map.of(TENANT, MERCHANT));
        payments = new PaymentApplicationService(orders, new JooqCallbackInboxRepository(dsl, cipher), cases,
                idempotency, ledger, gateway, events, jobs, audit, MoneyPolicy.defaults(), routing, unitOfWork,
                time, ids);
        RefundApplicationService refunds = new RefundApplicationService(orders,
                new JooqRefundOrderRepository(dsl), cases, idempotency, ledger, gateway, events, jobs, audit,
                MoneyPolicy.defaults(), unitOfWork, time, ids);
        var statements = new StatementApplicationService(gateway,
                new JooqChannelStatementStore(dsl), orders, jobs, audit, MoneyPolicy.defaults(), unitOfWork,
                time, ids);
        var reconciliations = new ReconciliationApplicationService(orders,
                new JooqRefundOrderRepository(dsl), new JooqSettlementRepository(dsl, cursors, time),
                new JooqWalletRepository(dsl, time), ledger, cases,
                new JooqChannelStatementRepository(dsl, cursors, time), events, audit, unitOfWork, time, ids);
        worker = new MoneyDurableJobWorker(jobs, payments, refunds, statements, reconciliations,
                MoneyPolicy.defaults(), time);
    }

    // ------------------------------------------------------------------ 租约与退避
    //
    // 三个纯租约用例各占一种 job_type：同一容器里别的用例会往 CHANNEL_CREATE_PAYMENT /
    // CLOSE_EXPIRED_PAYMENT 里排队并用墙钟领取，共用类型会让"恰好领到 N 条"这种断言变成掷骰子。

    @Test
    @DisplayName("租约期内别人领不走；到期（持锁 worker 崩溃）后后来者可以接管")
    void leaseBlocksThenExpires() {
        PublicId jobId = PublicId.random();
        queue(Kind.IMPORT_CHANNEL_STATEMENT, jobId);

        assertThat(jobs.claimDue(Kind.IMPORT_CHANNEL_STATEMENT, "worker-1", T0, 10, LEASE))
                .extracting(DurableJob::jobId).containsExactly(jobId);
        assertThat(jobs.claimDue(Kind.IMPORT_CHANNEL_STATEMENT, "worker-2", T0.plusSeconds(5), 10, LEASE))
                .as("租约未到期：同一张任务不能被第二个 worker 领走，否则就是两次扣款").isEmpty();
        assertThat(jobs.claimDue(Kind.IMPORT_CHANNEL_STATEMENT, "worker-2", T0.plusSeconds(31), 10, LEASE))
                .as("租约到期：崩溃 worker 手里的任务必须能被接管，否则渠道调用永久卡死")
                .extracting(DurableJob::jobId).containsExactly(jobId);
        Map<String, Object> running = jobRow(jobId);
        assertThat(running).containsEntry("state", "RUNNING").containsEntry("attempts", 0);
        assertThat((String) running.get("lease_owner"))
                .as("接管改写署名，attempts 不变（接管不是重试）").isEqualTo("worker-2");
    }

    @Test
    @DisplayName("结单：状态 SUCCEEDED、租约释放，且不会被再次领取")
    void finishedJobReleasesLeaseAndStopsBeingClaimed() {
        PublicId jobId = PublicId.random();
        queue(Kind.RECONCILE_PAYMENT_ORDER, jobId);
        jobs.claimDue(Kind.RECONCILE_PAYMENT_ORDER, "worker-1", T0, 10, LEASE);

        assertThat(jobs.markFinished(jobId, T0.plusSeconds(10))).isTrue();
        assertThat(jobs.markFinished(jobId, T0.plusSeconds(12)))
                .as("重复结单返回 false：这次执行是重复劳动").isFalse();
        assertThat(jobs.claimDue(Kind.RECONCILE_PAYMENT_ORDER, "worker-2", T0.plusSeconds(600), 10, LEASE))
                .isEmpty();
        Map<String, Object> row = jobRow(jobId);
        assertThat(row).containsEntry("state", "SUCCEEDED");
        assertThat((LocalDateTime) row.get("lease_until")).as("终态行不留租约").isNull();
        assertThat((LocalDateTime) row.get("finished_at")).isNotNull();
    }

    @Test
    @DisplayName("失败重投：退避结束前不可领，结束后可领；预算耗尽置 FAILED 并且不再被领")
    void failedJobWaitsForBackoffThenRetriesUntilBudget() {
        PublicId jobId = PublicId.random();
        queue(Kind.CHANNEL_REFUND_LATE_PAYMENT, jobId);
        jobs.claimDue(Kind.CHANNEL_REFUND_LATE_PAYMENT, "worker-1", T0, 10, LEASE);

        assertThat(jobs.markFailed(jobId, "渠道超时", T0.plusSeconds(90))).isTrue();
        assertThat(jobRow(jobId)).containsEntry("state", "RETRY").containsEntry("attempts", 1);
        assertThat(jobs.claimDue(Kind.CHANNEL_REFUND_LATE_PAYMENT, "worker-1", T0.plusSeconds(60), 10, LEASE))
                .as("run_after 没到就不该被领：否则退避形同虚设，渠道会被打爆").isEmpty();
        assertThat(jobs.claimDue(Kind.CHANNEL_REFUND_LATE_PAYMENT, "worker-1", T0.plusSeconds(91), 10, LEASE))
                .extracting(DurableJob::jobId).containsExactly(jobId);

        jdbc.update("update durable_job set attempts = 7 where id = ?", UuidBytes.toBytes(jobId.uuid()));
        assertThat(jobs.markFailed(jobId, "第 8 次仍失败", T0.plusSeconds(600))).isTrue();
        assertThat(jobRow(jobId)).containsEntry("state", "FAILED");
        assertThat(jobs.claimDue(Kind.CHANNEL_REFUND_LATE_PAYMENT, "worker-1", T0.plusSeconds(10_000), 10, LEASE))
                .as("重试预算耗尽后不再自动领取，转人工/死信通道").isEmpty();
    }

    @Test
    @DisplayName("名字空间隔离：platform 的任务行不被资金 worker 领走，也不被资金 worker 回填")
    void platformRowsStayOutOfReach() {
        PublicId platformRow = PublicId.random();
        jdbc.update("insert into durable_job (id, job_type, business_key, tenant_id, state, run_after, attempts,"
                + " max_attempts, created_at, updated_at) values (?, 'ES_REBUILD', ?, ?, 'READY', ?, 0, 8, ?, ?)",
                UuidBytes.toBytes(platformRow.uuid()), "es:rebuild:it", TENANT, utc(T0), utc(T0), utc(T0));

        assertThat(jobs.claimDue(Kind.CHANNEL_CREATE_PAYMENT, "worker-1", T0, 50, LEASE))
                .extracting(DurableJob::jobId).doesNotContain(platformRow);
        assertThat(jobs.markFinished(platformRow, T0.plusSeconds(5)))
                .as("资金侧回填不得改写别的上下文的行").isFalse();
        assertThat(jobRow(platformRow)).containsEntry("state", "READY");
    }

    // ------------------------------------------------------------------ 充值下单链路

    @Test
    @DisplayName("充值下单：商户号进订单、排队渠道调用与关单两张任务，worker 领走后订单转 AUTHORIZED")
    void topUpOrderIsCreatedThenDrained() {
        PublicId owner = PublicId.random();
        LedgerAccount wallet = openWallet(owner);
        assertThat(payments.merchantIdOf(TENANT, PaymentChannel.WECHAT)).isEqualTo(MERCHANT);

        PaymentApplicationService.CreatePaymentResult created = payments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(TENANT, owner, wallet.accountId(),
                        wallet.accountId(), payments.merchantIdOf(TENANT, PaymentChannel.WECHAT),
                        PaymentChannel.WECHAT, Money.ofCnyMinor(5_000L), null, null,
                        IdempotencyKey.of("it-topup-" + UUID.randomUUID()), "trace-topup"));

        Map<String, Object> order = orderRow(created.paymentOrderId());
        assertThat(order).containsEntry("merchant_id", MERCHANT)
                .containsEntry("state", "CREATED")
                .containsEntry("amount_minor", 5_000L)
                .containsEntry("currency", "CNY")
                .containsEntry("channel", "WECHAT");
        // 两张任务都在下单事务里排队（不在这里领取：领取会写租约，后面的 drain 就拿不到同一张任务了）。
        assertThat(queuedCount(Kind.CHANNEL_CREATE_PAYMENT, created.paymentOrderId()))
                .as("充值下单必须把渠道调用排队，而不是在请求线程里发 HTTP").isEqualTo(1);
        assertThat(queuedCount(Kind.CLOSE_EXPIRED_PAYMENT, created.paymentOrderId()))
                .as("每张订单出生时就带关单任务，否则过期单永远停在 CREATED").isEqualTo(1);

        MoneyDurableJobWorker.DrainOutcome drained = worker.drain(Kind.CHANNEL_CREATE_PAYMENT, "worker-1", 50,
                LEASE);

        assertThat(drained.succeeded()).isGreaterThanOrEqualTo(1);
        assertThat(gateway.calls).contains("create:" + created.paymentOrderId());
        assertThat(orderRow(created.paymentOrderId())).containsEntry("state", "AUTHORIZED")
                .containsEntry("channel_txn_id", created.paymentOrderId().value());
        // 首存写聚合的初始版本 0，渠道授权走 CAS 推到 1（不是"对象自己改版本号"）。
        assertThat(orderRow(created.paymentOrderId()).get("version")).isEqualTo(1L);
    }

    @Test
    @DisplayName("渠道不可用时任务不结单：留在队列里按退避重投，订单仍是 CREATED（不判本地失败）")
    void unavailableGatewayKeepsOrderPayable() {
        PublicId owner = PublicId.random();
        LedgerAccount wallet = openWallet(owner);
        PaymentApplicationService.CreatePaymentResult created = payments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(TENANT, owner, wallet.accountId(),
                        wallet.accountId(), MERCHANT, PaymentChannel.WECHAT, Money.ofCnyMinor(800L), null, null,
                        IdempotencyKey.of("it-topup-" + UUID.randomUUID()), "trace-unavailable"));
        gateway.unavailable = true;
        try {
            MoneyDurableJobWorker.DrainOutcome outcome = worker.drain(Kind.CHANNEL_CREATE_PAYMENT, "worker-1",
                    50, LEASE);

            assertThat(outcome.claimed()).isGreaterThanOrEqualTo(1);
            assertThat(outcome.succeeded()).isZero();
            assertThat(outcome.retried()).isGreaterThanOrEqualTo(1);
            assertThat(orderRow(created.paymentOrderId())).containsEntry("state", "CREATED");
        } finally {
            gateway.unavailable = false;
        }
    }

    @Test
    @DisplayName("同一张任务只被一个 worker 推进：租约期内第二方领不到，结单后重复回填返回 false")
    void concurrentClaimYieldsSingleExecutor() {
        PublicId owner = PublicId.random();
        LedgerAccount wallet = openWallet(owner);
        PaymentApplicationService.CreatePaymentResult created = payments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(TENANT, owner, wallet.accountId(),
                        wallet.accountId(), MERCHANT, PaymentChannel.WECHAT, Money.ofCnyMinor(1_500L), null, null,
                        IdempotencyKey.of("it-topup-" + UUID.randomUUID()), "trace-race"));
        // 订单任务以墙钟排队，因此按墙钟领取。
        Instant claimedAt = Instant.now();
        PublicId jobId = jobs.claimDue(Kind.CHANNEL_CREATE_PAYMENT, "worker-1", claimedAt, 50, LEASE)
                .stream().filter(job -> job.subjectId().equals(created.paymentOrderId()))
                .findFirst().orElseThrow().jobId();

        assertThat(jobs.claimDue(Kind.CHANNEL_CREATE_PAYMENT, "worker-2", claimedAt.plusSeconds(5), 50, LEASE))
                .as("租约还没到期：worker-2 不能拿到同一张任务").extracting(DurableJob::jobId).doesNotContain(jobId);
        assertThat(jobs.markFinished(jobId, claimedAt.plusSeconds(10))).isTrue();
        assertThat(jobs.markFinished(jobId, claimedAt.plusSeconds(11)))
                .as("第二次回填必须返回 false：这次执行是重复劳动").isFalse();
    }

    // ------------------------------------------------------------------ 造数与读回

    private LedgerAccount openWallet(PublicId owner) {
        // 直接经仓储开户：本用例测的是任务租约与订单事实，开户路径由资金账本竖切片用例覆盖。
        return ledgerStore.openAccount(LedgerAccount.open(ids.next(), TENANT, LedgerAccountType.USER_WALLET, owner,
                "CNY"));
    }

    private static void queue(Kind kind, PublicId jobId) {
        jobs.schedule(DurableJob.immediate(jobId, kind, TENANT, PublicId.random(), T0, "trace-lease"));
    }

    /** 某张订单的某类任务是否已排队：按 {@code (job_type, business_key)} 唯一键读，不靠对象身份。 */
    private static int queuedCount(Kind kind, PublicId subjectId) {
        Integer counted = jdbc.queryForObject("select count(*) from durable_job where job_type = ?"
                + " and business_key = ?", Integer.class, kind.name(), kind.name() + ":" + subjectId);
        return counted == null ? 0 : counted;
    }

    private Map<String, Object> jobRow(PublicId jobId) {
        return jdbc.queryForMap("select state, attempts, lease_owner, lease_until, finished_at, run_after"
                + " from durable_job where id = ?", UuidBytes.toBytes(jobId.uuid()));
    }

    private Map<String, Object> orderRow(PublicId orderId) {
        return jdbc.queryForMap("select merchant_id, state, amount_minor, currency, channel, channel_txn_id,"
                + " version from payment_order where id = ?", UuidBytes.toBytes(orderId.uuid()));
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    /** 真库之外的唯一替身：渠道是外部系统，这里只脚本化"受理/不可用"两种回答。 */
    private static final class StubGateway implements PaymentGatewayPort {

        private final List<String> calls = new ArrayList<>();
        private volatile boolean unavailable;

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
            calls.add("create:" + order.orderId());
            if (unavailable) {
                throw new GatewayUnavailableException("渠道不可用", new IllegalStateException("down"), false);
            }
            return new CheckoutTicket(order.orderId().value(), order.expiresAt(), Map.of("prepayId", "PREPAY-IT"));
        }

        @Override
        public PaymentStatus queryPayment(PaymentOrder order) {
            calls.add("query:" + order.orderId());
            return new PaymentStatus(PaymentGatewayPort.ChannelPayOutcome.PENDING, null, null, null);
        }

        @Override
        public RefundReceipt refund(RefundOrder refund) {
            return RefundReceipt.unknown();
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
