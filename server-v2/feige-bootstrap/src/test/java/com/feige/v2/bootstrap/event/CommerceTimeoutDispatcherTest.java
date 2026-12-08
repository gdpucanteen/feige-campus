package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.bootstrap.event.CommerceTimeoutDispatcher.ErrandTimeouts;
import com.feige.v2.bootstrap.event.CommerceTimeoutDispatcher.TradeTimeouts;
import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.TimeoutFailureLedger;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 超时调度器编排语义回归：逐类扫描、游标翻页、单任务失败不阻塞同批其它任务，
 * 以及 P1-4 的失败账（计数 / 退避跳过 / 成功清账 / 死信 / 读数故障时放行）。
 * 到期谓词与状态推进由应用服务自身（{@code SecondhandStateMachineTest} 及真库 IT）负责，
 * 这里锁住"调度器把到期任务真正送进 applyTimeout"这条接线。
 */
class CommerceTimeoutDispatcherTest {

    private static final Instant T0 = Instant.parse("2026-10-14T10:00:00Z");
    private static final TimeoutFailureLedger.Policy POLICY =
            new TimeoutFailureLedger.Policy(3, Duration.ofMinutes(2), Duration.ofHours(6));

    /** 跑腿假体构造最小聚合用的履约策略快照（内容无关，只为通过开单期不变量）。 */
    private static final ErrandFulfillmentPolicy EVIDENCE_POLICY = new ErrandFulfillmentPolicy(1,
            ErrandEvidencePolicy.disabled(), ErrandEvidencePolicy.disabled(), 30, 48, 5, 180, 7, false);

    private ScriptedTradeTimeouts trades;
    private ScriptedErrandTimeouts errands;
    private RecordingLedger ledger;
    private CommerceTimeoutDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        trades = new ScriptedTradeTimeouts();
        errands = new ScriptedErrandTimeouts();
        ledger = new RecordingLedger();
        dispatcher = new CommerceTimeoutDispatcher(trades, errands, ledger, POLICY, TimeProvider.fixed(T0), 2);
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
    void persistentErrandRisksBeyondOneTickBudgetAreNotStarved() {
        for (int i = 0; i < 23; i++) {
            errands.queue(ErrandApplicationService.TimeoutKind.DELIVERY_TIMEOUT, "persistent-" + i);
        }
        dispatcher.dispatchDue();
        assertThat(errands.appliedLabels()).hasSize(20).doesNotContain("persistent-22");

        dispatcher.dispatchDue();
        assertThat(errands.appliedLabels()).hasSize(23).contains("persistent-22");

        // 到尾部后再从头复核：仍在的旧风险与失败重试不能被游标永久排除。
        dispatcher.dispatchDue();
        assertThat(errands.appliedLabels()).hasSize(43);
    }

    @Test
    void tradeBacklogAlsoContinuesAcrossTickBudgets() {
        for (int i = 0; i < 23; i++) {
            trades.queue(TradeApplicationService.TimeoutKind.SETTLEMENT_SUBMIT, "settlement-" + i);
        }
        dispatcher.dispatchDue();
        dispatcher.dispatchDue();
        assertThat(trades.appliedLabels()).hasSize(23).contains("settlement-22");
    }

    @Test
    void scanFailureRetainsProgress() {
        for (int i = 0; i < 23; i++) {
            errands.queue(ErrandApplicationService.TimeoutKind.DELIVERY_TIMEOUT, "risk-" + i);
        }
        dispatcher.dispatchDue();
        errands.failScan = true;
        dispatcher.dispatchDue();
        errands.failScan = false;
        dispatcher.dispatchDue();
        assertThat(errands.appliedLabels()).hasSize(23).contains("risk-22");
    }

    @Test
    void restartDuringPartialCycleRechecksEarlierRisks() {
        for (int i = 0; i < 23; i++) {
            errands.queue(ErrandApplicationService.TimeoutKind.DELIVERY_TIMEOUT, "restart-" + i);
        }
        dispatcher.dispatchDue();
        assertThat(errands.appliedLabels()).hasSize(20);
        var restarted = new CommerceTimeoutDispatcher(trades, errands, ledger, POLICY,
                TimeProvider.fixed(T0), 2);
        restarted.dispatchDue();
        assertThat(errands.appliedLabels()).hasSize(40);
        assertThat(errands.appliedLabels().subList(20, 40)).containsExactlyElementsOf(
                java.util.stream.IntStream.range(0, 20).mapToObj(i -> "restart-" + i).toList());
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
    @DisplayName("batch-size 必须 >= 1；空端口引用与缺失败账在构造期一律拒绝")
    void constructorGuards() {
        TimeProvider time = TimeProvider.fixed(T0);
        assertThatThrownBy(() -> new CommerceTimeoutDispatcher(null, errands, ledger, POLICY, time, 50))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CommerceTimeoutDispatcher(trades, null, ledger, POLICY, time, 50))
                .isInstanceOf(NullPointerException.class);
        // 失败账是必填而非可选：可选的失败账会静默退化成"旧的无上界重试"（P1-4 要消灭的状态）
        assertThatThrownBy(() -> new CommerceTimeoutDispatcher(trades, errands, null, POLICY, time, 50))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CommerceTimeoutDispatcher(trades, errands, ledger, null, time, 50))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CommerceTimeoutDispatcher(trades, errands, ledger, POLICY, null, 50))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CommerceTimeoutDispatcher(trades, errands, ledger, POLICY, time, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(dispatcher.batchSize()).isEqualTo(2);
    }

    @Test
    @DisplayName("P1-4 退避口径自校验：maxAttempts>=1、两个间隔为正、死信间隔不得小于普通退避")
    void failurePolicyGuards() {
        assertThatThrownBy(() -> new TimeoutFailureLedger.Policy(0, Duration.ofMinutes(1), Duration.ofHours(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TimeoutFailureLedger.Policy(3, Duration.ZERO, Duration.ofHours(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TimeoutFailureLedger.Policy(3, Duration.ofMinutes(1), Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        // 死信必须更慢：否则 DEAD_LETTER 只是换了个名字的每轮硬撞
        assertThatThrownBy(() -> new TimeoutFailureLedger.Policy(3, Duration.ofHours(2), Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("P1-4 失败即记账：同一僵尸不再每轮硬撞，第二批直接跳过它")
    void failingTaskIsRecordedThenBackedOffInsteadOfHammered() {
        trades.queue(TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT, "bad");
        trades.queue(TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT, "good");
        trades.failTask("bad");
        PublicId bad = trades.idOf("bad");
        PublicId good = trades.idOf("good");

        dispatcher.dispatchDue();
        assertThat(trades.appliedLabels()).containsExactly("good");
        assertThat(ledger.attemptsOf(bad)).isEqualTo(1);
        assertThat(ledger.lastFailure(bad).timeoutKind()).isEqualTo("PAYMENT_TIMEOUT");
        assertThat(ledger.lastFailure(bad).aggregateType().column()).isEqualTo("secondhand_order");
        assertThat(ledger.lastFailure(bad).errorClass()).isEqualTo("IllegalStateException");
        assertThat(ledger.cleared()).as("成功的那条被清账").containsExactly(good.value());

        // 退避未到：第二批绝不能再撞一次——这正是"僵尸永久占据每轮配额"被切断的地方
        dispatcher.dispatchDue();
        assertThat(trades.appliedLabels()).containsExactly("good", "good");
        assertThat(ledger.attemptsOf(bad)).as("退避期内不再记第二次失败").isEqualTo(1);
    }

    @Test
    @DisplayName("P1-4 退避耗尽转死信，并且死信之后仍会低频重放（不是永久丢弃）")
    void deadLetterAfterMaxAttemptsAndStillReplayedLater() {
        trades.queue(TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT, "zombie");
        trades.failTask("zombie");
        PublicId zombie = trades.idOf("zombie");

        dispatcher.dispatchDue();
        assertThat(ledger.attemptsOf(zombie)).isEqualTo(1);
        assertThat(ledger.deadLettered()).as("未达上限不转死信").isEmpty();

        for (int round = 0; round < POLICY.maxAttempts() - 1; round++) {
            ledger.expireBackoff();
            dispatcher.dispatchDue();
        }
        assertThat(ledger.attemptsOf(zombie)).isEqualTo(POLICY.maxAttempts());
        assertThat(ledger.deadLettered()).as("达上限转死信（供告警读数）").containsExactly(zombie.value());

        // 死信仍是"退避中的一种"：时间到了还会再试一次——账户解冻/骑手解封这类失败要能自愈
        ledger.expireBackoff();
        dispatcher.dispatchDue();
        assertThat(ledger.attemptsOf(zombie)).isEqualTo(POLICY.maxAttempts() + 1);
    }

    @Test
    @DisplayName("P1-4 空 Optional 是条件已不满足的干净跳过，不得记成失败")
    void emptyApplyResultIsACleanSkipNotAFailure() {
        trades.queue(TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT, "noop");
        trades.noopTask("noop");

        dispatcher.dispatchDue();

        assertThat(trades.appliedLabels()).isEmpty();
        assertThat(ledger.recordedIds())
                .as("把干净跳过当失败会让正常单据在账上留下永不消失的退避记录").isEmpty();
        assertThat(ledger.cleared()).isEmpty();
    }

    @Test
    @DisplayName("P1-4 失败账自身读取故障时放行整页：宁可多撞一次，不可整批漏处理资金单据")
    void ledgerReadFailureFailsOpen() {
        trades.queue(TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT, "any");
        ledger.failReads = true;

        dispatcher.dispatchDue();

        assertThat(trades.appliedLabels()).containsExactly("any");
    }

    @Test
    @DisplayName("P1-4 失败账写入故障不得掩盖原始失败，也不得中断本批")
    void ledgerWriteFailureDoesNotBreakTheBatch() {
        trades.queue(TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT, "bad");
        trades.queue(TradeApplicationService.TimeoutKind.PAYMENT_TIMEOUT, "good");
        trades.failTask("bad");
        ledger.failWrites = true;

        dispatcher.dispatchDue();

        assertThat(trades.appliedLabels()).as("记账失败不影响同批其它任务").containsExactly("good");
    }

    // ------------------------------------------------------------------ 失败账假体

    /**
     * 脚本化失败账：只建模调度器看得见的三件事——记一次失败会推进退避（该 id 进入 notDue）、
     * 达上限进死信、成功清账。真实的时间推进由 {@link #expireBackoff()} 显式表达，
     * 免得用真实时钟让断言与机器速度耦合。
     */
    private static final class RecordingLedger implements TimeoutFailureLedger {

        private final Map<String, Integer> attempts = new LinkedHashMap<>();
        private final Map<String, Failure> failures = new LinkedHashMap<>();
        private final Set<String> notDue = new LinkedHashSet<>();
        private final Set<String> deadLettered = new LinkedHashSet<>();
        private final Set<String> cleared = new LinkedHashSet<>();
        boolean failReads;
        boolean failWrites;

        void expireBackoff() {
            notDue.clear();
        }

        int attemptsOf(PublicId orderId) {
            return attempts.getOrDefault(orderId.value(), 0);
        }

        Failure lastFailure(PublicId orderId) {
            return failures.get(orderId.value());
        }

        Set<String> deadLettered() {
            return deadLettered;
        }

        Set<String> cleared() {
            return cleared;
        }

        Set<String> recordedIds() {
            return attempts.keySet();
        }

        @Override
        public int recordFailure(Failure failure, Policy policy) {
            if (failWrites) {
                throw new IllegalStateException("注入的失败账写入失败");
            }
            String label = failure.aggregateId().value();
            failures.put(label, failure);
            int next = attempts.merge(label, 1, Integer::sum);
            notDue.add(label);
            if (next >= policy.maxAttempts()) {
                deadLettered.add(label);
            }
            return next;
        }

        @Override
        public void clear(String timeoutKind, AggregateType aggregateType, PublicId aggregateId) {
            cleared.add(aggregateId.value());
            attempts.remove(aggregateId.value());
            failures.remove(aggregateId.value());
            notDue.remove(aggregateId.value());
            deadLettered.remove(aggregateId.value());
        }

        @Override
        public Set<PublicId> notDue(String timeoutKind, AggregateType aggregateType,
                                    Collection<PublicId> candidates, Instant now) {
            if (failReads) {
                throw new IllegalStateException("注入的失败账读取失败");
            }
            Set<PublicId> blocked = new LinkedHashSet<>();
            for (PublicId candidate : candidates) {
                if (notDue.contains(candidate.value())) {
                    blocked.add(candidate);
                }
            }
            return blocked;
        }

        @Override
        public int deadLetterCount() {
            return deadLettered.size();
        }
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
        String noopLabel;
        boolean failScan;

        void queue(Kind kind, String label) {
            PublicId orderId = PublicId.random();
            labelsByOrderId.put(orderId.value(), label);
            pending.computeIfAbsent(kind, ignored -> new ArrayList<>()).add(task(orderId));
        }

        void failTask(String label) {
            failLabel = label;
        }

        /** 应用服务对"条件已不满足"的干净跳过：返回空 Optional，不是失败。 */
        void noopTask(String label) {
            noopLabel = label;
        }

        /** 按入队标签回查订单 ID（断言失败账、清账时要用真实 ID 而不是标签）。 */
        PublicId idOf(String label) {
            return labelsByOrderId.entrySet().stream()
                    .filter(entry -> entry.getValue().equals(label))
                    .map(entry -> PublicId.parse(entry.getKey()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("没有入队过该标签: " + label));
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

        /**
         * 真实 {@code applyTimeout} 的返回值语义：**非空** = 条件复核通过并真正推进了状态，
         * **空** = 条件已不满足的干净跳过（多副本 CAS 落败也走这条）。
         *
         * <p>返回 {@code Optional<Boolean>} 是为了让子类能 {@code map} 成各自的聚合类型；
         * 注意 {@code map} 的映射函数**不得返回 null**——那会被 {@code Optional} 折成 empty，
         * 于是"成功"被伪装成"干净跳过"，调度器的"成功即清账"分支永远不会被走到。
         */
        Optional<Boolean> apply(Task task, String traceId) {
            String label = labelsByOrderId.getOrDefault(orderIdOf(task), orderIdOf(task));
            if (failLabel != null && failLabel.equals(label)) {
                throw new IllegalStateException("注入的任务失败: " + label);
            }
            if (noopLabel != null && noopLabel.equals(label)) {
                return Optional.empty();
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
            // 推进成功必须返回非空聚合：调度器据此清账，返回空会被读成"条件已不满足"。
            return apply(task, traceId).map(ignored -> minimalOrder(task.orderId()));
        }

        /** 最小可构造的真实聚合（调度器只消费 Optional 的空/非空，不消费聚合内容）。 */
        private static SecondhandOrder minimalOrder(PublicId orderId) {
            return SecondhandOrder.open(new SecondhandOrder.NewOrder(orderId, 42L,
                    "S" + orderId.value().substring(0, 13), PublicId.random(), PublicId.random(),
                    PublicId.random(), "测试商品", Money.ofCnyMinor(1_000), Instant.EPOCH, null, null));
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
            // 同上：非空 = 真正推进，空 = 干净跳过。
            return apply(task, traceId).map(ignored -> minimalOrder(task.orderId()));
        }

        /** 最小可构造的真实聚合（调度器只消费 Optional 的空/非空，不消费聚合内容）。 */
        private static ErrandOrder minimalOrder(PublicId orderId) {
            return ErrandOrder.open(new ErrandOrder.NewErrandOrder(orderId, 42L,
                    "E" + orderId.value().substring(0, 13), PublicId.random(), PublicId.random(), 1, 800,
                    Instant.EPOCH, Instant.EPOCH.plusSeconds(3_600), "一号宿舍楼", "图书馆",
                    "CATERING", null, null, Money.ofCnyMinor(1_000), EVIDENCE_POLICY, Instant.EPOCH));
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
