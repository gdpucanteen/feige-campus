package com.feige.v2.money;

import static com.feige.v2.money.support.MoneyWorld.MERCHANT;
import static com.feige.v2.money.support.MoneyWorld.TENANT;
import static com.feige.v2.money.support.MoneyWorld.cny;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.RefundApplicationService;
import com.feige.v2.money.application.SettlementApplicationService;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.PaymentState;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.domain.payment.RefundState;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.money.support.MoneyWorld;

/**
 * 并发资金测试：多线程同时退款 / 结算 / 回调，验证"恰好一次资金事实"与"总额不超付"。
 *
 * <p>内存端口的所有写入都是 {@code synchronized} + version CAS，等价于数据库行锁语义；
 * 因此这里观察到的是真实的竞态后果，而不是集合竞态。
 */
@DisplayName("并发退款与结算")
class ConcurrentRefundTest {

    private final MoneyWorld world = new MoneyWorld();
    private final PublicId buyer = PublicId.random();
    private final PublicId seller = PublicId.random();
    private final PublicId operator = PublicId.random();
    private ExecutorService pool;

    @BeforeEach
    void setUp() {
        pool = Executors.newFixedThreadPool(8);
    }

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    @Test
    @DisplayName("并发退款：合计不得超过实付，落败方拿到冲突或余额不足")
    void concurrentRefundsNeverExceedPaid() throws Exception {
        world.userWallet(TENANT, buyer);
        PaymentOrder order = world.paidTopUp(buyer, world.userWallet(TENANT, buyer).accountId(), 1_000);
        PublicId walletAccountId = order.payeeAccountId();
        assertThat(world.available(walletAccountId)).isEqualTo(cny(1_000));

        List<Future<Outcome<RefundApplicationService.RefundResult>>> attempts = new ArrayList<>();
        CountDownLatch start = new CountDownLatch(1);
        for (int index = 0; index < 8; index++) {
            final int nth = index;
            attempts.add(pool.submit(() -> {
                start.await();
                try {
                    return Outcome.ok(world.refunds.initiateRefund(
                            new RefundApplicationService.InitiateRefundCommand(TENANT, order.orderId(), operator,
                                    walletAccountId, cny(200), "并发退款-" + nth, world.nextKey("refund"), null)));
                } catch (V2Exception ex) {
                    return Outcome.fail(ex.errorCode());
                }
            }));
        }
        start.countDown();
        List<Outcome<RefundApplicationService.RefundResult>> results = awaitAll(attempts);

        List<RefundOrder> reserved = world.refunds.refundsOfOrder(order.orderId());
        Money reservedTotal = reserved.stream().map(RefundOrder::amount).reduce(cny(0), Money::add);
        assertThat(reservedTotal.isGreaterThan(cny(1_000))).isFalse();
        assertThat(reserved).isNotEmpty();
        assertThat(results).filteredOn(Outcome::succeeded).hasSize(reserved.size());
        for (Outcome<RefundApplicationService.RefundResult> outcome : results) {
            if (!outcome.succeeded()) {
                // 在途退款闸门（D-B15-002）生效后，并发第二笔通常在受理层就被
                // PAYMENT_STATE_TRANSITION_DENIED（"已有在途退款"）拒绝，不再落到
                // 账本层的余额/版本防线——那两道防线仍在，作为最后一道兜底保留在断言里。
                assertThat(outcome.errorCode()).isIn(ErrorCode.PAYMENT_STATE_TRANSITION_DENIED,
                        ErrorCode.OPTIMISTIC_LOCK_CONFLICT, ErrorCode.LEDGER_INSUFFICIENT_BALANCE,
                        ErrorCode.REFUND_EXCEEDS_PAID);
            }
        }
        // 待退科目的入账分录数必须与受理成功的退款单数一致：不存在"半笔退款事实"。
        assertThat(world.ledgerStore.entries()).filteredOn(entry -> entry.sourceType() == LedgerSourceType.REFUND
                && entry.accountId().equals(world.refundSuspense(TENANT).accountId())).hasSize(reserved.size());

        List<Future<Outcome<RefundApplicationService.RefundResult>>> payouts = new ArrayList<>();
        for (int index = 0; index < reserved.size(); index++) {
            RefundOrder refund = reserved.get(index);
            payouts.add(pool.submit(() -> {
                try {
                    world.refunds.submitToChannel(refund.refundId());
                    return Outcome.ok(world.refunds.confirmSuccess(refund.refundId(), "CH-REF-" + refund.refundId()));
                } catch (V2Exception ex) {
                    return Outcome.fail(ex.errorCode());
                }
            }));
        }
        awaitAll(payouts);

        PaymentOrder settled = payments().requireOrder(order.orderId());
        List<RefundOrder> succeeded = world.refunds.refundsOfOrder(order.orderId()).stream()
                .filter(refund -> refund.state() == RefundState.SUCCEEDED)
                .toList();
        Money refunded = succeeded.stream().map(RefundOrder::amount).reduce(cny(0), Money::add);
        assertThat(refunded.isGreaterThan(settled.amount())).isFalse();
        assertThat(settled.refundedAmount()).isEqualTo(refunded);
        assertThat(settled.state()).isIn(PaymentState.PAID, PaymentState.REFUNDED_PARTIAL, PaymentState.REFUNDED_FULL);
        // 出金分录与成功退款单数量一致，且备付金真的少了这些钱。
        assertThat(succeeded).isNotEmpty();
        assertThat(world.ledgerBalance(world.cash(TENANT).accountId(), LedgerBalanceSlot.AVAILABLE))
                .isEqualTo(cny(1_000).subtract(refunded));
        assertThat(world.available(walletAccountId)).isEqualTo(cny(1_000).subtract(refunded));
    }

    @Test
    @DisplayName("同一结算命令并发投递：只落一次资金事实，落败方 SETTLEMENT_ALREADY_DONE")
    void concurrentIdenticalSettlementSettlesOnce() throws Exception {
        world.userWallet(TENANT, buyer);
        PaymentOrder order = world.escrowOrder(buyer, world.userWallet(TENANT, buyer).accountId(), 1_000);
        world.payments.invokeChannelCreate(order.orderId());
        world.confirmPaid(order);
        PublicId sellerWallet = world.userWallet(TENANT, seller).accountId();
        SettlementCommand release = world.settlement(SettlementCommand.SettlementKind.ESCROW_RELEASE,
                PublicId.random(), world.escrow(TENANT).accountId(), sellerWallet, cny(1_000),
                "secondhand-release-once");

        List<Future<Outcome<SettlementApplicationService.SettlementResult>>> attempts = new ArrayList<>();
        CountDownLatch start = new CountDownLatch(1);
        for (int index = 0; index < 4; index++) {
            attempts.add(pool.submit(() -> {
                start.await();
                try {
                    return Outcome.ok(world.settlements.settle(release, operator));
                } catch (V2Exception ex) {
                    return Outcome.fail(ex.errorCode());
                }
            }));
        }
        start.countDown();
        List<Outcome<SettlementApplicationService.SettlementResult>> results = awaitAll(attempts);

        // 真正的资金安全性质不是"只有一个调用方拿到成功响应"，而是"只动一次资金"：
        // 未动账的那三个调用方有两种合法表现——抛冲突，或按 at-least-once 原样重放首次结果
        // （ledgerReplayed=true、0 分录）。取哪一种取决于赢家提交的快慢：
        // SettlementApplicationService#settleInTx 首查命中已结算记录就原样返回，没命中才走 requireNotAlreadyDone。
        // 因此"至少有一个调用方失败"与"赢家结果里的 flags"只是调度快照而不是不变量——把它们写进断言，
        // 用例就成了掷骰子（超配 CPU 下赢家先提交、四个调用方全部重放成功，flag 计数即归零；
        // 或赢家自身 save 撞版本，flag 计数同样归零——2026-09-21 W5 取证）。
        // 不变量钉在事实上：同一结算事实、两条 SETTLEMENT 分录、事件一次、卖家到账一次（下方逐条断言）。
        assertThat(results).as("四个调用方都要有结论").hasSize(4);
        assertThat(results).filteredOn(outcome -> !outcome.succeeded())
                .allMatch(outcome -> outcome.errorCode() == ErrorCode.SETTLEMENT_ALREADY_DONE
                        || outcome.errorCode() == ErrorCode.OPTIMISTIC_LOCK_CONFLICT
                        || outcome.errorCode() == ErrorCode.LEDGER_INSUFFICIENT_BALANCE)
                .as("落败方按输掉的层级报错：幂等键已占用（insert）/ 版本被抢先推进（save CAS）/ "
                        + "担保户已被赢家抽干（ledger 余额不足）——三者皆是\"只动一次资金\"的合法表现");
        assertThat(results.stream().filter(Outcome::succeeded).map(o -> o.value().settlementId()).distinct())
                .as("所有拿到成功的调用方必须指向同一笔结算事实")
                .hasSize(1);
        assertThat(world.settlementStore.all()).hasSize(1);
        assertThat(world.ledgerStore.entries()).filteredOn(entry -> entry.sourceType() == LedgerSourceType.SETTLEMENT)
                .hasSize(2);
        assertThat(world.available(sellerWallet)).isEqualTo(cny(1_000));
        assertThat(world.eventCount(com.feige.v2.contracts.event.EventKind.SETTLEMENT_SUCCEEDED)).isEqualTo(1);
    }

    /**
     * 并发用例里"未动账的调用方抛错还是重放"取决于调度，本用例把另一极钉成确定事实：
     * 赢家已经提交之后，后来者必须原样拿到首次结果（同一 settlementId、0 条新分录），
     * 而不是被报成失败——否则一次重投就让调用方误判"这笔结算没做成"。
     */
    @Test
    @DisplayName("赢家提交后的重放：原样返回首次结果，不再动账也不报错")
    void lateCallerReplaysFirstSettlementResult() {
        world.userWallet(TENANT, buyer);
        PaymentOrder order = world.escrowOrder(buyer, world.userWallet(TENANT, buyer).accountId(), 1_000);
        world.payments.invokeChannelCreate(order.orderId());
        world.confirmPaid(order);
        PublicId sellerWallet = world.userWallet(TENANT, seller).accountId();
        SettlementCommand release = world.settlement(SettlementCommand.SettlementKind.ESCROW_RELEASE,
                PublicId.random(), world.escrow(TENANT).accountId(), sellerWallet, cny(1_000),
                "secondhand-late-replay");

        SettlementApplicationService.SettlementResult first = world.settlements.settle(release, operator);
        SettlementApplicationService.SettlementResult late = world.settlements.settle(release, operator);

        assertThat(first.fundsMovedNow()).as("首次调用真实动账").isTrue();
        assertThat(late.settlementId()).as("重放指向同一笔结算事实").isEqualTo(first.settlementId());
        assertThat(late.fundsMovedNow()).as("重放不再动账").isFalse();
        assertThat(late.entryCount()).as("重放不带新分录，否则卖家余额会被推第二次").isZero();
        assertThat(world.available(sellerWallet)).isEqualTo(cny(1_000));
        assertThat(world.settlementStore.all()).hasSize(1);
        assertThat(world.eventCount(com.feige.v2.contracts.event.EventKind.SETTLEMENT_SUCCEEDED)).isEqualTo(1);
    }

    @Test
    @DisplayName("同一订单的两种结算各自只成功一次；重复同类型被拒绝")
    void sameOrderDifferentKindSettlesIndependently() {
        world.userWallet(TENANT, buyer);
        PaymentOrder order = world.escrowOrder(buyer, world.userWallet(TENANT, buyer).accountId(), 1_000);
        world.payments.invokeChannelCreate(order.orderId());
        world.confirmPaid(order);
        PublicId sellerWallet = world.userWallet(TENANT, seller).accountId();
        PublicId tradeOrder = PublicId.random();
        world.settlements.settle(world.settlement(SettlementCommand.SettlementKind.ESCROW_RELEASE, tradeOrder,
                world.escrow(TENANT).accountId(), sellerWallet, cny(900), "trade:release"), operator);

        assertThat(errorCodeOf(world.settlements, world.settlement(SettlementCommand.SettlementKind.ESCROW_RELEASE,
                tradeOrder, world.escrow(TENANT).accountId(), sellerWallet, cny(900), "trade:release:retry"), operator))
                .isEqualTo(ErrorCode.SETTLEMENT_ALREADY_DONE);
        world.settlements.settle(world.settlement(SettlementCommand.SettlementKind.RIDER_DEBIT, tradeOrder,
                sellerWallet, null, cny(100), "trade:rider-debit"), operator);
        List<SettlementRecord> records = world.settlementStore.findByOrder(tradeOrder);
        assertThat(records).extracting(SettlementRecord::state).containsOnly(SettlementRecord.State.SETTLED);
        assertThat(world.available(sellerWallet)).isEqualTo(cny(800));
    }

    @Test
    @DisplayName("并发确认同一回调：capture 事实与事件各一次")
    void concurrentCallbackConfirmationPaysOnce() throws Exception {
        PublicId walletAccountId = world.userWallet(TENANT, buyer).accountId();
        PaymentOrder order = world.topUpOrder(buyer, walletAccountId, 3_000);
        world.payments.invokeChannelCreate(order.orderId());
        PaymentOrder authorized = payments().requireOrder(order.orderId());
        var callback = world.callback(authorized, authorized.channelTransactionId(),
                com.feige.v2.money.port.PaymentGatewayPort.ChannelPayOutcome.PAID, authorized.amount(), MERCHANT, true);

        List<Future<Outcome<PaymentApplicationService.CallbackResult>>> attempts = new ArrayList<>();
        CountDownLatch start = new CountDownLatch(1);
        for (int index = 0; index < 4; index++) {
            attempts.add(pool.submit(() -> {
                start.await();
                try {
                    return Outcome.ok(world.payments.handleCallback(callback));
                } catch (V2Exception ex) {
                    return Outcome.fail(ex.errorCode());
                }
            }));
        }
        start.countDown();
        List<Outcome<PaymentApplicationService.CallbackResult>> results = awaitAll(attempts);

        assertThat(world.ledgerStore.entries())
                .filteredOn(entry -> entry.sourceType() == LedgerSourceType.TOP_UP).hasSize(1);
        assertThat(world.available(walletAccountId)).isEqualTo(cny(3_000));
        assertThat(world.eventCount(com.feige.v2.contracts.event.EventKind.PAYMENT_SUCCEEDED)).isEqualTo(1);
        assertThat(payments().requireOrder(order.orderId()).state()).isEqualTo(PaymentState.PAID);
        for (Outcome<PaymentApplicationService.CallbackResult> outcome : results) {
            if (outcome.succeeded()) {
                assertThat(outcome.value().status()).isIn(PaymentApplicationService.CallbackResult.Status.PAID,
                        PaymentApplicationService.CallbackResult.Status.DUPLICATE);
            } else {
                assertThat(outcome.errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
            }
        }
    }

    private PaymentApplicationService payments() {
        return world.payments;
    }

    private static <T> List<Outcome<T>> awaitAll(List<Future<Outcome<T>>> futures) throws Exception {
        List<Outcome<T>> results = new ArrayList<>();
        for (Future<Outcome<T>> future : futures) {
            results.add(future.get(20, TimeUnit.SECONDS));
        }
        return results;
    }

    private static ErrorCode errorCodeOf(SettlementApplicationService service, SettlementCommand command,
                                         PublicId operatorId) {
        try {
            service.settle(command, operatorId);
            throw new AssertionError("期望被拒绝，但结算成功了");
        } catch (V2Exception ex) {
            return ex.errorCode();
        }
    }

    /** 线程结果包装：资金竞态测试关心"谁赢、谁以哪个错误码输"。 */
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
}
