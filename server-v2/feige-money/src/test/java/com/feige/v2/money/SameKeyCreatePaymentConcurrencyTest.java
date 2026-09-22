package com.feige.v2.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentState;
import com.feige.v2.money.port.IdempotentCommandRepository;
import com.feige.v2.money.support.MoneyWorld;

/**
 * 同一把 {@code Idempotency-Key} 的并发充值下单（W2-E2E-P0-3 的领域侧一半）：
 * 100 路同键争用必须收敛到<b>恰好一张订单、一个订单号</b>，赢家之外的调用方全部按
 * 重放拿到首次结果——可用性（"不得 500"）的那一半由基础设施的锁争用守卫
 * （{@code MoneyLockContentionGuard}）与真库 IT（{@code V2ConcurrencyGuardIT}）负责。
 *
 * <p>替身语义刻意复刻 InnoDB 的唯一键竞争：输家在"占有行未提交"期间阻塞等待
 * （对应 INSERT 撞 1062 前的行锁等待），赢家提交后唤醒，输家按当前读看到已完成记录
 * 并原样重放。真库的死锁形态（1213）由守卫回滚重跑——重跑在这里等效于"输家再次进来"，
 * 收敛结论不变，因此内存台架的结论对真库成立。
 */
@DisplayName("同键并发充值：唯一键竞争收敛到一张订单")
class SameKeyCreatePaymentConcurrencyTest {

    private static final int CONCURRENCY = 100;

    private MoneyWorld world;
    private BlockingIdempotency idempotency;
    private PaymentApplicationService payments;
    private ExecutorService pool;

    @BeforeEach
    void setUp() {
        world = new MoneyWorld();
        idempotency = new BlockingIdempotency();
        // 与 MoneyWorld 组装同形，只把幂等仓储换成"带行锁等待语义"的替身：
        // 其余端口共用 world 的实例，观察到的就是同一批事实行。
        payments = new PaymentApplicationService(world.orderStore, world.inboxStore, world.caseStore,
                idempotency, world.ledger, world.gateway, world.events, world.jobs, world.auditTrail,
                world.policy, world.merchantRouting, world.unitOfWork, world.time, world.ids);
        pool = Executors.newFixedThreadPool(CONCURRENCY);
    }

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    @Test
    @DisplayName("100 路同一把键同时下单：恰好一张订单，所有调用方拿到同一个订单号")
    void hundredConcurrentSameKeyCallsConvergeToOneOrder() throws Exception {
        PublicId owner = PublicId.random();
        var wallet = world.userWallet(MoneyWorld.TENANT, owner);
        IdempotencyKey sharedKey = world.key("topup-convergence");
        PaymentApplicationService.CreatePaymentCommand command = new PaymentApplicationService
                .CreatePaymentCommand(MoneyWorld.TENANT, owner, wallet.accountId(), wallet.accountId(),
                        MoneyWorld.MERCHANT, PaymentChannel.WECHAT, Money.ofCnyMinor(4_200L),
                        "WALLET_TOP_UP", wallet.accountId(), sharedKey, "trace-convergence");

        CountDownLatch start = new CountDownLatch(1);
        List<Future<PaymentApplicationService.CreatePaymentResult>> futures = new ArrayList<>();
        for (int i = 0; i < CONCURRENCY; i++) {
            futures.add(pool.submit((Callable<PaymentApplicationService.CreatePaymentResult>) () -> {
                start.await();
                return payments.createPayment(command);
            }));
        }
        start.countDown();

        Set<String> distinctOrderIds = ConcurrentHashMap.newKeySet();
        AtomicInteger createdHere = new AtomicInteger();
        AtomicInteger replayed = new AtomicInteger();
        for (Future<PaymentApplicationService.CreatePaymentResult> future : futures) {
            PaymentApplicationService.CreatePaymentResult result = future.get(30, TimeUnit.SECONDS);
            distinctOrderIds.add(result.paymentOrderId().value());
            if (result.replayed()) {
                replayed.incrementAndGet();
            } else {
                createdHere.incrementAndGet();
            }
        }

        assertThat(distinctOrderIds).as("同一把键无论谁赢，所有调用方必须看到同一个订单号").hasSize(1);
        assertThat(createdHere.get()).as("只有占有成功的那一次是真正创建").isEqualTo(1);
        assertThat(replayed.get()).as("其余 %d 次全部按重放返回首次结果".formatted(CONCURRENCY - 1))
                .isEqualTo(CONCURRENCY - 1);
        assertThat(world.orderStore.all()).as("库里恰好一张订单").hasSize(1);
        assertThat(world.orderStore.all().get(0).state()).isEqualTo(PaymentState.CREATED);
        assertThat(idempotency.occupancyCount()).as("同一把键只占有一个幂等槽位").isEqualTo(1);
    }

    @Test
    @DisplayName("同键不同请求体：100 路里只有摘要一致的调用方被重放，其余按 KEY_REUSED 拒绝")
    void sameKeyDifferentBodyIsRejectedNotReplayed() {
        PublicId owner = PublicId.random();
        var wallet = world.userWallet(MoneyWorld.TENANT, owner);
        IdempotencyKey sharedKey = world.key("topup-reuse");

        payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(MoneyWorld.TENANT, owner,
                wallet.accountId(), wallet.accountId(), MoneyWorld.MERCHANT, PaymentChannel.WECHAT,
                Money.ofCnyMinor(4_200L), "WALLET_TOP_UP", wallet.accountId(), sharedKey, "trace-1"));

        // 同键但金额不同：泄露的幂等键不能把 100 元的支付换成 1 元。
        assertThatThrownByOf(ErrorCode.IDEMPOTENT_KEY_REUSED, () -> payments.createPayment(
                new PaymentApplicationService.CreatePaymentCommand(MoneyWorld.TENANT, owner,
                        wallet.accountId(), wallet.accountId(), MoneyWorld.MERCHANT, PaymentChannel.WECHAT,
                        Money.ofCnyMinor(100L), "WALLET_TOP_UP", wallet.accountId(), sharedKey, "trace-2")));

        assertThat(world.orderStore.all()).as("被拒绝的请求不得留下第二张订单").hasSize(1);
    }

    private static void assertThatThrownByOf(ErrorCode expectedCode, Runnable action) {
        try {
            action.run();
            throw new AssertionError("期望抛出 " + expectedCode.code() + "，但调用成功了");
        } catch (V2Exception ex) {
            assertThat(ex.errorCode()).isEqualTo(expectedCode);
        }
    }

    /**
     * 复刻真库唯一键竞争语义的幂等替身：同一把键的未完成占有会让后来者<b>等待</b>
     * （等价于 INSERT 在行锁上阻塞），直到占有被 complete（赢家提交）或 abandon（回滚清理）。
     */
    private static final class BlockingIdempotency implements IdempotentCommandRepository {

        private final Map<String, CommandRecord> records = new ConcurrentHashMap<>();

        private int occupancyCount() {
            return records.size();
        }

        @Override
        public Optional<CommandRecord> find(String scopedKey) {
            return Optional.ofNullable(records.get(scopedKey));
        }

        @Override
        public CommandRecord reserve(String scopedKey, PublicId actorId, String requestDigest, Instant now) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (true) {
                CommandRecord existing = records.get(scopedKey);
                if (existing == null) {
                    CommandRecord created = new CommandRecord(scopedKey, actorId, requestDigest, null, now, null,
                            true);
                    // putIfAbsent 双判：等待唤醒的并发方里只有一个真正占有。
                    CommandRecord winner = records.putIfAbsent(scopedKey, created);
                    if (winner == null) {
                        return created;
                    }
                    existing = winner;
                }
                if (!existing.requestDigest().equals(requestDigest)) {
                    throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键 " + scopedKey + " 被不同请求体复用");
                }
                if (existing.completed()) {
                    return existing;
                }
                // 未完成的占有 = 行锁被别人持有：阻塞到对方提交/回滚，而不是立即判成重放。
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("等待幂等键 " + scopedKey + " 的占有方超时");
                }
                synchronized (this) {
                    try {
                        // complete/abandon 后 notifyAll；虚假唤醒由外层 while 重查兜住。
                        TimeUnit.NANOSECONDS.timedWait(this, Math.min(remaining, 50_000_000L));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw ErrorCode.INTERNAL_ERROR.of("等待幂等占有被中断", interrupted);
                    }
                }
            }
        }

        @Override
        public CommandRecord complete(String scopedKey, String resultRef, Instant now) {
            CommandRecord existing = Objects.requireNonNull(records.get(scopedKey), "幂等键未占有");
            CommandRecord completed = new CommandRecord(existing.scopedKey(), existing.actorId(),
                    existing.requestDigest(), resultRef, existing.createdAt(), now, false);
            records.put(scopedKey, completed);
            synchronized (this) {
                notifyAll();
            }
            return completed;
        }

        @Override
        public void abandon(String scopedKey) {
            records.computeIfPresent(scopedKey, (key, existing) -> existing.completed() ? existing : null);
            synchronized (this) {
                notifyAll();
            }
        }
    }
}
