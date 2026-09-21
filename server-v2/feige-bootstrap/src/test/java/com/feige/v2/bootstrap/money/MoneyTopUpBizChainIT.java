package com.feige.v2.bootstrap.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.money.PaymentBizType;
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
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.MoneyDurableJobWorker;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.StatementApplicationService;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.config.MerchantRouting;
import com.feige.v2.money.config.MoneyConfiguration;
import com.feige.v2.money.config.MoneyPolicy;
import com.feige.v2.money.domain.ledger.AccountNature;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.PaymentState;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import com.feige.v2.money.port.DomainEventPublisher;
import com.feige.v2.money.port.DurableJobPort.Kind;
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
 * 充值链路与支付业务归属（{@code payment_order.biz_type/biz_id}，V23 补列）在<b>真实 MySQL</b> 上的端到端验证。
 *
 * <p>为什么必须真库：交付层把 {@code bizType/bizId} 填进命令之后，这两个值还要穿过聚合字段、
 * 仓储写列、BINARY(16)/VARCHAR(32) 往返、回读映射、视图下发共六处；单测跑在内存端口上、
 * MockMvc 用例直接构造服务端 DTO，两边都碰不到列与 SQL。项目红线是
 * "凡 port 真身实现，编译 + 单测绿不算验证过"（§12.8），而 §12.6 已经示范过一次后果：
 * V15 补列只补不回填，读路径整行读不回来，单测全绿了三个星期。
 *
 * <p>装配走 {@link MoneyConfiguration#compose} 而不是逐个 new 应用服务：与生产 Bean 同一构造顺序、
 * 同一份端口实例，"compose 两次导致状态不共享"这类装配漂移会在这里现形。
 *
 * <p>渠道仍是替身：微信证书与沙箱属 BLOCKED。这里证的是本地链路
 * （下单→外呼受理→回调确认→钱包投影→详情下发）在真库上闭合；
 * 密码学验签在 {@code PaymentCallbackApplicationService} 与 {@code WechatPayV3CallbackVerifier} 侧另有单测。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("充值 E2E 与 biz 归属（真库）：下单→worker 外呼→回调→钱包到账→详情下发 bizType/bizId")
class MoneyTopUpBizChainIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9901L;
    private static final long OTHER_TENANT = 9902L;
    private static final String MERCHANT = "1560009901";
    private static final Duration LEASE = Duration.ofSeconds(30);
    private static final byte[] CURSOR_SECRET = "money-chain-it-cursor-secret-012".getBytes();
    /** AesGcmCipher 校验字节数（必须 32），差一个字符在装配期就炸。 */
    private static final byte[] CIPHER_KEY = "feige-money-chain-aes-key-012345".getBytes();

    private static JdbcTemplate jdbc;
    private static LedgerApplicationService ledger;
    private static WalletApplicationService wallets;
    private static PaymentApplicationService payments;
    private static MoneyDurableJobWorker worker;
    private static StubGateway gateway;
    private static List<DomainEventEnvelope<?>> events;

    @BeforeAll
    static void wireProductionComposition() {
        var pooled = V2TestSchemas.pooledDataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(pooled)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(pooled);
        var dsl = V2TestSchemas.transactionalDsl(pooled);
        // 事务三件套必须齐全（池化 + READ COMMITTED + ThreadLocalTransactionProvider）：
        // 少任何一件，"多步写要么全成要么全无"就是假话——见 §16.1 与 V2TestSchemas.pooledDataSource。
        // 这一行以前写的是 DSL.using(pooled, dialect)，只配齐了前两件（它不装 TransactionProvider）；
        // 真容器实测那种装配下工作单元里的写在异常后仍能从另一条连接数到 ⇒ 第三件由
        // V2TestSchemas.transactionalDsl 补上。
        var unitOfWork = new JooqUnitOfWork(dsl);
        TimeProvider time = TimeProvider.system();
        AesGcmCipher cipher = new AesGcmCipher(CIPHER_KEY);
        CursorCodec cursors = new CursorCodec(CURSOR_SECRET, Duration.ofMinutes(30));
        gateway = new StubGateway();
        events = new ArrayList<>();
        DomainEventPublisher recorder = event -> {
            synchronized (events) {
                events.add(event);
            }
        };
        // 本类不调 PaymentCallbackApplicationService（那是 HTTP 入口那半区），验签器只占位；
        // 刻意返回 reject 而不是 null：null 会让"忘了接"看起来像"验签通过"。
        CallbackSignatureVerifier verifier = raw -> CallbackSignatureVerifier.Translation
                .reject("IT 台架不做密码学验签");
        MoneyPolicy policy = MoneyPolicy.defaults();
        MerchantRouting routing = MerchantRouting.forWechatFamily(Map.of(MERCHANT, TENANT),
                Map.of(TENANT, MERCHANT));
        var ledgerStore = new JooqLedgerRepository(dsl, cursors, time);
        MoneyConfiguration.MoneyServices services = new MoneyConfiguration(policy, Map.of(MERCHANT, TENANT), routing)
                .compose(new MoneyConfiguration.PortBundle(ledgerStore, new JooqWalletRepository(dsl, time),
                        new JooqPaymentOrderRepository(dsl, cursors, time), new JooqRefundOrderRepository(dsl),
                        new JooqCallbackInboxRepository(dsl, cipher),
                        new JooqSettlementRepository(dsl, cursors, time),
                        new JooqCompensationCaseRepository(dsl, cipher),
                        new JooqIdempotentCommandRepository(dsl, cipher, Duration.ofDays(7)),
                        new JooqMoneyDurableJobRepository(dsl, time),
                        new JooqChannelStatementRepository(dsl, cursors, time),
                        new JooqChannelStatementStore(dsl), gateway, verifier, recorder,
                        new JooqMoneyAuditTrail(dsl, cipher), time), unitOfWork);
        ledger = services.ledger();
        wallets = services.wallets();
        payments = services.payments();
        worker = new MoneyDurableJobWorker(new JooqMoneyDurableJobRepository(dsl, time), payments, services.refunds(),
                services.statements(), services.reconciliations(), policy, time);
        provisionCashAccount(TENANT);
        provisionCashAccount(OTHER_TENANT);
    }

    /** 备付金科目：{@code postCaptureFact} 的另一条腿就是它，缺失时收款确认按 RESOURCE_NOT_FOUND 失败。 */
    private static void provisionCashAccount(long tenantId) {
        ledger.findPlatformAccount(tenantId, LedgerAccountType.USER_WALLET, AccountNature.ASSET)
                .orElseGet(() -> ledger.openAccount(LedgerAccount.openPlatformAccount(PublicId.random(), tenantId,
                        LedgerAccountType.USER_WALLET, AccountNature.ASSET, Money.CNY)));
    }

    // ------------------------------------------------------------------ 链路

    @Test
    @DisplayName("充值全链路：biz 归属从命令落到列、worker 外呼带回收银台参数、回调确认后钱包到账、回读仍带 biz")
    void topUpChainCarriesBizReferenceEndToEnd() {
        PublicId owner = PublicId.random();
        LedgerAccount wallet = wallets.openWalletAccount(TENANT, owner, Money.CNY);
        assertThat(wallet.type()).isEqualTo(LedgerAccountType.USER_WALLET);

        PaymentApplicationService.CreatePaymentResult created = payments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(TENANT, owner, wallet.accountId(),
                        wallet.accountId(), MERCHANT, PaymentChannel.WECHAT, Money.ofCnyMinor(5_000L),
                        PaymentBizType.WALLET_TOP_UP.name(), wallet.accountId(),
                        IdempotencyKey.of("it-chain-" + UUID.randomUUID()), "trace-chain"));

        // 1) 列上真的有这笔事实（不是只在内存对象里带着走一趟）。
        Map<String, Object> row = orderRow(created.paymentOrderId());
        assertThat(row.get("biz_type")).as("V23 的 biz_type 列必须由写路径填上").isEqualTo("WALLET_TOP_UP");
        assertThat((byte[]) row.get("biz_id")).as("biz_id 与入账钱包是同一条事实，BINARY(16) 原样往返")
                .isEqualTo(UuidBytes.toBytes(wallet.accountId().uuid()));
        assertThat(row.get("state")).isEqualTo("CREATED");
        assertThat(queuedCount(Kind.CHANNEL_CREATE_PAYMENT, created.paymentOrderId()))
                .as("充值单出生即带渠道下单任务，否则永远停在 CREATED").isEqualTo(1);

        // 2) worker 领任务外呼：订单转 AUTHORIZED，收银台参数随 V20 的 checkout_params 落库。
        MoneyDurableJobWorker.DrainOutcome drained = worker.drain(Kind.CHANNEL_CREATE_PAYMENT, "worker-chain", 50,
                LEASE);
        assertThat(drained.succeeded()).as("这一轮必须把渠道下单任务做掉").isGreaterThanOrEqualTo(1);
        assertThat(gateway.calls).contains("create:" + created.paymentOrderId());
        assertThat(orderRow(created.paymentOrderId())).containsEntry("state", "AUTHORIZED");
        assertThat(payments.requireOrder(created.paymentOrderId()).checkoutParams())
                .as("CheckoutTicket.clientParams 必须随 AUTHORIZED 落库（§15.5.2 收口：客户端要调得起收银台）")
                .containsEntry("prepayId", "PREPAY-" + created.paymentOrderId().value());

        // 3) 回调确认收款：订单 PAID、TOP_UP 分录一条、钱包投影到账 5000、事件一条。
        PaymentOrder authorized = payments.requireOrder(created.paymentOrderId());
        PaymentApplicationService.CallbackResult paid = payments.handleCallback(
                new PaymentGatewayPort.ChannelCallback(TENANT, authorized.orderId(), authorized.channel(),
                        authorized.channelTransactionId(), MERCHANT, authorized.amount(),
                        PaymentGatewayPort.ChannelPayOutcome.PAID, Instant.now(),
                        "notify-" + authorized.channelTransactionId(), "digest-chain", "raw-chain",
                        StubGateway.VALID_SIGNATURE));
        assertThat(paid.status()).isEqualTo(PaymentApplicationService.CallbackResult.Status.PAID);

        assertThat(payments.requireOrder(created.paymentOrderId()).state()).isEqualTo(PaymentState.PAID);
        assertThat(topUpEntries(wallet.accountId()))
                .as("入账账户=申请人钱包，来源必须判成 TOP_UP 而不是 PAYMENT_CAPTURE").hasSize(1);
        assertThat(wallets.requireWallet(wallet.accountId()).available()).isEqualTo(Money.ofCnyMinor(5_000L));
        assertThat(eventCount(EventKind.PAYMENT_SUCCEEDED)).as("重复确认不得再发一条已支付事件").isEqualTo(1);

        // 4) 详情下发：biz 归属经仓储从真库读回来仍然齐（交付层读的就是这同一份事实）。
        PaymentOrder delivered = payments.findForTenant(TENANT, created.paymentOrderId());
        assertThat(delivered.bizType()).isEqualTo(PaymentBizType.WALLET_TOP_UP.name());
        assertThat(delivered.bizId()).isEqualTo(wallet.accountId());
    }

    @Test
    @DisplayName("无业务归属的行必须仍可读：biz 两列 NULL 不触发非空校验（V15 那类地雷不重演）")
    void rowsWithoutBizOwnerStayReadable() {
        PublicId owner = PublicId.random();
        LedgerAccount wallet = wallets.openWalletAccount(OTHER_TENANT, owner, Money.CNY);
        PaymentApplicationService.CreatePaymentResult created = payments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(OTHER_TENANT, owner, wallet.accountId(),
                        wallet.accountId(), MERCHANT, PaymentChannel.WECHAT, Money.ofCnyMinor(700L),
                        null, null, IdempotencyKey.of("it-nobiz-" + UUID.randomUUID()), "trace-nobiz"));

        assertThat(orderRow(created.paymentOrderId()).get("biz_type")).isNull();
        PaymentOrder restored = payments.requireOrder(created.paymentOrderId());
        assertThat(restored.bizType()).as("列 NULL 读回必须是 null，而不是折成任何业务类型").isNull();
        assertThat(restored.bizId()).isNull();
        assertThat(restored.state()).as("读路径不得因为缺业务归属就整行读不回来").isEqualTo(PaymentState.CREATED);
        assertThat(payments.listForUser(OTHER_TENANT, owner, null, 10).items())
                .extracting(PaymentOrder::orderId).contains(created.paymentOrderId());
    }

    @Test
    @DisplayName("幂等：同键同请求重放首次订单且 biz 原样；同键换业务归属判 409 而不是静默指到另一笔业务")
    void idempotentReplayKeepsBizReferenceAndRejectsDifferentBiz() {
        PublicId owner = PublicId.random();
        LedgerAccount wallet = wallets.openWalletAccount(TENANT, owner, Money.CNY);
        IdempotencyKey key = IdempotencyKey.of("it-replay-" + UUID.randomUUID());
        PaymentApplicationService.CreatePaymentCommand first = new PaymentApplicationService.CreatePaymentCommand(
                TENANT, owner, wallet.accountId(), wallet.accountId(), MERCHANT, PaymentChannel.WECHAT,
                Money.ofCnyMinor(1_200L), PaymentBizType.WALLET_TOP_UP.name(), wallet.accountId(), key,
                "trace-replay");

        PaymentApplicationService.CreatePaymentResult created = payments.createPayment(first);
        PaymentApplicationService.CreatePaymentResult replay = payments.createPayment(first);

        assertThat(replay.replayed()).as("同键同摘要必须按重放处理").isTrue();
        assertThat(replay.paymentOrderId()).isEqualTo(created.paymentOrderId());
        assertThat(orderRows(created.paymentOrderId())).as("重放不得再建一张订单行").isEqualTo(1);
        assertThat(payments.requireOrder(created.paymentOrderId()).bizId()).isEqualTo(wallet.accountId());

        assertThatThrownBy(() -> payments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(TENANT, owner, wallet.accountId(),
                        wallet.accountId(), MERCHANT, PaymentChannel.WECHAT, Money.ofCnyMinor(1_200L),
                        PaymentBizType.ERRAND.name(), PublicId.random(), key, "trace-replay-2")))
                .as("同键换业务归属不是同一笔请求：静默重放会把客户端指到另一笔业务上")
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.IDEMPOTENT_KEY_REUSED));
        assertThat(orderRows(created.paymentOrderId())).isEqualTo(1);
        assertThat(payments.requireOrder(created.paymentOrderId()).bizType())
                .as("被拒的复用不得改写首次订单的业务归属").isEqualTo(PaymentBizType.WALLET_TOP_UP.name());
    }

    @Test
    @DisplayName("未登记的业务类型在命令构造期就拒绝，绝不下发到列里")
    void unknownBizTypeIsRejectedAtCommandBoundary() {
        PublicId owner = PublicId.random();
        LedgerAccount wallet = wallets.openWalletAccount(TENANT, owner, Money.CNY);
        assertThatThrownBy(() -> payments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(TENANT, owner, wallet.accountId(),
                        wallet.accountId(), MERCHANT, PaymentChannel.WECHAT, Money.ofCnyMinor(100L),
                        "MINE_ROCKET_SHIPPING", null, IdempotencyKey.of("it-bogus-" + UUID.randomUUID()),
                        "trace-bogus")))
                .isInstanceOfSatisfying(V2Exception.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(ex.detail()).contains("MINE_ROCKET_SHIPPING");
                });
        assertThat(jdbc.queryForObject("select count(*) from payment_order where biz_type = ?", Integer.class,
                "MINE_ROCKET_SHIPPING")).as("非法枚举名不得留进行里").isZero();
    }

    // ------------------------------------------------------------------ 读回工具

    private List<com.feige.v2.money.domain.ledger.LedgerEntry> topUpEntries(PublicId accountId) {
        return ledger.allEntries(accountId, LedgerBalanceSlot.AVAILABLE).stream()
                .filter(entry -> entry.sourceType() == LedgerSourceType.TOP_UP)
                .filter(entry -> entry.accountId().equals(accountId))
                .toList();
    }

    private int eventCount(EventKind kind) {
        synchronized (events) {
            return (int) events.stream().filter(event -> event.kind() == kind).count();
        }
    }

    private Map<String, Object> orderRow(PublicId orderId) {
        return jdbc.queryForMap("select biz_type, biz_id, state, amount_minor, currency, merchant_id,"
                + " channel_txn_id, checkout_params from payment_order where id = ?",
                UuidBytes.toBytes(orderId.uuid()));
    }

    private int orderRows(PublicId orderId) {
        Integer counted = jdbc.queryForObject("select count(*) from payment_order where id = ?", Integer.class,
                UuidBytes.toBytes(orderId.uuid()));
        return counted == null ? 0 : counted;
    }

    private static int queuedCount(Kind kind, PublicId subjectId) {
        Integer counted = jdbc.queryForObject("select count(*) from durable_job where job_type = ?"
                + " and business_key = ?", Integer.class, kind.name(), kind.name() + ":" + subjectId);
        return counted == null ? 0 : counted;
    }

    /** 渠道替身：微信证书属 BLOCKED，这里只脚本化"受理并回吐收银台参数"。 */
    private static final class StubGateway implements PaymentGatewayPort {

        private static final String VALID_SIGNATURE = "sig-it";

        private final List<String> calls = new ArrayList<>();

        @Override
        public boolean supports(PaymentChannel channel) {
            return true;
        }

        @Override
        public boolean verifySignature(ChannelCallback callback) {
            return VALID_SIGNATURE.equals(callback.signature());
        }

        @Override
        public CheckoutTicket createPayment(PaymentOrder order) {
            calls.add("create:" + order.orderId());
            return new CheckoutTicket(order.orderId().value(), order.expiresAt(),
                    Map.of("prepayId", "PREPAY-" + order.orderId().value()));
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
            throw new UnsupportedOperationException("本链路不触发退款查询");
        }

        @Override
        public RefundReceipt refundLatePayment(PaymentOrder order) {
            throw new UnsupportedOperationException("本链路不触发晚付退款");
        }

        @Override
        public StatementPage fetchStatement(PaymentChannel channel, String merchantId,
                                            java.time.LocalDate statementDate, String cursor) {
            throw new UnsupportedOperationException("本链路不触发账单拉取");
        }
    }
}
