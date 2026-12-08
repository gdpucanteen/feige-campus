package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.SettlementCommandPort;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.platform.port.SettlementGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 结算命令 worker 编排回归：先出账后终态的顺序、回执路由（放款/退款/骑手收益）、
 * 拒绝语义与单命令失败隔离。真正的资金规则在 money 侧（真库 IT 覆盖），订单状态机
 * 在 {@code SecondhandStateMachineTest} 覆盖，这里锁住"队列命令被 worker 消费并回执"的接线。
 */
class CommerceSettlementWorkerTest {

    private static final long TENANT = 42L;
    private static final Instant T0 = Instant.parse("2026-09-18T10:00:00Z");

    private FakeCommandQueue queue;
    private ScriptedGateway gateway;
    private List<TradeApplicationService.SettlementReceipt> secondhandReceipts;
    private List<TradeApplicationService.RefundReceipt> secondhandRefunds;
    private List<TradeApplicationService.RefundRejection> secondhandRejections;
    private List<ErrandApplicationService.SettlementReceipt> errandReceipts;
    private List<ErrandApplicationService.RefundRejection> errandRejections;
    private CommerceSettlementWorker worker;

    @BeforeEach
    void setUp() {
        queue = new FakeCommandQueue();
        gateway = new ScriptedGateway();
        secondhandReceipts = new ArrayList<>();
        secondhandRefunds = new ArrayList<>();
        secondhandRejections = new ArrayList<>();
        errandReceipts = new ArrayList<>();
        errandRejections = new ArrayList<>();
        worker = new CommerceSettlementWorker(queue, gateway,
                new CommerceSettlementWorker.SecondhandSettlementReceipts() {
                    @Override
                    public SecondhandOrder recordSettlementResult(
                            TradeApplicationService.SettlementReceipt receipt) {
                        secondhandReceipts.add(receipt);
                        return null;
                    }

                    @Override
                    public SecondhandOrder confirmRefund(TradeApplicationService.RefundReceipt receipt) {
                        secondhandRefunds.add(receipt);
                        return null;
                    }

                    @Override
                    public SecondhandOrder refundRejected(TradeApplicationService.RefundRejection rejection) {
                        secondhandRejections.add(rejection);
                        return null;
                    }
                },
                new CommerceSettlementWorker.ErrandSettlementReceipts() {
                    @Override
                    public ErrandOrder recordSettlementResult(ErrandApplicationService.SettlementReceipt receipt) {
                        errandReceipts.add(receipt);
                        return null;
                    }

                    @Override
                    public ErrandOrder confirmRefund(ErrandApplicationService.RefundReceipt receipt) {
                        throw new UnsupportedOperationException("跑腿退款回执本用例不驱动");
                    }

                    @Override
                    public ErrandOrder refundRejected(ErrandApplicationService.RefundRejection rejection) {
                        errandRejections.add(rejection);
                        return null;
                    }
                }, "worker-test", 10);
    }

    @Test
    @DisplayName("放款命令：资金侧 APPLIED → 队列置 APPLIED → 交易域收到 success 回执")
    void appliesEscrowReleaseAndReportsSuccess() {
        SettlementCommand command = escrowRelease();
        queue.enqueue(command);
        gateway.answer(SettlementGateway.Status.APPLIED);

        worker.dispatchPending();

        assertThat(gateway.settled()).containsExactly(command.businessEventId());
        assertThat(queue.state(command.businessEventId())).isEqualTo("APPLIED");
        assertThat(secondhandReceipts).hasSize(1);
        TradeApplicationService.SettlementReceipt receipt = secondhandReceipts.get(0);
        assertThat(receipt.success()).isTrue();
        assertThat(receipt.orderId()).isEqualTo(command.aggregateId());
        assertThat(receipt.tenantId()).isEqualTo(TENANT);
        assertThat(errandReceipts).isEmpty();
    }

    @Test
    @DisplayName("佣金腿 APPLIED 也必须路由成功事实，否则两腿计划永远无法收敛")
    void reportsPlatformFeeSuccessBackToOrder() {
        SettlementCommand command = new SettlementCommand(
                PublicId.random().value() + ":SECONDHAND_PLATFORM_FEE",
                SettlementCommand.SettlementKind.SECONDHAND_PLATFORM_FEE, PublicId.random(),
                "secondhand_order", TENANT, PublicId.random(), null, Money.ofCnyMinor(1_500L), T0, "trace-fee");
        queue.enqueue(command);
        gateway.answer(SettlementGateway.Status.APPLIED);

        worker.dispatchPending();

        assertThat(queue.state(command.businessEventId())).isEqualTo("APPLIED");
        assertThat(secondhandReceipts).hasSize(1);
        assertThat(secondhandReceipts.get(0).businessEventId()).isEqualTo(command.businessEventId());
        assertThat(secondhandReceipts.get(0).success()).isTrue();
    }

    @Test
    @DisplayName("退款命令：资金侧 APPLIED → 工单号从幂等键尾段解析进退款回执")
    void appliesEscrowRefundWithParsedTicket() {
        PublicId orderId = PublicId.random();
        PublicId ticketId = PublicId.random();
        Money amount = Money.ofCnyMinor(3_000L);
        SettlementCommand command = new SettlementCommand(
                orderId.value() + ":ESCROW_REFUND:" + ticketId.value(),
                SettlementCommand.SettlementKind.ESCROW_REFUND, orderId, "secondhand_order", TENANT,
                PublicId.random(), PublicId.random(), amount, T0, "trace-refund");
        queue.enqueue(command);
        gateway.answer(SettlementGateway.Status.APPLIED);

        worker.dispatchPending();

        assertThat(secondhandRefunds).hasSize(1);
        TradeApplicationService.RefundReceipt refund = secondhandRefunds.get(0);
        assertThat(refund.ticketId()).isEqualTo(ticketId);
        assertThat(refund.refundedAmount()).isEqualTo(amount);
        assertThat(refund.messageId()).isEqualTo(command.businessEventId());
        assertThat(secondhandReceipts).as("退款走付款轴，不进结算回执通道").isEmpty();
    }

    @Test
    @DisplayName("可判定拒绝：队列置 REJECTED，订单收到 success=false 回执退回可重试态")
    void reportsRejectionBackToOrder() {
        SettlementCommand command = escrowRelease();
        queue.enqueue(command);
        gateway.answer(SettlementGateway.Status.REJECTED);

        worker.dispatchPending();

        assertThat(queue.state(command.businessEventId())).isEqualTo("REJECTED");
        assertThat(secondhandReceipts).hasSize(1);
        assertThat(secondhandReceipts.get(0).success()).isFalse();
    }

    @Test
    @DisplayName("二手退款被拒：队列置 REJECTED 且交易域收到退款被拒回执（V177 记欠款的入口）")
    void rejectedSecondhandRefundReachesDebtRecorder() {
        PublicId orderId = PublicId.random();
        PublicId ticketId = PublicId.random();
        Money amount = Money.ofCnyMinor(10_000L);
        PublicId sellerWallet = PublicId.random();
        SettlementCommand command = new SettlementCommand(
                orderId.value() + ":ESCROW_REFUND:" + ticketId.value(),
                SettlementCommand.SettlementKind.ESCROW_REFUND, orderId, "secondhand_order", TENANT,
                sellerWallet, PublicId.random(), amount, T0, "trace-refund");
        queue.enqueue(command);
        gateway.answer(SettlementGateway.Status.REJECTED);

        worker.dispatchPending();

        assertThat(queue.state(command.businessEventId())).isEqualTo("REJECTED");
        assertThat(secondhandRefunds).as("被拒不进「退款成交」通道").isEmpty();
        assertThat(secondhandRejections).hasSize(1);
        TradeApplicationService.RefundRejection rejection = secondhandRejections.get(0);
        assertThat(rejection.orderId()).isEqualTo(orderId);
        assertThat(rejection.payerAccountId()).as("付款方必须原样带到记账侧，担保户付不出不算卖家欠款")
                .isEqualTo(sellerWallet);
        assertThat(rejection.amount()).isEqualTo(amount);
        assertThat(rejection.reason()).isEqualTo("settlement-REJECTED");
    }

    @Test
    @DisplayName("跑腿退款被拒：标队列并路由跑腿拒绝回执，不进二手欠款通道")
    void rejectedErrandRefundReachesErrandAuditWithoutTouchingSecondhandDebt() {
        PublicId orderId = PublicId.random();
        PublicId ticketId = PublicId.random();
        SettlementCommand command = new SettlementCommand(
                orderId.value() + ":ESCROW_REFUND:" + ticketId.value(),
                SettlementCommand.SettlementKind.ESCROW_REFUND, orderId, "errand_order", TENANT,
                PublicId.random(), PublicId.random(), Money.ofCnyMinor(800L), T0, "trace-errand");
        queue.enqueue(command);
        gateway.answer(SettlementGateway.Status.REJECTED);

        worker.dispatchPending();

        assertThat(queue.state(command.businessEventId())).isEqualTo("REJECTED");
        assertThat(secondhandRejections).isEmpty();
        assertThat(errandRejections).singleElement().satisfies(rejection -> {
            assertThat(rejection.orderId()).isEqualTo(orderId);
            assertThat(rejection.ticketId()).isEqualTo(ticketId);
            assertThat(rejection.businessEventId()).isEqualTo(command.businessEventId());
            assertThat(rejection.reason()).isEqualTo("settlement-REJECTED");
        });
    }

    @Test
    @DisplayName("骑手收益命令路由到跑腿侧回执；跑腿退款命令按聚合类型路由")
    void routesErrandKinds() {
        SettlementCommand earning = new SettlementCommand(PublicId.random().value() + ":RIDER_EARNING",
                SettlementCommand.SettlementKind.RIDER_EARNING, PublicId.random(), "errand_order", TENANT,
                null, PublicId.random(), Money.ofCnyMinor(800L), T0, "trace-rider");
        queue.enqueue(earning);
        gateway.answer(SettlementGateway.Status.APPLIED);
        worker.dispatchPending();

        assertThat(errandReceipts).hasSize(1);
        assertThat(errandReceipts.get(0).success()).isTrue();
        assertThat(secondhandReceipts).isEmpty();
    }

    @Test
    @DisplayName("资金侧抛错：命令保持 PENDING 下轮重试，不产生任何回执")
    void keepsPendingWhenGatewayThrows() {
        SettlementCommand command = escrowRelease();
        queue.enqueue(command);
        gateway.failWith(new IllegalStateException("资金侧抖动"));

        worker.dispatchPending();

        assertThat(queue.state(command.businessEventId())).isEqualTo("PENDING");
        assertThat(secondhandReceipts).isEmpty();
        // 恢复后同一命令可被再次消费。
        gateway.answer(SettlementGateway.Status.DUPLICATE);
        worker.dispatchPending();
        assertThat(queue.state(command.businessEventId())).isEqualTo("APPLIED");
        assertThat(secondhandReceipts).hasSize(1);
        assertThat(secondhandReceipts.get(0).success()).isTrue();
    }

    @Test
    @DisplayName("先路由后标记：标记被并发抢先时回执仍已送达，不丢回执（D-B26-002）")
    void receiptIsRoutedBeforeMarkAndSurvivesLostMark() {
        SettlementCommand command = escrowRelease();
        queue.enqueue(command);
        gateway.answer(SettlementGateway.Status.APPLIED);
        List<String> callOrder = new ArrayList<>();
        CommerceSettlementWorker ordered = new CommerceSettlementWorker(queue, gateway,
                new CommerceSettlementWorker.SecondhandSettlementReceipts() {
                    @Override
                    public SecondhandOrder recordSettlementResult(
                            TradeApplicationService.SettlementReceipt receipt) {
                        callOrder.add("route");
                        return null;
                    }

                    @Override
                    public SecondhandOrder confirmRefund(TradeApplicationService.RefundReceipt receipt) {
                        throw new UnsupportedOperationException("本用例不驱动");
                    }

                    @Override
                    public SecondhandOrder refundRejected(TradeApplicationService.RefundRejection rejection) {
                        throw new UnsupportedOperationException("本用例不驱动");
                    }
                }, new CommerceSettlementWorker.ErrandSettlementReceipts() {
                    @Override
                    public ErrandOrder recordSettlementResult(ErrandApplicationService.SettlementReceipt receipt) {
                        throw new UnsupportedOperationException("本用例不驱动");
                    }

                    @Override
                    public ErrandOrder confirmRefund(ErrandApplicationService.RefundReceipt receipt) {
                        throw new UnsupportedOperationException("本用例不驱动");
                    }

                    @Override
                    public ErrandOrder refundRejected(ErrandApplicationService.RefundRejection rejection) {
                        throw new UnsupportedOperationException("本用例不驱动");
                    }
                }, "worker-test", 10);
        queue.failNextMark();

        ordered.dispatchPending();

        assertThat(callOrder).as("回执必须在标记之前送达").containsExactly("route");
    }

    @Test
    @DisplayName("重投重放：回执遇订单已终态按已送达吸收，不炸批、不再路由（D-B26-002）")
    void replayedReceiptIsAbsorbedAndMarkConverges() {
        SettlementCommand command = escrowRelease();
        queue.enqueue(command);
        gateway.answer(SettlementGateway.Status.APPLIED);
        gateway.answer(SettlementGateway.Status.DUPLICATE);
        AtomicInteger routeCalls = new AtomicInteger();
        List<TradeApplicationService.SettlementReceipt> routed = new ArrayList<>();
        CommerceSettlementWorker healingWorker = new CommerceSettlementWorker(queue, gateway,
                new CommerceSettlementWorker.SecondhandSettlementReceipts() {
                    @Override
                    public SecondhandOrder recordSettlementResult(
                            TradeApplicationService.SettlementReceipt receipt) {
                        if (routeCalls.incrementAndGet() > 1) {
                            // 崩溃窗口后的重投重放：订单已在更早执行里终态
                            throw new V2Exception(ErrorCode.SETTLEMENT_ALREADY_DONE, "担保资金已放款，回执为重放");
                        }
                        routed.add(receipt);
                        return null;
                    }

                    @Override
                    public SecondhandOrder confirmRefund(TradeApplicationService.RefundReceipt receipt) {
                        throw new UnsupportedOperationException("本用例不驱动");
                    }

                    @Override
                    public SecondhandOrder refundRejected(TradeApplicationService.RefundRejection rejection) {
                        throw new UnsupportedOperationException("本用例不驱动");
                    }
                }, new CommerceSettlementWorker.ErrandSettlementReceipts() {
                    @Override
                    public ErrandOrder recordSettlementResult(ErrandApplicationService.SettlementReceipt receipt) {
                        throw new UnsupportedOperationException("本用例不驱动");
                    }

                    @Override
                    public ErrandOrder confirmRefund(ErrandApplicationService.RefundReceipt receipt) {
                        throw new UnsupportedOperationException("本用例不驱动");
                    }

                    @Override
                    public ErrandOrder refundRejected(ErrandApplicationService.RefundRejection rejection) {
                        throw new UnsupportedOperationException("本用例不驱动");
                    }
                }, "worker-test", 10);

        healingWorker.dispatchPending();
        assertThat(queue.state(command.businessEventId())).isEqualTo("APPLIED");

        // 模拟旧崩溃位（标记已落、回执未送达）后的重投：命令复位 PENDING 再跑一轮
        queue.reopen(command.businessEventId());
        gateway.answer(SettlementGateway.Status.DUPLICATE);
        healingWorker.dispatchPending();

        assertThat(routeCalls).hasValue(2);
        assertThat(routed).as("重放回执被吸收，不重复送达").hasSize(1);
        assertThat(queue.state(command.businessEventId())).isEqualTo("APPLIED");
    }

    @Test
    @DisplayName("处理失败归还租约（D-FA-033）：命令保持 PENDING 等下轮，释放调用带 businessEventId")
    void failureReleasesClaim() {
        SettlementCommand command = escrowRelease();
        queue.enqueue(command);
        queue.scriptRelease(true);
        gateway.failWith(new IllegalStateException("资金侧瞬时故障"));

        worker.dispatchPending();

        assertThat(queue.state(command.businessEventId())).as("归还租约后保持 PENDING").isEqualTo("PENDING");
        assertThat(queue.released()).containsExactly(command.businessEventId());
        assertThat(gateway.settled()).as("失败命令未产生资金事实").isEmpty();
    }

    // ------------------------------------------------------------------ 夹具

    private static SettlementCommand escrowRelease() {
        return new SettlementCommand(PublicId.random().value() + ":ESCROW_RELEASE",
                SettlementCommand.SettlementKind.ESCROW_RELEASE, PublicId.random(), "secondhand_order", TENANT,
                PublicId.random(), PublicId.random(), Money.ofCnyMinor(9_800L), T0, "trace-release");
    }

    /** PENDING/APPLIED/REJECTED 三态的内存队列，替代 jOOQ 仓储。 */
    private static final class FakeCommandQueue implements SettlementCommandPort {

        private boolean failMarkOnce;

        private final Map<String, SettlementCommand> rows = new LinkedHashMap<>();
        private final Map<String, String> states = new LinkedHashMap<>();
        private final List<String> claimed = new ArrayList<>();
        private final List<String> released = new ArrayList<>();
        private final ArrayDeque<Boolean> releaseVerdict = new ArrayDeque<>();

        void enqueue(SettlementCommand command) {
            rows.put(command.businessEventId(), command);
            states.put(command.businessEventId(), "PENDING");
        }

        /** 模拟旧崩溃位：把已 APPLIED 的命令复位回 PENDING（标记回滚、回执未送达）。 */
        void reopen(String businessEventId) {
            states.put(businessEventId, "PENDING");
        }

        String state(String businessEventId) {
            return states.get(businessEventId);
        }

        @Override
        public Outcome submit(SettlementCommand command) {
            throw new UnsupportedOperationException("worker 只消费，不投递");
        }

        @Override
        public List<SettlementCommand> claimPending(String workerId, int batch) {
            claimed.add(workerId);
            return rows.values().stream()
                    .filter(command -> "PENDING".equals(states.get(command.businessEventId())))
                    .limit(batch)
                    .toList();
        }

        @Override
        public boolean releaseClaim(String workerId, String businessEventId) {
            released.add(businessEventId);
            return releaseVerdict.removeFirst();
        }

        /** 释放裁决队列：false=预算耗尽已转 REJECTED（releaseClaim 的返回语义）。 */
        void scriptRelease(boolean requeued) {
            releaseVerdict.add(requeued);
        }

        List<String> released() {
            return List.copyOf(released);
        }

        @Override
        public boolean markApplied(String businessEventId) {
            if (failMarkOnce) {
                failMarkOnce = false;
                return false;
            }
            return states.replace(businessEventId, "PENDING", "APPLIED");
        }

        /** 模拟并发 worker 抢先落终态：下一次 markApplied 返回 false。 */
        void failNextMark() {
            failMarkOnce = true;
        }

        @Override
        public boolean markRejected(String businessEventId, String reason) {
            return states.replace(businessEventId, "PENDING", "REJECTED");
        }
    }

    /** 按调用次序弹出脚本的结算结果。 */
    private static final class ScriptedGateway implements SettlementGateway {

        private final Deque<Object> script = new ArrayDeque<>();
        private final List<String> settledIds = new ArrayList<>();

        void answer(Status status) {
            script.add(status);
        }

        void failWith(RuntimeException failure) {
            script.add(failure);
        }

        List<String> settled() {
            return List.copyOf(settledIds);
        }

        @Override
        public SettlementReceipt settle(SettlementCommand command) {
            Object next = script.pop();
            if (next instanceof RuntimeException failure) {
                throw failure;
            }
            settledIds.add(command.businessEventId());
            Status status = (Status) next;
            return new SettlementReceipt(command.businessEventId(), command.kind(), command.aggregateId(),
                    command.amount().minor(), command.amount().currency(), status, T0);
        }

        @Override
        public Optional<SettlementReceipt> findByBusinessEventId(String businessEventId) {
            return Optional.empty();
        }
    }
}
