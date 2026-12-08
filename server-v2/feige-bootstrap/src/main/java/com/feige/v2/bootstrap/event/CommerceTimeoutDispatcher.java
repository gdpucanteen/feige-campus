package com.feige.v2.bootstrap.event;

import java.util.List;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.TimeoutFailureLedger;
import com.feige.v2.commerce.port.TimeoutFailureLedger.AggregateType;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 交易/跑腿超时任务分发循环：轮询 {@code dueTimeouts} 的到期游标，逐条回调 {@code applyTimeout}。
 *
 * <p>在此之前二手与跑腿的超时用例（未付款关单、发货超时取消、自动确认收货、退款自动审核、
 * 结算命令重投）只有服务层实现、没有生产调度器——订单会永远停在中间态并占住库存。
 * 本类与 {@link OutboxDispatcher}/{@link MoneyJobDispatcher} 同款刻意薄壳：
 * 条件复核、CAS、幂等与审计全在两个应用服务里，这里不复制任何一条规则。
 *
 * <p>依赖走 {@link TradeTimeouts}/{@link ErrandTimeouts} 两个窄端口（服务侧静态适配器接线），
 * 编排语义因此可以在纯单测里被驱动。
 *
 * <p>纪律：
 * <ul>
 *   <li>单个任务失败不影响同批其它任务，也不影响下一类：降级为 ERROR 日志后继续，
 *       下一轮按同一谓词重新扫到它（{@code applyTimeout} 对条件已不满足的单据干净跳过）；</li>
 *   <li>每类每轮最多翻 {@code MAX_PAGES_PER_KIND} 页，防止"游标一直 hasMore"的异常数据把调度线程占死；</li>
 *   <li>{@code fixedDelay} 保证同进程内上一批完成才开始下一批；多副本重复扫描由
 *       {@code applyTimeout} 的条件 CAS 裁决——落败方得到空 Optional，不会双关单/双退款；</li>
 *   <li><b>失败账（P1-4）</b>：单任务异常不再只是"记一行日志、下一轮再来"，而是经
 *       {@link TimeoutFailureLedger} 记一次失败并推进退避——未达上限按下一次重试时刻跳过、
 *       达上限转死信并打 ERROR。没有这一层，确定性失败的单据会每 30 秒硬撞一次、永不停止，
 *       而且**永远没有终点也没有读数**（"下一轮重扫"是瞬时故障的容错，不是永久失败的出口）。
 *       注意 {@code applyTimeout} 返回空 Optional 是"条件已不满足"的干净跳过，**不是失败**，
 *       因此不计入失败账——把它当失败会让正常完成的单据在账上留下一条永不消失的退避记录。</li>
 * </ul>
 */
public final class CommerceTimeoutDispatcher {

    private static final Logger log = LoggerFactory.getLogger(CommerceTimeoutDispatcher.class);

    /** 每类每轮最多翻的游标页数：防御性上限，正常情况下远到不了这里。 */
    private static final int MAX_PAGES_PER_KIND = 10;

    /** 二手侧超时用例的结构子集：两个签名与 {@code TradeApplicationService} 逐一对应。 */
    public interface TradeTimeouts {

        CursorPage<TradeApplicationService.TimeoutTask> dueTimeouts(TradeApplicationService.TimeoutKind kind,
                                                                    TradeApplicationService.ScanQuery query);

        Optional<SecondhandOrder> applyTimeout(TradeApplicationService.TimeoutTask task, String traceId);

        static TradeTimeouts of(TradeApplicationService service) {
            Objects.requireNonNull(service, "service");
            return new TradeTimeouts() {
                @Override
                public CursorPage<TradeApplicationService.TimeoutTask> dueTimeouts(
                        TradeApplicationService.TimeoutKind kind, TradeApplicationService.ScanQuery query) {
                    return service.dueTimeouts(kind, query);
                }

                @Override
                public Optional<SecondhandOrder> applyTimeout(TradeApplicationService.TimeoutTask task,
                                                              String traceId) {
                    return service.applyTimeout(task, traceId);
                }
            };
        }
    }

    /** 跑腿侧超时用例的结构子集：两个签名与 {@code ErrandApplicationService} 逐一对应。 */
    public interface ErrandTimeouts {

        CursorPage<ErrandApplicationService.TimeoutTask> dueTimeouts(ErrandApplicationService.TimeoutKind kind,
                                                                     ErrandApplicationService.ScanQuery query);

        Optional<ErrandOrder> applyTimeout(ErrandApplicationService.TimeoutTask task, String traceId);

        static ErrandTimeouts of(ErrandApplicationService service) {
            Objects.requireNonNull(service, "service");
            return new ErrandTimeouts() {
                @Override
                public CursorPage<ErrandApplicationService.TimeoutTask> dueTimeouts(
                        ErrandApplicationService.TimeoutKind kind, ErrandApplicationService.ScanQuery query) {
                    return service.dueTimeouts(kind, query);
                }

                @Override
                public Optional<ErrandOrder> applyTimeout(ErrandApplicationService.TimeoutTask task,
                                                          String traceId) {
                    return service.applyTimeout(task, traceId);
                }
            };
        }
    }

    private final TradeTimeouts trades;
    private final ErrandTimeouts errands;
    private final TimeoutFailureLedger ledger;
    private final TimeoutFailureLedger.Policy failurePolicy;
    private final TimeProvider time;
    private final int batchSize;
    // 持续风险不会因一次 apply 消失。预算耗尽后跨轮续页，避免头部十页长期挡住后面的订单。
    // 到尾部后重新从头复核；进程重启从头开始，依靠业务 CAS/幂等安全重放。
    private final Map<TradeApplicationService.TimeoutKind, String> tradeCursors =
            new EnumMap<>(TradeApplicationService.TimeoutKind.class);
    private final Map<ErrandApplicationService.TimeoutKind, String> errandCursors =
            new EnumMap<>(ErrandApplicationService.TimeoutKind.class);

    public CommerceTimeoutDispatcher(TradeTimeouts trades, ErrandTimeouts errands, TimeoutFailureLedger ledger,
                                     TimeoutFailureLedger.Policy failurePolicy, TimeProvider time, int batchSize) {
        this.trades = Objects.requireNonNull(trades, "trades");
        this.errands = Objects.requireNonNull(errands, "errands");
        // 刻意必填：可选的失败账会静默退化成"旧的无上界重试"，而那正是 P1-4 要消灭的状态。
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.failurePolicy = Objects.requireNonNull(failurePolicy, "failurePolicy");
        this.time = Objects.requireNonNull(time, "time");
        if (batchSize < 1) {
            throw new IllegalArgumentException("超时扫描 batch-size 必须 >= 1");
        }
        this.batchSize = batchSize;
    }

    /** 单轮批量（{@code feige.v2.commerce.timeout.batch-size}），日志与排障用。 */
    public int batchSize() {
        return batchSize;
    }

    /** 逐类扫描二手 + 跑腿的全部超时任务并逐条处理。 */
    @Scheduled(fixedDelayString = "${feige.v2.commerce.timeout.poll-interval:30s}")
    public synchronized void dispatchDue() {
        for (TradeApplicationService.TimeoutKind kind : TradeApplicationService.TimeoutKind.values()) {
            drainSecondhand(kind);
        }
        for (ErrandApplicationService.TimeoutKind kind : ErrandApplicationService.TimeoutKind.values()) {
            drainErrand(kind);
        }
    }

    private void drainSecondhand(TradeApplicationService.TimeoutKind kind) {
        String traceId = "timeout-" + kind.name().toLowerCase(java.util.Locale.ROOT);
        String cursor = tradeCursors.get(kind);
        int handled = 0;
        int backedOff = 0;
        try {
            for (int page = 0; page < MAX_PAGES_PER_KIND; page++) {
                CursorPage<TradeApplicationService.TimeoutTask> batch =
                        trades.dueTimeouts(kind, new TradeApplicationService.ScanQuery(cursor, batchSize));
                Set<PublicId> notDue = notDue(kind.name(), AggregateType.SECONDHAND_ORDER,
                        batch.items().stream().map(TradeApplicationService.TimeoutTask::orderId).toList());
                for (TradeApplicationService.TimeoutTask task : batch.items()) {
                    if (notDue.contains(task.orderId())) {
                        backedOff++;
                        continue;
                    }
                    handled += applyQuietly(kind.name(), AggregateType.SECONDHAND_ORDER, task.orderId(),
                            () -> trades.applyTimeout(task, traceId).isPresent());
                }
                if (!batch.hasMore()) {
                    tradeCursors.remove(kind);
                    break;
                }
                cursor = advancingCursor(cursor, batch.nextCursor());
                tradeCursors.put(kind, cursor);
            }
        } catch (RuntimeException ex) {
            log.error("二手超时扫描中断 kind={}：下一轮从最后完成页继续", kind, ex);
        }
        if (handled > 0 || backedOff > 0) {
            log.info("二手超时任务处理完成 kind={} handled={} backedOff={}", kind, handled, backedOff);
        }
    }

    private void drainErrand(ErrandApplicationService.TimeoutKind kind) {
        String traceId = "timeout-" + kind.name().toLowerCase(java.util.Locale.ROOT);
        String cursor = errandCursors.get(kind);
        int handled = 0;
        int backedOff = 0;
        try {
            for (int page = 0; page < MAX_PAGES_PER_KIND; page++) {
                CursorPage<ErrandApplicationService.TimeoutTask> batch =
                        errands.dueTimeouts(kind, new ErrandApplicationService.ScanQuery(cursor, batchSize));
                Set<PublicId> notDue = notDue(kind.name(), AggregateType.ERRAND_ORDER,
                        batch.items().stream().map(ErrandApplicationService.TimeoutTask::orderId).toList());
                for (ErrandApplicationService.TimeoutTask task : batch.items()) {
                    if (notDue.contains(task.orderId())) {
                        backedOff++;
                        continue;
                    }
                    handled += applyQuietly(kind.name(), AggregateType.ERRAND_ORDER, task.orderId(),
                            () -> errands.applyTimeout(task, traceId).isPresent());
                }
                if (!batch.hasMore()) {
                    errandCursors.remove(kind);
                    break;
                }
                cursor = advancingCursor(cursor, batch.nextCursor());
                errandCursors.put(kind, cursor);
            }
        } catch (RuntimeException ex) {
            log.error("跑腿超时扫描中断 kind={}：下一轮从最后完成页继续", kind, ex);
        }
        if (handled > 0 || backedOff > 0) {
            log.info("跑腿超时任务处理完成 kind={} handled={} backedOff={}", kind, handled, backedOff);
        }
    }

    private static String advancingCursor(String current, String next) {
        if (next == null || next.isBlank() || next.equals(current)) {
            throw new IllegalStateException("超时扫描 hasMore=true 但游标未推进");
        }
        return next;
    }

    /**
     * 本页里还没到重试时刻的聚合 ID（退避中或死信待重放），据此跳过。
     *
     * <p>失败账查询本身失败时**返回空集**（本页全跑）：宁可多试一次，也不要因为读数侧故障
     * 把一批待处理的到期单据整批跳过——"漏处理资金单据"比"多撞一次失败"严重得多。
     */
    private Set<PublicId> notDue(String kind, AggregateType aggregateType, List<PublicId> ids) {
        if (ids.isEmpty()) {
            return Set.of();
        }
        try {
            return ledger.notDue(kind, aggregateType, ids, time.now());
        } catch (RuntimeException ex) {
            log.error("超时失败账读取失败，本页不做退避跳过 kind={} aggregateType={}", kind, aggregateType, ex);
            return Set.of();
        }
    }

    /** 单任务失败只记日志 + 记账：坏数据不得阻塞同批其它任务，也不得让调度线程死掉。 */
    private int applyQuietly(String kind, AggregateType aggregateType, PublicId orderId, Supplier<Boolean> apply) {
        try {
            boolean processed = Boolean.TRUE.equals(apply.get());
            if (processed) {
                clearQuietly(kind, aggregateType, orderId);
            }
            return processed ? 1 : 0;
        } catch (RuntimeException ex) {
            recordQuietly(kind, aggregateType, orderId, ex);
            return 0;
        }
    }

    /** 成功即清账；清账失败只影响"下轮还会撞一次退避"，不影响已完成的处理结果。 */
    private void clearQuietly(String kind, AggregateType aggregateType, PublicId orderId) {
        try {
            ledger.clear(kind, aggregateType, orderId);
        } catch (RuntimeException ex) {
            log.error("超时失败账清除失败，该单据下轮仍按退避重试 kind={} aggregate={}", kind, orderId, ex);
        }
    }

    private void recordQuietly(String kind, AggregateType aggregateType, PublicId orderId, RuntimeException ex) {
        try {
            int attempts = ledger.recordFailure(new TimeoutFailureLedger.Failure(kind, aggregateType, orderId,
                    ex.getClass().getSimpleName(), errorCodeOf(ex), ex.getMessage(), time.now()), failurePolicy);
            if (attempts >= failurePolicy.maxAttempts()) {
                log.error("超时任务连续失败 {} 次，已转死信：后续按 {} 低频重放，死信条数见失败账读数 kind={}"
                                + " aggregate={} order={}", attempts, failurePolicy.deadLetterBackoff(), kind,
                        aggregateType.column(), orderId, ex);
            } else {
                log.error("超时任务处理失败（第 {} 次），退避 {} 后重试 kind={} order={}", attempts,
                        failurePolicy.retryBackoff(), kind, orderId, ex);
            }
        } catch (RuntimeException ledgerFailure) {
            // 记账失败不得掩盖原始失败，也不得中断本批；原始失败照旧记日志。
            ex.addSuppressed(ledgerFailure);
            log.error("超时失败账写入失败，本轮未记账（下一轮仍会重扫到）kind={} order={}", kind, orderId, ledgerFailure);
            log.error("超时任务处理失败 kind={} order={}：保持原状，下一轮重扫", kind, orderId, ex);
        }
    }

    /** 领域拒绝带错误码，基础设施异常没有——空字符串会被适配器折成 NULL，不制造假错误码。 */
    private static String errorCodeOf(RuntimeException ex) {
        return ex instanceof V2Exception domain ? domain.errorCode().name() : null;
    }
}
