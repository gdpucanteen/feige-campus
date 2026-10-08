package com.feige.v2.bootstrap.event;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.OutboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * outbox 已投递事件的保留期回收循环（fullaudit-20261006 D-FA-034）。
 *
 * <p>{@code outbox_event} 每笔业务写都落一行（含 LONGBLOB 密文负载），此前 PUBLISHED 后
 * 从不删除——表按业务量线性无界增长，磁盘、备份与恢复窗口同步膨胀。本壳照
 * {@code ContentIdempotencyPurgeWorker} 的薄壳纪律：调度在这里，删除在端口实现里
 * （单条分批 DELETE），失败 ERROR 日志后下一轮重试。
 *
 * <p>口径：只删 PUBLISHED 终态且 {@code published_at < now - retention} 的行；
 * DEAD/FAILED 是死信重放与审计的事实行，绝不在此清理。单批 {@value #BATCH} 行循环到清完，
 * 单轮 {@value #MAX_PER_ROUND} 条封顶——积压再大也放到下一轮，绝不在一轮里无界吞磁盘。
 */
public final class OutboxPurgeWorker {

    private static final Logger log = LoggerFactory.getLogger(OutboxPurgeWorker.class);

    /** 单批 DELETE 行数：批太大锁面与 undo 压力大，批太小循环空转。 */
    static final int BATCH = 500;
    /** 单轮清理上限。 */
    static final int MAX_PER_ROUND = 20_000;

    private final OutboxRepository outbox;
    private final TimeProvider time;
    private final Duration retention;

    public OutboxPurgeWorker(OutboxRepository outbox, TimeProvider time, Duration retention) {
        this.outbox = Objects.requireNonNull(outbox, "outbox");
        this.time = Objects.requireNonNull(time, "time");
        Objects.requireNonNull(retention, "retention");
        if (retention.isZero() || retention.isNegative()) {
            throw new IllegalArgumentException("outbox 保留期必须为正");
        }
        this.retention = retention;
    }

    /** 固定延迟轮询（默认 1 小时一轮，启动后 15 分钟首跑，避开启动高峰）。 */
    @Scheduled(fixedDelayString = "${feige.v2.events.outbox.purge.interval-ms:3600000}",
            initialDelayString = "${feige.v2.events.outbox.purge.initial-delay-ms:900000}")
    public void purgePublishedEvents() {
        try {
            Instant cutoff = time.now().minus(retention);
            int total = 0;
            int batch;
            do {
                batch = outbox.purgePublished(cutoff, BATCH);
                total += batch;
            } while (batch == BATCH && total < MAX_PER_ROUND);
            if (total > 0) {
                log.info("outbox 回收：清理 {} 条 {} 之前已投递的事件", total, cutoff);
            }
        } catch (RuntimeException failure) {
            log.error("outbox 回收失败，下一轮重试", failure);
        }
    }
}
