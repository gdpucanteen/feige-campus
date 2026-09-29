package com.feige.v2.bootstrap.event;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.kernel.pagination.CursorPage;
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
 *       {@code applyTimeout} 的条件 CAS 裁决——落败方得到空 Optional，不会双关单/双退款。</li>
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
    private final int batchSize;

    public CommerceTimeoutDispatcher(TradeTimeouts trades, ErrandTimeouts errands, int batchSize) {
        this.trades = Objects.requireNonNull(trades, "trades");
        this.errands = Objects.requireNonNull(errands, "errands");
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
    public void dispatchDue() {
        for (TradeApplicationService.TimeoutKind kind : TradeApplicationService.TimeoutKind.values()) {
            drainSecondhand(kind);
        }
        for (ErrandApplicationService.TimeoutKind kind : ErrandApplicationService.TimeoutKind.values()) {
            drainErrand(kind);
        }
    }

    private void drainSecondhand(TradeApplicationService.TimeoutKind kind) {
        String traceId = "timeout-" + kind.name().toLowerCase(java.util.Locale.ROOT);
        String cursor = null;
        int handled = 0;
        try {
            for (int page = 0; page < MAX_PAGES_PER_KIND; page++) {
                CursorPage<TradeApplicationService.TimeoutTask> batch =
                        trades.dueTimeouts(kind, new TradeApplicationService.ScanQuery(cursor, batchSize));
                for (TradeApplicationService.TimeoutTask task : batch.items()) {
                    handled += applyQuietly(task.orderId().value(), kind.name(),
                            () -> trades.applyTimeout(task, traceId).isPresent());
                }
                if (!batch.hasMore()) {
                    break;
                }
                cursor = batch.nextCursor();
            }
        } catch (RuntimeException ex) {
            log.error("二手超时扫描中断 kind={}：下一轮按同一谓词重扫", kind, ex);
        }
        if (handled > 0) {
            log.info("二手超时任务处理完成 kind={} handled={}", kind, handled);
        }
    }

    private void drainErrand(ErrandApplicationService.TimeoutKind kind) {
        String traceId = "timeout-" + kind.name().toLowerCase(java.util.Locale.ROOT);
        String cursor = null;
        int handled = 0;
        try {
            for (int page = 0; page < MAX_PAGES_PER_KIND; page++) {
                CursorPage<ErrandApplicationService.TimeoutTask> batch =
                        errands.dueTimeouts(kind, new ErrandApplicationService.ScanQuery(cursor, batchSize));
                for (ErrandApplicationService.TimeoutTask task : batch.items()) {
                    handled += applyQuietly(task.orderId().value(), kind.name(),
                            () -> errands.applyTimeout(task, traceId).isPresent());
                }
                if (!batch.hasMore()) {
                    break;
                }
                cursor = batch.nextCursor();
            }
        } catch (RuntimeException ex) {
            log.error("跑腿超时扫描中断 kind={}：下一轮按同一谓词重扫", kind, ex);
        }
        if (handled > 0) {
            log.info("跑腿超时任务处理完成 kind={} handled={}", kind, handled);
        }
    }

    /** 单任务失败只记日志：坏数据不得阻塞同批其它任务，也不得让调度线程死掉。 */
    private int applyQuietly(String orderId, String kind, Supplier<Boolean> apply) {
        try {
            return apply.get() ? 1 : 0;
        } catch (RuntimeException ex) {
            log.error("超时任务处理失败 kind={} order={}：保持原状，下一轮重扫", kind, orderId, ex);
            return 0;
        }
    }
}
