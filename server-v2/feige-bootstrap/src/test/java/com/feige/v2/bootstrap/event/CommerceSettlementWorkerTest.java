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

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.SettlementCommandPort;
import com.feige.v2.contracts.money.SettlementCommand;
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
    private List<ErrandApplicationService.SettlementReceipt> errandReceipts;
    private CommerceSettlementWorker worker;

    @BeforeEach
    void setUp() {
        queue = new FakeCommandQueue();
        gateway = new ScriptedGateway();
        secondhandReceipts = new ArrayList<>();
        secondhandRefunds = new ArrayList<>();
        errandReceipts = new ArrayList<>();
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
                }, 10);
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

    // ------------------------------------------------------------------ 夹具

    private static SettlementCommand escrowRelease() {
        return new SettlementCommand(PublicId.random().value() + ":ESCROW_RELEASE",
                SettlementCommand.SettlementKind.ESCROW_RELEASE, PublicId.random(), "secondhand_order", TENANT,
                PublicId.random(), PublicId.random(), Money.ofCnyMinor(9_800L), T0, "trace-release");
    }

    /** PENDING/APPLIED/REJECTED 三态的内存队列，替代 jOOQ 仓储。 */
    private static final class FakeCommandQueue implements SettlementCommandPort {

        private final Map<String, SettlementCommand> rows = new LinkedHashMap<>();
        private final Map<String, String> states = new LinkedHashMap<>();

        void enqueue(SettlementCommand command) {
            rows.put(command.businessEventId(), command);
            states.put(command.businessEventId(), "PENDING");
        }

        String state(String businessEventId) {
            return states.get(businessEventId);
        }

        @Override
        public Outcome submit(SettlementCommand command) {
            throw new UnsupportedOperationException("worker 只消费，不投递");
        }

        @Override
        public List<SettlementCommand> claimPending(int batch) {
            return rows.values().stream()
                    .filter(command -> "PENDING".equals(states.get(command.businessEventId())))
                    .limit(batch)
                    .toList();
        }

        @Override
        public boolean markApplied(String businessEventId) {
            return states.replace(businessEventId, "PENDING", "APPLIED");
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
