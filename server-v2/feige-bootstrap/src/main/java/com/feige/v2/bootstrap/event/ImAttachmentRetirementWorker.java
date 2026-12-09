package com.feige.v2.bootstrap.event;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.media.MediaApplicationService.MessageAttachmentRetirement;
import com.feige.v2.social.port.ImRetentionPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 消费消息销毁事务留下的附件回收任务；引用绑定锁协议完成前不注册自动调度。 */
public final class ImAttachmentRetirementWorker {
    private static final Logger log = LoggerFactory.getLogger(ImAttachmentRetirementWorker.class);
    private static final Duration LEASE = Duration.ofMinutes(5);
    private static final int BATCH_SIZE = 100;

    private final ImRetentionPort retention;
    private final MediaApplicationService media;
    private final TimeProvider time;

    public ImAttachmentRetirementWorker(ImRetentionPort retention, MediaApplicationService media, TimeProvider time) {
        this.retention = Objects.requireNonNull(retention);
        this.media = Objects.requireNonNull(media);
        this.time = Objects.requireNonNull(time);
    }

    public void runOnce() {
        Instant now = time.now();
        var tasks = retention.claimAttachmentRetirements(now, LEASE, BATCH_SIZE);
        for (var task : tasks) {
            try {
                var result = media.prepareMessageAttachmentRetirement(task.tenantId(), task.mediaId());
                if (result != MessageAttachmentRetirement.MISSING
                        && (result != MessageAttachmentRetirement.RETIRED || media.reclaimRetired(task.mediaId()) != 1)) {
                    defer(task, time.now());
                    continue;
                }
                if (!retention.completeAttachmentRetirement(task.messageId(), task.token(), time.now())) {
                    log.warn("IM attachment retirement lease lost messageId={}", task.messageId());
                    continue;
                }
            } catch (RuntimeException failure) {
                defer(task, time.now());
                log.warn("IM attachment retirement failed; task deferred messageId={} mediaId={}",
                        task.messageId(), task.mediaId(), failure);
            }
        }
    }

    private void defer(ImRetentionPort.AttachmentRetirement task, Instant now) {
        long minutes = Math.min(24 * 60L, 5L << Math.min(task.attempts() - 1, 9));
        try {
            if (!retention.deferAttachmentRetirement(task.messageId(), task.token(), now,
                    Duration.ofMinutes(minutes))) {
                log.warn("IM attachment retirement defer lease lost messageId={}", task.messageId());
            }
        } catch (RuntimeException failure) {
            log.warn("IM attachment retirement defer failed messageId={}", task.messageId(), failure);
        }
    }
}
