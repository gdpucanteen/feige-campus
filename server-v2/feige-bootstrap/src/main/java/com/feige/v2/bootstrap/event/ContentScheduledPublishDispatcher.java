package com.feige.v2.bootstrap.event;

import java.util.List;
import java.util.Objects;

import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.domain.Content;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 定时发布到期扫描（过审持有模型，V54）。
 *
 * <p>作者带 {@code scheduledAt} 的内容在审核通过但未到点时<b>保持 UNDER_REVIEW</b>
 * （UNDER_REVIEW 天然不可见：feed/搜索/详情等读路径零改动），审批时登记
 * {@code publish_at = max(审批时刻, scheduledAt)}；到点由本调度器经
 * {@code applyScheduledPublish} 翻 PUBLISHED 并完成索引/通知/缓存同步。
 *
 * <p>调度纪律（与 {@code CommerceTimeoutDispatcher} 同口径）：
 * <ul>
 *   <li>{@code fixedDelay} 保证同进程内上一批完成才开始下一批；多副本重复扫描由
 *       {@code applyScheduledPublish} 的条件 CAS 裁决——条件不满足（提前手动发布、驳回重提、
 *       人工已处理）得到干净跳过，绝不把迟到扫描覆盖到新状态上；</li>
 *   <li>每轮最多处理 {@code batch-size} 条，正常情况下远到不了这里。</li>
 * </ul>
 */
public final class ContentScheduledPublishDispatcher {

    private static final Logger log = LoggerFactory.getLogger(ContentScheduledPublishDispatcher.class);

    /** 内容侧定时发布用例的结构子集：两个签名与 {@link ContentApplicationService} 逐一对应。 */
    public interface ScheduledPublishes {

        List<ContentApplicationService.ScheduledPublishTask> dueScheduledPublishes(int limit);

        java.util.Optional<Content> applyScheduledPublish(
                ContentApplicationService.ScheduledPublishTask task, String traceId);

        static ScheduledPublishes of(ContentApplicationService service) {
            Objects.requireNonNull(service, "service");
            return new ScheduledPublishes() {
                @Override
                public List<ContentApplicationService.ScheduledPublishTask> dueScheduledPublishes(int limit) {
                    return service.dueScheduledPublishes(limit);
                }

                @Override
                public java.util.Optional<Content> applyScheduledPublish(
                        ContentApplicationService.ScheduledPublishTask task, String traceId) {
                    return service.applyScheduledPublish(task, traceId);
                }
            };
        }
    }

    private final ScheduledPublishes publishes;
    private final int batchSize;

    public ContentScheduledPublishDispatcher(ScheduledPublishes publishes, int batchSize) {
        this.publishes = Objects.requireNonNull(publishes, "publishes");
        if (batchSize < 1) {
            throw new IllegalArgumentException("定时发布扫描 batch-size 必须 >= 1");
        }
        this.batchSize = batchSize;
    }

    /** 单轮批量（{@code feige.v2.content.scheduled-publish.batch-size}），日志与排障用。 */
    public int batchSize() {
        return batchSize;
    }

    /** 扫描到期的过审持有内容并逐条发布。 */
    @Scheduled(fixedDelayString = "${feige.v2.content.scheduled-publish.poll-interval:30s}",
            initialDelayString = "${feige.v2.content.scheduled-publish.initial-delay-ms:60000}")
    public void dispatchDue() {
        List<ContentApplicationService.ScheduledPublishTask> due = publishes.dueScheduledPublishes(batchSize);
        if (due.isEmpty()) {
            return;
        }
        int flipped = 0;
        for (ContentApplicationService.ScheduledPublishTask task : due) {
            try {
                if (publishes.applyScheduledPublish(task,
                        "scheduled-publish-" + task.contentId().value()).isPresent()) {
                    flipped += 1;
                }
            } catch (RuntimeException failure) {
                // 单条失败不拖垮整轮：下一轮按同一谓词重新扫到它（条件已不满足的单据干净跳过）。
                log.error("定时发布到期处理失败 content={}", task.contentId().value(), failure);
            }
        }
        if (flipped > 0) {
            log.info("定时发布到期 pass: flipped={} scanned={}", flipped, due.size());
        }
    }
}
