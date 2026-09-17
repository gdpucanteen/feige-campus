package com.feige.service.ai;

import com.feige.common.enums.ContentState;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.ContentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * P0-6: 人工审核队列消费闭环
 * <p>
 * AI 审核判定"待人工"或审核异常时，contentId 会进入 Redis 队列 feige:review:manual:queue。
 * 此前该队列只进不出，无任何消费端，异常内容可能永远无人处理。
 * 本 worker 定期消费队列，兜底确保帖子处于"待审核"状态（contentState=2），
 * 使其出现在管理后台"内容审核"列表中，形成人审闭环。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ManualReviewQueueWorker {

    private static final String MANUAL_REVIEW_QUEUE_KEY = "feige:review:manual:queue";
    /** 单轮最大处理量，防止异常积压导致长时间占用 */
    private static final int MAX_BATCH = 200;

    private final RedisTemplate<String, Object> redisTemplate;
    private final ContentService contentService;

    @Scheduled(fixedDelay = 300_000, initialDelay = 60_000)
    public void drainManualReviewQueue() {
        int processed = 0;
        try {
            while (processed < MAX_BATCH) {
                Object item = redisTemplate.opsForList().rightPop(MANUAL_REVIEW_QUEUE_KEY);
                if (item == null) {
                    break;
                }
                processed++;
                String contentId = String.valueOf(item);
                try {
                    Content content = contentService.getById(contentId);
                    if (content == null) {
                        // 帖子已删除，直接出队丢弃
                        continue;
                    }
                    if (content.getContentState() == ContentState.NORMAL.getCode()) {
                        // 入队时状态更新曾失败，兜底置为待审核，进入管理端审核列表
                        contentService.updateContentState(contentId, ContentState.PENDING_REVIEW.getCode());
                        log.info("人工审核队列兜底: contentId={} 置为待审核", contentId);
                    }
                } catch (Exception e) {
                    log.warn("人工审核队列单条处理失败: contentId={}, error={}", contentId, e.getMessage());
                }
            }
        } catch (Exception e) {
            log.error("消费人工审核队列失败: {}", e.getMessage());
        }
        if (processed > 0) {
            log.info("人工审核队列消费完成: processed={}", processed);
        }
    }
}
