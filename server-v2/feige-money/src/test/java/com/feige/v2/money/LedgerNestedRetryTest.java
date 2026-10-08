package com.feige.v2.money;

import static com.feige.v2.money.support.MoneyWorld.TENANT;
import static com.feige.v2.money.support.MoneyWorld.cny;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.RefundApplicationService;
import com.feige.v2.money.domain.ledger.LedgerEntry;
import com.feige.v2.money.domain.ledger.LedgerLeg;
import com.feige.v2.money.domain.ledger.LedgerPosting;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.port.LedgerRepository;
import com.feige.v2.money.support.MoneyWorld;

/**
 * 账本落账的重试纪律（D-B15-001）：重试只发生在最外层事务边界。
 *
 * <p>旧实现的 {@code post} 自带重试循环，被用例套用例（如收款确认内落账）调用时，
 * 循环整个跑在外层事务里：第一次尝试撞检查点冲突后，半笔分录没有回滚，第二次尝试
 * 撞上自己刚插的唯一键被误判成"重放"、跳过检查点 CAS——返回"成功"但余额没推进。
 * 修复后：嵌套调用单次尝试、冲突上抛；只有最外层调用才有就地重试。
 */
@DisplayName("账本落账的嵌套重试纪律")
class LedgerNestedRetryTest {

    private final PublicId buyer = PublicId.random();
    private final PublicId operator = PublicId.random();

    @Test
    @DisplayName("最外层调用：检查点冲突就地有界重试，第二次尝试成功")
    void outermostCallRetriesInPlace() {
        MoneyWorld world = new MoneyWorld();
        DepthAwareUnitOfWork uow = new DepthAwareUnitOfWork();
        FlakyLedger flaky = new FlakyLedger(world.ledgerStore, 1);
        LedgerApplicationService ledger = new LedgerApplicationService(
                flaky.proxy(), world.walletStore, world.ids, world.time, world.policy, uow);
        List<LedgerLeg> legs = reserveReversalLegs(world);

        LedgerApplicationService.PostResult result = ledger.post("outermost-reversal", TENANT, legs, operator);

        assertThat(result.replayed()).as("重试后的第二次尝试应真实落账").isFalse();
        assertThat(flaky.attempts.get()).as("冲突一次后重试，共两次尝试").isEqualTo(2);
    }

    @Test
    @DisplayName("嵌套调用：不做就地重试，检查点冲突原样上抛（旧行为会重试并伪装成功）")
    void nestedCallPropagatesConflictInsteadOfRetrying() {
        MoneyWorld world = new MoneyWorld();
        DepthAwareUnitOfWork uow = new DepthAwareUnitOfWork();
        FlakyLedger flaky = new FlakyLedger(world.ledgerStore, 1);
        LedgerApplicationService ledger = new LedgerApplicationService(
                flaky.proxy(), world.walletStore, world.ids, world.time, world.policy, uow);
        List<LedgerLeg> legs = reserveReversalLegs(world);

        // 旧实现在这里会吞掉冲突就地重试，第二次尝试命中第一次的半笔分录被误判成
        // 重放、replayed=true"成功"返回——正是账实分离的来源。
        assertThatThrownBy(() -> uow.inTransaction(() -> ledger.post("nested-reversal", TENANT, legs, operator)))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT));

        assertThat(flaky.attempts.get()).as("嵌套时只允许一次尝试，绝不在外层事务里重试").isEqualTo(1);
    }

    /** 用真实资金流造一组合法分录腿：退款受理的待退分录的红冲腿。 */
    private List<LedgerLeg> reserveReversalLegs(MoneyWorld world) {
        world.userWallet(TENANT, buyer);
        PaymentOrder order = world.paidTopUp(buyer, world.userWallet(TENANT, buyer).accountId(), 1_000);
        world.refunds.initiateRefund(new RefundApplicationService.InitiateRefundCommand(
                TENANT, order.orderId(), operator, order.payeeAccountId(), cny(600), "造腿用退款",
                world.nextKey("refund-legs"), null));
        RefundOrder refund = world.refundStore.findByPaymentOrder(order.orderId()).get(0);
        String reserveEvent = refund.reserveBusinessEventId();
        List<LedgerEntry> entries = world.ledgerStore.findByBusinessEvent(reserveEvent);
        assertThat(entries).as("待退分录必须已真实落账").isNotEmpty();
        return LedgerPosting.ofStored(reserveEvent, entries).reversalLegs();
    }

    /** 与 {@code JooqUnitOfWork} 同款的深度语义，用于在本测试里扮演"有真实边界的实现"。 */
    private static final class DepthAwareUnitOfWork implements UnitOfWork {

        private final ThreadLocal<Integer> depth = ThreadLocal.withInitial(() -> 0);

        @Override
        public boolean inTransaction() {
            return depth.get() > 0;
        }

        @Override
        public <T> T inTransaction(Supplier<T> action) {
            if (depth.get() > 0) {
                return action.get();
            }
            depth.set(1);
            try {
                return action.get();
            } finally {
                depth.remove();
            }
        }
    }

    /** 在 {@code append} 上注入指定次数的检查点冲突，其余调用全部透传内存账本。 */
    private static final class FlakyLedger {

        private final LedgerRepository delegate;
        private final AtomicInteger remainingConflicts;
        private final AtomicInteger attempts = new AtomicInteger();

        FlakyLedger(LedgerRepository delegate, int conflicts) {
            this.delegate = delegate;
            this.remainingConflicts = new AtomicInteger(conflicts);
        }

        LedgerRepository proxy() {
            return (LedgerRepository) Proxy.newProxyInstance(LedgerRepository.class.getClassLoader(),
                    new Class<?>[]{LedgerRepository.class}, (proxy, method, args) -> {
                        if ("append".equals(method.getName())) {
                            attempts.incrementAndGet();
                            if (remainingConflicts.getAndDecrement() > 0) {
                                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("检查点版本冲突（测试注入）");
                            }
                        }
                        try {
                            return method.invoke(delegate, args);
                        } catch (InvocationTargetException wrapped) {
                            throw wrapped.getCause();
                        }
                    });
        }
    }
}
