package com.feige.v2.money.support;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.MoneyIdGenerator;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.ReconciliationApplicationService;
import com.feige.v2.money.application.RefundApplicationService;
import com.feige.v2.money.application.SettlementApplicationService;
import com.feige.v2.money.application.StatementApplicationService;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.config.MerchantRouting;
import com.feige.v2.money.config.MoneyPolicy;
import com.feige.v2.money.domain.ledger.AccountNature;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.wallet.WalletAccount;
import com.feige.v2.money.port.PaymentGatewayPort;

/**
 * 资金上下文测试台：装配全部用例服务 + 内存端口，并提供开户/支付等常用编排。
 *
 * <p>时间来自可推进的 {@link TimeProvider.MutableTimeProvider}，因此过期关单、分录时间戳都是
 * 确定的，不依赖挂钟；渠道调用次数由 {@link FakePaymentGateway} 计数，用于断言"不重复外呼"。
 */
public final class MoneyWorld {

    public static final long TENANT = 71L;
    public static final long OTHER_TENANT = 72L;
    public static final String MERCHANT = "MCH-FEIGE-71";
    public static final Instant START = Instant.parse("2026-03-01T00:00:00Z");

    public final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(START);
    public final MoneyIdGenerator ids = new MoneyIdGenerator(time, new SecureRandom());
    public final MoneyPolicy policy;

    /** 只有 {@link #TENANT} 登记了收单商户号：未登记的租户（如 {@link #OTHER_TENANT}）解析必须 503。 */
    public final MerchantRouting merchantRouting = MerchantRouting.forWechatFamily(
            Map.of(MERCHANT, TENANT), Map.of(TENANT, MERCHANT));

    /**
     * 测试台事务语义：<b>全量串行化</b>（同一时刻只允许一个事务在跑）。
     *
     * <p>不能再用 Passthrough：并发的资金用例（{@code ConcurrentRefundTest}）在 Passthrough 下
     * 会读到彼此未提交的中间态——比如"REQUESTED 尚未 SETTLED"的在途结算单——于是两个线程都走
     * 分录投递，而输家的分录在生产上本应随事务回滚（READ COMMITTED 看不到未提交行 + 行锁 +
     * 唯一键仲裁）。真回滚语义仍由真库证（MoneyTransactionAtomicityIT）；本替身消除的是
     * "读到他人在途态"的假象，兑现内存端口"等价于数据库行锁语义"的承诺。
     * 实测：全量单测负载下 Passthrough 偶发翻红"恰好一次真实资金移动"（VC-154 先红）。
     */
    public final UnitOfWork unitOfWork = serializingUnitOfWork();

    private static UnitOfWork serializingUnitOfWork() {
        java.util.concurrent.locks.ReentrantLock tx = new java.util.concurrent.locks.ReentrantLock();
        return new UnitOfWork() {
            @Override
            public <T> T inTransaction(java.util.function.Supplier<T> action) {
                tx.lock();
                try {
                    return action.get();
                } finally {
                    tx.unlock();
                }
            }
        };
    }

    public final InMemoryPorts.Ledger ledgerStore = new InMemoryPorts.Ledger();
    public final InMemoryPorts.Wallets walletStore = new InMemoryPorts.Wallets();
    public final InMemoryPorts.PaymentOrders orderStore = new InMemoryPorts.PaymentOrders();
    public final InMemoryPorts.Refunds refundStore = new InMemoryPorts.Refunds();
    public final InMemoryPorts.Settlements settlementStore = new InMemoryPorts.Settlements();
    public final InMemoryPorts.Inboxes inboxStore = new InMemoryPorts.Inboxes();
    public final InMemoryPorts.Cases caseStore = new InMemoryPorts.Cases();
    public final InMemoryPorts.Idempotency idempotencyStore = new InMemoryPorts.Idempotency();
    public final InMemoryPorts.Events events = new InMemoryPorts.Events();
    public final InMemoryPorts.Jobs jobs = new InMemoryPorts.Jobs();
    public final InMemoryPorts.Audit auditTrail = new InMemoryPorts.Audit();
    public final InMemoryPorts.Books books = new InMemoryPorts.Books();
    public final InMemoryPorts.Statements statementsStore = new InMemoryPorts.Statements();
    public final FakePaymentGateway gateway = new FakePaymentGateway();

    public final LedgerApplicationService ledger;
    public final PaymentApplicationService payments;
    public final RefundApplicationService refunds;
    public final SettlementApplicationService settlements;
    public final WalletApplicationService wallet;
    public final ReconciliationApplicationService reconciliation;
    public final StatementApplicationService statements;

    private final Map<Long, Map<LedgerAccountType, LedgerAccount>> platformAccounts = new LinkedHashMap<>();
    private final Map<String, LedgerAccount> userAccounts = new LinkedHashMap<>();
    private final AtomicLong sequence = new AtomicLong();

    public MoneyWorld() {
        this(MoneyPolicy.defaults());
    }

    public MoneyWorld(MoneyPolicy configuredPolicy) {
        this.policy = Objects.requireNonNull(configuredPolicy, "configuredPolicy");
        // 内存端口没有事务可言，因此退化实现；"多步写要么全成要么全无"只能在真库上证明，
        // 见 MoneyTransactionAtomicityIT。这里用 passthrough 不会让任何断言变得虚绿：
        // 它不吞异常也不改语义，只是没有回滚能力。
        this.ledger = new LedgerApplicationService(ledgerStore, walletStore, ids, time, configuredPolicy, unitOfWork);
        this.settlements = new SettlementApplicationService(settlementStore, ledger, events, auditTrail, unitOfWork,
                time, ids);
        this.payments = new PaymentApplicationService(orderStore, inboxStore, caseStore, idempotencyStore, ledger,
                gateway, events, jobs, auditTrail, configuredPolicy, merchantRouting, unitOfWork, time, ids);
        this.refunds = new RefundApplicationService(orderStore, refundStore, caseStore, idempotencyStore, ledger,
                gateway, events, jobs, auditTrail, configuredPolicy, unitOfWork, time, ids);
        this.wallet = new WalletApplicationService(ledger, ledgerStore, walletStore, settlementStore, settlements,
                idempotencyStore, events, auditTrail, unitOfWork, time, ids, jobs, caseStore);
        this.reconciliation = new ReconciliationApplicationService(orderStore, refundStore, settlementStore,
                walletStore, ledger, caseStore, books, events, auditTrail, unitOfWork, time, ids);
        this.statements = new StatementApplicationService(gateway, statementsStore, orderStore, jobs, auditTrail,
                configuredPolicy, unitOfWork, time, ids);
        provisionTenant(TENANT);
    }

    /** 平台侧科目 + 额度池开户（真实项目由租户初始化脚本完成，见 Task 3 / Task 6）。 */
    public void provisionTenant(long tenantId) {
        if (platformAccounts.containsKey(tenantId)) {
            return;
        }
        Map<LedgerAccountType, LedgerAccount> accounts = new EnumMap<>(LedgerAccountType.class);
        accounts.put(LedgerAccountType.USER_WALLET,
                openPlatform(tenantId, LedgerAccountType.USER_WALLET, AccountNature.ASSET, Money.CNY));
        accounts.put(LedgerAccountType.PLATFORM_ESCROW,
                openPlatform(tenantId, LedgerAccountType.PLATFORM_ESCROW, AccountNature.LIABILITY, Money.CNY));
        accounts.put(LedgerAccountType.PLATFORM_REVENUE,
                openPlatform(tenantId, LedgerAccountType.PLATFORM_REVENUE, AccountNature.REVENUE, Money.CNY));
        accounts.put(LedgerAccountType.VIP_LIABILITY,
                openPlatform(tenantId, LedgerAccountType.VIP_LIABILITY, AccountNature.LIABILITY, Money.CNY));
        accounts.put(LedgerAccountType.REFUND_SUSPENSE,
                openPlatform(tenantId, LedgerAccountType.REFUND_SUSPENSE, AccountNature.LIABILITY, Money.CNY));
        accounts.put(LedgerAccountType.AI_TOKEN,
                openPlatform(tenantId, LedgerAccountType.AI_TOKEN, AccountNature.LIABILITY, "TOK"));
        accounts.put(LedgerAccountType.SCORE,
                openPlatform(tenantId, LedgerAccountType.SCORE, AccountNature.LIABILITY, "PTS"));
        platformAccounts.put(tenantId, accounts);
    }

    private LedgerAccount openPlatform(long tenantId, LedgerAccountType type, AccountNature nature, String currency) {
        return ledgerStore.openAccount(
                LedgerAccount.openPlatformAccount(ids.next(), tenantId, type, nature, currency));
    }

    public LedgerAccount platformAccount(long tenantId, LedgerAccountType type, AccountNature nature) {
        provisionTenant(tenantId);
        return platformAccounts.get(tenantId).values().stream()
                .filter(account -> account.type() == type && account.nature() == nature)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("租户 " + tenantId + " 未开通 " + type + "/" + nature));
    }

    /** 用户侧科目开户（钱包、AI 额度、积分）。 */
    public LedgerAccount openAccount(long tenantId, LedgerAccountType type, AccountNature nature, PublicId ownerId,
                                     String currency) {
        String key = tenantId + ":" + type + ":" + nature + ":" + ownerId + ":" + currency;
        LedgerAccount existing = userAccounts.get(key);
        if (existing != null) {
            return existing;
        }
        LedgerAccount created = ledgerStore.openAccount(
                new LedgerAccount(ids.next(), tenantId, type, nature, ownerId, currency, false, 0L));
        if (created.projectsToWallet()) {
            walletStore.open(created.accountId(), tenantId, ownerId, currency, time.now());
        }
        userAccounts.put(key, created);
        return created;
    }

    public LedgerAccount userWallet(long tenantId, PublicId ownerId) {
        return openAccount(tenantId, LedgerAccountType.USER_WALLET, AccountNature.LIABILITY, ownerId, Money.CNY);
    }

    public LedgerAccount escrow(long tenantId) {
        return platformAccount(tenantId, LedgerAccountType.PLATFORM_ESCROW, AccountNature.LIABILITY);
    }

    public LedgerAccount refundSuspense(long tenantId) {
        return platformAccount(tenantId, LedgerAccountType.REFUND_SUSPENSE, AccountNature.LIABILITY);
    }

    public LedgerAccount cash(long tenantId) {
        return platformAccount(tenantId, LedgerAccountType.USER_WALLET, AccountNature.ASSET);
    }

    public LedgerAccount revenue(long tenantId) {
        return platformAccount(tenantId, LedgerAccountType.PLATFORM_REVENUE, AccountNature.REVENUE);
    }

    /** 完整走一遍充值到账：创建订单 -> worker 调渠道 -> 回调确认收款。 */
    public PaymentOrder paidTopUp(PublicId userId, PublicId walletAccountId, long cents) {
        PaymentOrder order = topUpOrder(userId, walletAccountId, cents);
        payments.invokeChannelCreate(order.orderId());
        confirmPaid(order);
        return payments.requireOrder(order.orderId());
    }

    public PaymentOrder topUpOrder(PublicId userId, PublicId walletAccountId, long cents) {
        return createOrder(userId, walletAccountId, walletAccountId, cents);
    }

    /** 交易型支付：资金进入平台担保户，等待结算放款。 */
    public PaymentOrder escrowOrder(PublicId userId, PublicId walletAccountId, long cents) {
        return createOrder(userId, walletAccountId, escrow(TENANT).accountId(), cents);
    }

    public PaymentOrder createOrder(PublicId userId, PublicId walletAccountId, PublicId payeeAccountId, long cents) {
        return createOrder(TENANT, userId, walletAccountId, payeeAccountId, cents);
    }

    /**
     * 带租户形参的版本：跨校隔离的用例必须能"在另一所学校造一单"，
     * 否则干扰数据只能靠绕过领域写进假仓储——那样测的就是假仓储而不是谓词。
     */
    public PaymentOrder createOrder(long tenantId, PublicId userId, PublicId walletAccountId,
                                    PublicId payeeAccountId, long cents) {
        PaymentApplicationService.CreatePaymentResult created = payments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(tenantId, userId, walletAccountId, payeeAccountId,
                        MERCHANT, PaymentChannel.WECHAT, cny(cents), "WALLET_TOP_UP", null, nextKey("pay"),
                        null));
        return payments.requireOrder(created.paymentOrderId());
    }

    /** 模拟一次合法回调（签名有效、商户号与金额一致）；订单以仓储中的最新版本为准。 */
    public PaymentApplicationService.CallbackResult confirmPaid(PaymentOrder order) {
        PaymentOrder latest = payments.requireOrder(order.orderId());
        return payments.handleCallback(callback(latest, channelTxOf(latest),
                PaymentGatewayPort.ChannelPayOutcome.PAID, latest.amount(), MERCHANT, true));
    }

    public String channelTxOf(PaymentOrder order) {
        return order.channelTransactionId() == null
                ? "CH-TX-UNAUTH-" + order.orderId()
                : order.channelTransactionId();
    }

    public PaymentGatewayPort.ChannelCallback callback(PaymentOrder order, String channelTransactionId,
                                                       PaymentGatewayPort.ChannelPayOutcome outcome, Money amount,
                                                       String merchantId, boolean validSignature) {
        return new PaymentGatewayPort.ChannelCallback(order.tenantId(), order.orderId(), order.channel(),
                channelTransactionId, merchantId, amount, outcome, time.now(), "notify-" + channelTransactionId,
                "digest-" + channelTransactionId + '-' + outcome, "raw-" + channelTransactionId,
                validSignature ? FakePaymentGateway.VALID_SIGNATURE : "sig-forged");
    }

    public SettlementCommand settlement(SettlementCommand.SettlementKind kind, PublicId orderId, PublicId payer,
                                        PublicId payee, Money amount, String businessEventId) {
        return new SettlementCommand(businessEventId, kind, orderId, "test_aggregate", TENANT, payer, payee, amount,
                time.now(), "trace-" + orderId);
    }

    /** 测试用幂等键：每次调用唯一，避免"不同业务事实共用一键"造成误判。 */
    public IdempotencyKey nextKey(String purpose) {
        return key(purpose + "-" + sequence.incrementAndGet());
    }

    public IdempotencyKey key(String seed) {
        String normalized = seed.replaceAll("[^A-Za-z0-9_-]", "-");
        String padded = normalized.length() >= 8 ? normalized : normalized + "-00000000";
        return IdempotencyKey.of(padded.length() > 64 ? padded.substring(0, 64) : padded);
    }

    public static Money cny(long cents) {
        return Money.ofCnyMinor(cents);
    }

    public static Money unit(long amount, String currency) {
        return Money.ofMinor(amount, currency);
    }

    public Money available(PublicId accountId) {
        return walletStore.find(accountId).map(WalletAccount::available)
                .orElseGet(() -> Money.ofMinor(0L, ledgerStore.requireAccount(accountId).currency()));
    }

    public Money frozen(PublicId accountId) {
        return walletStore.find(accountId).map(WalletAccount::frozen)
                .orElseGet(() -> Money.ofMinor(0L, ledgerStore.requireAccount(accountId).currency()));
    }

    public Money ledgerBalance(PublicId accountId, LedgerBalanceSlot slot) {
        return ledgerStore.balance(accountId, slot);
    }

    public LedgerAccount.DerivedBalances derived(PublicId accountId) {
        return ledger.deriveBalances(accountId);
    }

    public Duration ttl() {
        return policy.paymentOrderTtl();
    }

    public int eventCount(EventKind kind) {
        return events.countOf(kind);
    }
}
