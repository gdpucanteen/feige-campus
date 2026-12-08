package com.feige.v2.bootstrap.event;

import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandOrderImageRetentionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** Releases expired order snapshot image references while preserving media objects for the media lifecycle. */
public final class SecondhandOrderImageRetentionWorker {

    private static final Logger log = LoggerFactory.getLogger(SecondhandOrderImageRetentionWorker.class);
    private static final int BATCH_SIZE = 100;

    private final SecondhandOrderImageRetentionService retention;

    public SecondhandOrderImageRetentionWorker(SecondhandOrderImageRetentionService retention) {
        this.retention = Objects.requireNonNull(retention, "retention");
    }

    @Scheduled(fixedDelayString = "${feige.v2.commerce.order-image-retention.interval-ms:3600000}",
            initialDelayString = "${feige.v2.commerce.order-image-retention.initial-delay-ms:300000}")
    public void releaseExpiredReferences() {
        try {
            int released = retention.releaseDueImageReferences(java.time.Instant.now(), BATCH_SIZE);
            if (released > 0) {
                log.info("二手订单图片保全到期：释放 {} 个订单快照图片引用，媒体对象交由现有回收流程判定", released);
            }
        } catch (RuntimeException failure) {
            log.error("二手订单图片保全到期处理失败，下一轮按同一条件重试", failure);
        }
    }
}
