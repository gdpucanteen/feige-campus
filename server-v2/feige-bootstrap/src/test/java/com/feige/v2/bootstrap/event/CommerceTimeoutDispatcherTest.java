package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.bootstrap.event.CommerceTimeoutDispatcher.ErrandTimeouts;
import com.feige.v2.bootstrap.event.CommerceTimeoutDispatcher.TradeTimeouts;
import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 超时调度器编排语义回归：逐类扫描、游标翻页、单任务失败不阻塞同批其它任务。
 * 到期谓词与状态推进由应用服务自身（{@code SecondhandStateMachineTest} 及真库 IT）负责，
 * 这里锁住"调度器把到期任务真正送进 applyTimeout"这条接线。
 */
class CommerceTimeoutDispatcherTest {

    private ScriptedTradeTimeouts trades;
    private ScriptedErrandTimeouts errands;
    private CommerceTimeoutDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        trades = new ScriptedTradeTimeouts();
        errands = new ScriptedErrandTimeouts();
        dispatcher = new CommerceTimeoutDispatcher(trades, errands, 2);
    }

    @Test
    @DisplayName("逐类扫描二手与跑腿的全部超时种类，到期任务逐条送进 applyTimeout")
    void drainsEveryKindOfBothServices() {
        for (TradeApplicationService.TimeoutKind kind : TradeApplicationService.TimeoutKind.values()) {
            trades.queue(kind, "secondhand-" + kind.name().toLowerCase(java.util.Locale.ROOT));
        }
        for (ErrandApplicationService.TimeoutKind kind : ErrandApplicationService.TimeoutKind.values()) {
            errands.queue(kind, "errand-" + kind.name().toLowerCase(java.util.Locale.ROOT));
        }

        dispatcher.dispatchDue();

        assertThat(trades.scannedKinds()).containsExactlyInAnyOrder(TradeApplicationService.TimeoutKind.values());
        assertThat(errands.scannedKinds()).containsExactlyInAnyOrder(ErrandApplicationService.TimeoutKind.values());
        assertThat(trades.appliedLabels()).hasSize(TradeApplicationService.TimeoutKind.values().length);
        assertThat(errands.appliedLabels()).hasSize(ErrandApplicationService.TimeoutKind.values().length);
        assertThat(trades.appliedTraceIds()).allSatisfy(trace -> assertThat(trace).startsWith("timeout-"));
    }

    @Test
    @DisplayName("游标翻页：一批装不下的到期任务按 nextCursor 继续取，直到 hasMore=false")
    void pagesThroughCursorUntilExhausted() {
        trades.queue(TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT, "task-1");
        trades.queue(TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT, "task-2");
        trades.queue(TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT, "task-3");

        dispatcher.dispatchDue();

        assertThat(trades.appliedLabels()).hasSize(3);
        assertThat(trades.pageRequests(TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT)).isEqualTo(2);
    }

    @Test
    @DisplayName("单个任务抛错被吸收：同批其它任务照常处理，dispatchDue 不外抛")
    void isolatesPerTaskFailure() {
        trades.queue(TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT, "bad");
        trades.queue(TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT, "good");
        trades.failTask("bad");

        dispatcher.dispatchDue();

        assertThat(trades.appliedLabels()).containsExactly("good");
    }

    @Test
    @DisplayName("扫描级异常（谓词查询失败）降级为日志：本轮中断，下一轮重扫")
    void toleratesScanFailure() {
        trades.failScan = true;
        trades.queue(TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT, "any");

        dispatcher.dispatchDue();

        assertThat(trades.appliedLabels()).as("扫描失败时本轮不产出已处理任务").isEmpty();
    }

    @Test
    @DisplayName("batch-size 必须 >= 1；空端口引用在构造期拒绝")
    void constructorGuards() {
        assertThatThrownBy(() -> new CommerceTimeoutDispatcher(null, errands, 50))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CommerceTimeoutDispatcher(trades, null, 50))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CommerceTimeoutDispatcher(trades, errands, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(dispatcher.batchSize()).isEqualTo(2);
    }

    // ------------------------------------------------------------------ 脚本化假体

    /**
     * 按种类脚本化到期任务的假端口：任务 ID 用真实 PublicId（领域构造期校验 UUID），
     * 断言用入队时的可读标签回查。
     */
    private abstract static class ScriptedTimeoutsBase<Task, Kind> {

        final List<Kind> scanned = new ArrayList<>();
        final List<String> appliedLabels = new ArrayList<>();
        final List<String> appliedTraceIds = new ArrayList<>();
        final Map<Kind, List<Task>> pending = new LinkedHashMap<>();
        final Map<String, String> labelsByOrderId = new HashMap<>();
        final Map<Kind, Integer> pageRequests = new LinkedHashMap<>();
        String failLabel;
        boolean failScan;

        void queue(Kind kind, String label) {
            PublicId orderId = PublicId.random();
            labelsByOrderId.put(orderId.value(), label);
            pending.computeIfAbsent(kind, ignored -> new ArrayList<>()).add(task(orderId));
        }

        void failTask(String label) {
            failLabel = label;
        }

        List<Kind> scannedKinds() {
            return scanned;
        }

        List<String> appliedLabels() {
            return appliedLabels;
        }

        List<String> appliedTraceIds() {
            return appliedTraceIds;
        }

        int pageRequests(Kind kind) {
            return pageRequests.getOrDefault(kind, 0);
        }

        CursorPage<Task> drain(Kind kind, String cursor, int limit) {
            scanned.add(kind);
            pageRequests.merge(kind, 1, Integer::sum);
            if (failScan) {
                throw new IllegalStateException("注入的扫描失败");
            }
            List<Task> all = pending.getOrDefault(kind, List.of());
            int from = cursor == null ? 0 : Integer.parseInt(cursor);
            int to = Math.min(all.size(), from + limit);
            boolean hasMore = to < all.size();
            return new CursorPage<>(List.copyOf(all.subList(from, to)), hasMore ? String.valueOf(to) : null,
                    hasMore);
        }

        Optional<Boolean> apply(Task task, String traceId) {
            String label = labelsByOrderId.getOrDefault(orderIdOf(task), orderIdOf(task));
            if (failLabel != null && failLabel.equals(label)) {
                throw new IllegalStateException("注入的任务失败: " + label);
            }
            appliedLabels.add(label);
            appliedTraceIds.add(traceId);
            return Optional.of(Boolean.TRUE);
        }

        protected abstract Task task(PublicId orderId);

        protected abstract String orderIdOf(Task task);
    }

    private static final class ScriptedTradeTimeouts
            extends ScriptedTimeoutsBase<TradeApplicationService.TimeoutTask, TradeApplicationService.TimeoutKind>
            implements TradeTimeouts {

        @Override
        public CursorPage<TradeApplicationService.TimeoutTask> dueTimeouts(
                TradeApplicationService.TimeoutKind kind, TradeApplicationService.ScanQuery query) {
            return drain(kind, query.cursor(), query.limit());
        }

        @Override
        public Optional<SecondhandOrder> applyTimeout(TradeApplicationService.TimeoutTask task, String traceId) {
            return apply(task, traceId).map(ignored -> null);
        }

        @Override
        protected TradeApplicationService.TimeoutTask task(PublicId orderId) {
            return new TradeApplicationService.TimeoutTask(orderId, 42L,
                    TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT, Instant.now());
        }

        @Override
        protected String orderIdOf(TradeApplicationService.TimeoutTask task) {
            return task.orderId().value();
        }
    }

    private static final class ScriptedErrandTimeouts
            extends ScriptedTimeoutsBase<ErrandApplicationService.TimeoutTask, ErrandApplicationService.TimeoutKind>
            implements ErrandTimeouts {

        @Override
        public CursorPage<ErrandApplicationService.TimeoutTask> dueTimeouts(
                ErrandApplicationService.TimeoutKind kind, ErrandApplicationService.ScanQuery query) {
            return drain(kind, query.cursor(), query.limit());
        }

        @Override
        public Optional<ErrandOrder> applyTimeout(ErrandApplicationService.TimeoutTask task, String traceId) {
            return apply(task, traceId).map(ignored -> null);
        }

        @Override
        protected ErrandApplicationService.TimeoutTask task(PublicId orderId) {
            return new ErrandApplicationService.TimeoutTask(orderId, 42L,
                    ErrandApplicationService.TimeoutKind.PAYMENT_TIMEOUT, Instant.now());
        }

        @Override
        protected String orderIdOf(ErrandApplicationService.TimeoutTask task) {
            return task.orderId().value();
        }
    }
}
