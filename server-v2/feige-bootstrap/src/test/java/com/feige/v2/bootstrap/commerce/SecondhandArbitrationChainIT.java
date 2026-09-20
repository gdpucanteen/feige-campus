package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.time.Duration;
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
import com.feige.v2.infrastructure.db.commerce.JooqCommerceNotifier;
import com.feige.v2.infrastructure.db.commerce.JooqIdempotentCommandRepository;
import com.feige.v2.infrastructure.db.commerce.JooqOrderNumberAllocator;
import com.feige.v2.infrastructure.db.commerce.JooqPaymentQuery;
import com.feige.v2.infrastructure.db.commerce.JooqReservationRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSettlementCommandQueue;
import com.feige.v2.infrastructure.db.commerce.JooqStateMoveAudit;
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
    private static PaymentApplicationService moneyPayments;
    private static SettlementApplicationService moneySettlements;
    private static JooqLedgerRepository ledgerStore;
    private static MoneyIdGenerator ids;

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
        var dsl = DSL.using(jooqConfiguration);
        TimeProvider time = TimeProvider.system();
        var cipher = new AesGcmCipher(CIPHER_KEY);
        var unitOfWork = new JooqUnitOfWork(dsl);
        var cursors = new com.feige.v2.kernel.pagination.CursorCodec(CURSOR_SECRET, Duration.ofMinutes(30));
        ids = new MoneyIdGenerator(time, new SecureRandom());

        // money 侧：支付单 + 结算 + 账本（真实出账的唯一执行者）。
        ledgerStore = new JooqLedgerRepository(dsl, cursors, time);
        var wallets = new JooqWalletRepository(dsl, time);
        LedgerApplicationService ledger = new LedgerApplicationService(ledgerStore, wallets, ids, time,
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
                ledger, new StubGateway(), events,
                new com.feige.v2.infrastructure.db.money.JooqMoneyDurableJobRepository(dsl, time),
                new com.feige.v2.infrastructure.db.money.JooqMoneyAuditTrail(dsl, cipher),
                MoneyPolicy.defaults(), MerchantRouting.forWechatFamily(Map.of(MERCHANT, TENANT,
                        "156009502", 9502L), Map.of(TENANT, MERCHANT, 9502L, "156009502")),
                unitOfWork, time, ids);
        moneySettlements = new SettlementApplicationService(new JooqSettlementRepository(dsl, cursors, time),
                ledger, events, new com.feige.v2.infrastructure.db.money.JooqMoneyAuditTrail(dsl, cipher),
                unitOfWork, time, ids);

        // commerce 侧：与生产同构的 PortBundle 装配（照 CommercePlaceOrderAtomicityIT）。
        var configuration = CommerceConfiguration.productionDefaults(PublicId.random());
        trades = configuration.compose(new CommerceConfiguration.PortBundle(
                new JooqSecondhandOrderRepository(dsl, cipher),
                new JooqSecondhandListingRepository(dsl, cipher),
                new com.feige.v2.infrastructure.db.commerce.JooqErrandOrderRepository(dsl),
                new JooqReservationRepository(dsl, time, Duration.ofMinutes(15)),
                new JooqSettlementCommandQueue(dsl, time),
                new JooqPaymentQuery(dsl),
                new com.feige.v2.infrastructure.db.commerce.JooqRiderEligibility(dsl, time, 10_000, 5),
                new com.feige.v2.infrastructure.db.commerce.JooqRiderProfileRepository(dsl),
                new com.feige.v2.infrastructure.db.commerce.JooqRiderDocumentRepository(dsl),
                new JooqCommerceNotifier(dsl, cipher),
                new JooqIdempotentCommandRepository(dsl),
                commerceEvents,
                new JooqStateMoveAudit(dsl),
                new JooqOrderNumberAllocator(dsl, time),
                time), unitOfWork).trades();
    }

    @Test
    @DisplayName("全链闭环：渠道支付入担保 → 发货 → 仲裁(举证/裁决/退货/执行) → 终态唯一 → 队列命令真实出账")
    void arbitrationRefundFullChainOnRealDatabase() {
        long tenant = TENANT;
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId listingId = PublicId.random();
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

        // ① 二手下单（种库存行承接预占条件更新）。
        jdbc.update("INSERT INTO secondhand_listing_stock (listing_id, tenant_id, available, version, updated_at) "
                + "VALUES (UNHEX(REPLACE(?, '-', '')), ?, 5, 1, NOW(6))", listingId.value(), tenant);
        SecondhandOrder placed = trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(
                        tenant, listingId, seller, buyer, "九成新材料", PRICE, 1, "trace-chain"),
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
                "SF", "SF-CHAIN-1", null, "t"), sellerActor);
        assertThat(shipped.orderState()).isEqualTo(TradeOrderState.SHIPPED);

        SecondhandOrder filed = trades.fileArbitration(new TradeApplicationService.FileArbitration(tenant,
                shipped.orderId(), seller, "卖家描述不符，要求全额退款", "t"), buyerActor);
        PublicId caseId = filed.arbitrations().get(0).caseId();
        trades.submitArbitrationEvidence(new TradeApplicationService.SubmitArbitrationEvidence(tenant,
                filed.orderId(), caseId, "oss://evidence/1.jpg", "实物照片", "t"), buyerActor);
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
    @DisplayName("管理员强制完成（带审批引用）→ 放款结算：超时单安全出账，佣金留存担保户")
    void adminForceCompleteReleasesEscrowWithCommission() {
        long tenant = 9502L;
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId listingId = PublicId.random();
        ActiveTenant buyerActor = actor(buyer, ActorRole.STUDENT, tenant);
        ActiveTenant sellerActor = actor(seller, ActorRole.STUDENT, tenant);
        ActiveTenant adminActor = actor(PublicId.random(), ActorRole.SCHOOL_ADMIN, tenant);
        LedgerAccount buyerWallet = openWallet(tenant, buyer);
        LedgerAccount sellerWallet = openWallet(tenant, seller);
        LedgerAccount escrow = openPlatformEscrow(tenant);
        openPlatformCash(tenant);

        jdbc.update("INSERT INTO secondhand_listing_stock (listing_id, tenant_id, available, version, updated_at) "
                + "VALUES (UNHEX(REPLACE(?, '-', '')), ?, 5, 1, NOW(6))", listingId.value(), tenant);
        SecondhandOrder placed = trades.placeOrder(new TradeApplicationService.PlaceSecondhandOrder(
                        tenant, listingId, seller, buyer, "强制完成商品", PRICE, 1, "trace-force"),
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
                null, "t"), sellerActor);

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
                tenant, placed.orderId(), release.command().businessEventId(), true, "结算回执", "t"));
        assertThat(settled.settlementState().name()).isEqualTo("SETTLED");
    }

    // ------------------------------------------------------------------ 夹具

    private ActiveTenant actor(PublicId actorId, ActorRole role) {
        return actor(actorId, role, TENANT);
    }

    private ActiveTenant actor(PublicId actorId, ActorRole role, long tenant) {
        return new ActiveTenant(actorId, tenant, tenant, role, 1L, Set.of());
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
