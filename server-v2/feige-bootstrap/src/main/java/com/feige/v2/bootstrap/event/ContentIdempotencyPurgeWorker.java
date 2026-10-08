package com.feige.v2.bootstrap.event;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.content.port.IdempotentCommandRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 内容命令幂等记录的保留期回收循环（论坛 P1-14）。
 *
 * <p>{@code idempotency_record} 每次发布/转发/编辑/删除都落一行占位（保留期默认 7 天，
 * {@code V2ContentConfiguration} 只写 {@code expires_at} 从不消费）——此前没有任何 worker
 * 按 {@code expires_at} 清理，表按写操作量线性膨胀无上界。本壳照
 * {@code ImRetentionDestroyWorker} 的薄壳纪律：调度在这里，删除在端口实现里（单条 DELETE），
 * 失败 ERROR 日志后下一轮重试。
 *
 * <p>口径：只删 {@code expires_at < now} 的行，保留期内的重放窗口绝不动；
 * 删除行数 &gt; 0 才打 INFO，静默空轮不打日志刷屏。
 */
public final class ContentIdempotencyPurgeWorker {

    private static final Logger log = LoggerFactory.getLogger(ContentIdempotencyPurgeWorker.class);

    private final IdempotentCommandRepository idempotency;

    public ContentIdempotencyPurgeWorker(IdempotentCommandRepository idempotency) {
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
    }

    /** 固定延迟轮询（默认 1 小时一轮，启动后 5 分钟首跑），上一轮完成才开始下一轮。 */
    @Scheduled(fixedDelayString = "${feige.v2.content.idempotency-purge.interval-ms:3600000}",
            initialDelayString = "${feige.v2.content.idempotency-purge.initial-delay-ms:300000}")
    public void purgeExpiredRecords() {
        try {
            int purged = idempotency.purgeExpired(Instant.now());
            if (purged > 0) {
                log.info("内容幂等记录回收：清理过期占位 {} 行", purged);
            }
        } catch (RuntimeException failure) {
            log.error("内容幂等记录回收失败，下一轮重试", failure);
        }
    }
}
