package com.feige.v2.bootstrap.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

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

import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.money.JooqLedgerRepository;
import com.feige.v2.infrastructure.db.money.JooqRefundOrderRepository;
import com.feige.v2.infrastructure.db.money.JooqWalletRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.MoneyIdGenerator;
import com.feige.v2.money.config.MoneyPolicy;
import com.feige.v2.money.domain.ledger.AccountNature;
import com.feige.v2.money.domain.ledger.AccountSlot;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerDirection;
import com.feige.v2.money.domain.ledger.LedgerLeg;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.domain.wallet.WalletAccount;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * 资金竖切片在<b>真实 MySQL</b> 上的端到端验证（适配器组 C4 的收口证据）。
 *
 * <p>单测全部跑在 MockConnection 上，验证的是语句形状；唯一索引、行级 CAS、
 * DATETIME(6) 精度、并发下 0 行受影响的语义只有在真库上才算数。本用例打四条资金硬约束：
 * 账本追加 + 余额一致、business_event_id 重放恰好一次、钱包 CAS 并发扣减不超卖、退款单幂等。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MoneyLedgerVerticalSliceIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9901L;
    private static final byte[] CURSOR_SECRET = "money-it-cursor-secret-0123456789".getBytes();

    private JdbcTemplate jdbc;
    private JooqLedgerRepository ledger;
    private JooqWalletRepository wallets;
    private JooqRefundOrderRepository refunds;
    private LedgerApplicationService ledgerApp;
    private MoneyIdGenerator ids;

    @BeforeAll
    void wireAgainstRealDatabase() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("迁移（含 V15）必须真的执行过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        var dsl = DSL.using(dataSource, org.jooq.SQLDialect.MYSQL);
        TimeProvider time = TimeProvider.system();
        ledger = new JooqLedgerRepository(dsl, new CursorCodec(CURSOR_SECRET, Duration.ofMinutes(30)), time);
        wallets = new JooqWalletRepository(dsl, time);
        refunds = new JooqRefundOrderRepository(dsl);
        ids = new MoneyIdGenerator(time, new java.security.SecureRandom());
        ledgerApp = new LedgerApplicationService(ledger, wallets, ids, time, MoneyPolicy.defaults(),
                new JooqUnitOfWork(dsl));
    }

    @AfterAll
    void release() {
        // 容器由 Testcontainers 管理；这里只留出生命周期钩子，避免误用全局静态状态。
    }

    @Test
    @DisplayName("充值入账：分录落库、检查点余额与独立重算一致、钱包投影同账本推进")
    void postingKeepsBalancesConsistent() {
        Setup setup = openAccounts();
        Money amount = Money.ofCnyMinor(2500L);

        LedgerApplicationService.PostResult result = ledgerApp.post("it:topup:" + setup.walletId(),
                TENANT, topUpLegs(setup, amount), null);

        assertThat(result.appliedNow()).isTrue();
        // 1) 检查点余额 = 分录推进后的余额。
        assertThat(ledger.balancesOf(List.of(new AccountSlot(setup.walletId(), LedgerBalanceSlot.AVAILABLE)))
                .get(new AccountSlot(setup.walletId(), LedgerBalanceSlot.AVAILABLE)).balance())
                .isEqualTo(amount);
        // 2) 独立重算（对账侧真相）与检查点一致，余额链无断裂。
        LedgerAccount.DerivedBalances derived = ledgerApp.deriveBalances(setup.walletId());
        assertThat(derived.chainBroken()).as("余额链必须完整").isFalse();
        assertThat(derived.available()).isEqualTo(amount);
        // 3) 钱包投影同事务推进，不与账本"各算各的"。
        WalletAccount wallet = wallets.require(setup.walletId());
        assertThat(wallet.available()).isEqualTo(amount);
        assertThat(wallet.lastBusinessEventId()).isEqualTo("it:topup:" + setup.walletId());
    }

    @Test
    @DisplayName("同 business_event_id 重放：只落一组分录，余额与钱包投影不再变化")
    void replayedBusinessEventPostsExactlyOnce() {
        Setup setup = openAccounts();
        Money amount = Money.ofCnyMinor(1000L);
        String businessEventId = "it:replay:" + setup.walletId();

        LedgerApplicationService.PostResult first = ledgerApp.post(businessEventId, TENANT,
                topUpLegs(setup, amount), null);
        LedgerApplicationService.PostResult replay = ledgerApp.post(businessEventId, TENANT,
                topUpLegs(setup, amount), null);

        assertThat(first.appliedNow()).isTrue();
        assertThat(replay.replayed()).as("重放必须被识别为重放而不是新事实").isTrue();
        Integer rows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM money_ledger_entry WHERE business_event_id = ?", Integer.class,
                businessEventId);
        assertThat(rows).as("同一业务事实只落一组分录").isEqualTo(2);
        assertThat(wallets.require(setup.walletId()).available())
                .as("重放不得二次入账").isEqualTo(amount);
    }

    @Test
    @DisplayName("钱包 CAS 并发扣减：余额 1000 分 12 份各扣 100，恰好 10 成 2 不足，绝不超卖")
    void concurrentWalletDebitsNeverOversell() throws Exception {
        Setup setup = openAccounts();
        PublicId walletId = setup.walletId();
        wallets.open(walletId, TENANT, PublicId.random(), "CNY", Instant.now());
        seedWalletBalance(setup, walletId, Money.ofCnyMinor(1000L));

        int threads = 12;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger insufficient = new AtomicInteger();
        List<? extends java.util.concurrent.Future<?>> futures = IntStream.range(0, threads)
                .mapToObj(index -> pool.submit(() -> {
                    await(start);
                    // 有界重试：CAS 冲突重读最新余额重试；余额不足才是终局。
                    for (int attempt = 0; attempt < 50; attempt++) {
                        WalletAccount wallet = wallets.require(walletId);
                        try {
                            WalletAccount next = wallet.applyProjection(Money.ofCnyMinor(-100L),
                                    Money.ofCnyMinor(0L), "it:debit:" + index + ":" + attempt, Instant.now(),
                                    ErrorCode.LEDGER_INSUFFICIENT_BALANCE);
                            wallets.save(next, wallet.version());
                            succeeded.incrementAndGet();
                            return;
                        } catch (V2Exception ex) {
                            if (ex.errorCode() == ErrorCode.LEDGER_INSUFFICIENT_BALANCE) {
                                insufficient.incrementAndGet();
                                return;
                            }
                            if (ex.errorCode() != ErrorCode.OPTIMISTIC_LOCK_CONFLICT) {
                                throw ex;
                            }
                            // 版本冲突：重读重试，由行级 CAS 保证只有一个赢家。
                        }
                    }
                }))
                .toList();
        start.countDown();
        for (var future : futures) {
            future.get(30, TimeUnit.SECONDS);
        }
        pool.shutdownNow();

        assertThat(succeeded.get()).as("恰好扣满余额，一张不多").isEqualTo(10);
        assertThat(insufficient.get()).as("超出的两笔必须被余额不足挡下").isEqualTo(2);
        assertThat(wallets.require(walletId).available()).as("余额归零，绝不出现负数")
                .isEqualTo(Money.ofCnyMinor(0L));
    }

    @Test
    @DisplayName("退款单幂等：同一退款单重复受理撞唯一键，真库里只落一行")
    void refundInsertIsIdempotentByUniqueKey() {
        Setup setup = openAccounts();
        RefundOrder refund = RefundOrder.request(ids.next(), TENANT, PublicId.random(), setup.walletId(),
                PaymentChannel.WECHAT, "mch-it-1", Money.ofCnyMinor(300L), "trace-it", Instant.now());

        refunds.insert(refund);
        assertThatThrownBy(() -> refunds.insert(refund))
                .as("(business_event_id) 唯一键是同一退款单只受理一次的最终防线")
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        Integer rows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM refund_order WHERE id = ?", Integer.class,
                UuidBytes.toBytes(refund.refundId().uuid()));
        assertThat(rows).isEqualTo(1);
    }

    // ---------------------------------------------------------------- 工具

    private record Setup(PublicId walletId, PublicId cashId) {
    }

    private Setup openAccounts() {
        PublicId walletId = PublicId.random();
        PublicId cashId = PublicId.random();
        ledger.openAccount(LedgerAccount.open(walletId, TENANT, LedgerAccountType.USER_WALLET,
                PublicId.random(), "CNY"));
        ledger.openAccount(LedgerAccount.openPlatformAccount(cashId, TENANT, LedgerAccountType.USER_WALLET,
                AccountNature.ASSET, "CNY"));
        return new Setup(walletId, cashId);
    }

    private List<LedgerLeg> topUpLegs(Setup setup, Money amount) {
        return List.of(
                new LedgerLeg(setup.cashId(), LedgerDirection.DEBIT,
                        LedgerBalanceSlot.AVAILABLE, amount, LedgerSourceType.TOP_UP, setup.walletId(), null),
                new LedgerLeg(setup.walletId(), LedgerDirection.CREDIT,
                        LedgerBalanceSlot.AVAILABLE, amount, LedgerSourceType.TOP_UP, setup.walletId(), null));
    }

    /** 绕过用例直接给钱包注资（只在本 IT 的准备阶段使用）：走真实 post 通道保证投影一致。 */
    private void seedWalletBalance(Setup setup, PublicId walletId, Money amount) {
        ledgerApp.post("it:seed:" + walletId, TENANT, List.of(
                new LedgerLeg(setup.cashId(), LedgerDirection.DEBIT,
                        LedgerBalanceSlot.AVAILABLE, amount, LedgerSourceType.TOP_UP, walletId, null),
                new LedgerLeg(walletId, LedgerDirection.CREDIT,
                        LedgerBalanceSlot.AVAILABLE, amount, LedgerSourceType.TOP_UP, walletId, null)), null);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
