package com.feige.service.ai;

import com.feige.service.domain.content.service.ContentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

/**
 * AI 内容审核服务
 * <p>
 * 流程:
 * 1. 用户发帖 → RabbitMQ → AI 审核服务
 * 2. AI 审核内容 (文本分类/命名实体识别/意图识别)
 * 3. 审核结果:
 *    - 通过 → 发布帖子
 *    - 待人工 → 加入人工审核队列
 *    - 拒绝 → 通知用户
 * </p>
 */
@Slf4j
@Service
public class AIContentModerationService {

    @Autowired
    private AIModerationClient aiClient;

    @Autowired
    private ContentService contentService;

    @Autowired
    private RedisTemplate<String, Object> redisTemplate;

    private static final String MANUAL_REVIEW_QUEUE_KEY = "feige:review:manual:queue";

    /**
     * 监听内容审核队列
     */
    @RabbitListener(queues = "feige.ai.content.moderation.queue")
    public void moderateContent(ContentModerationTask task) {
        log.info("AI 内容审核开始: contentId={} | userId={}", task.getContentId(), task.getUserId());

        try {
            ModerationResult result = aiClient.moderate(task.getContent(), task.getContentType());

            switch (result.getDecision()) {
                case APPROVED -> {
                    log.info("AI 审核通过: contentId={}", task.getContentId());
                    // 审核通过: 将帖子状态改为正常 (state=0)
                    try {
                        contentService.updateContentState(String.valueOf(task.getContentId()), 0);
                    } catch (Exception e) {
                        log.error("审核通过后更新帖子状态失败: contentId={}", task.getContentId(), e);
                    }
                }
                case NEED_REVIEW -> {
                    log.info("AI 审核待人工: contentId={} | reason={}", task.getContentId(), result.getReason());
                    // 加入人工审核队列 (Redis List)
                    try {
                        redisTemplate.opsForList().leftPush(MANUAL_REVIEW_QUEUE_KEY, task.getContentId());
                    } catch (Exception e) {
                        log.error("加入人工审核队列失败: contentId={}", task.getContentId(), e);
                    }
                }
                case REJECTED -> {
                    log.warn("AI 审核拒绝: contentId={} | reason={}", task.getContentId(), result.getReason());
                    // 将帖子状态改为下架 (state=2)
                    try {
                        contentService.updateContentState(String.valueOf(task.getContentId()), 2);
                    } catch (Exception e) {
                        log.error("审核拒绝后更新帖子状态失败: contentId={}", task.getContentId(), e);
                    }
                    // 通知用户 (通过 Redis pub/sub 或直接写消息表)
                    notifyUser(task.getUserId(), "您的帖子因「" + result.getReason() + "」被拒绝，请修改后重新发布");
                }
            }
        } catch (Exception e) {
            log.error("AI 内容审核异常: contentId={} | error={}", task.getContentId(), e.getMessage(), e);
            // 审核异常时, 默认通过, 人工后续排查
            try {
                contentService.updateContentState(String.valueOf(task.getContentId()), 0);
            } catch (Exception ex) {
                log.error("异常降级后更新帖子状态失败: contentId={}", task.getContentId(), ex);
            }
        }
    }

    /**
     * 同步审核接口 (用于评论等实时性要求高的场景)
     */
    public ModerationResult moderateSync(String content, String contentType) {
        return aiClient.moderate(content, contentType);
    }

    /**
     * 通知用户 (简单实现: 写入 Redis 通知队列, 由 NotificationConsumer 消费)
     */
    private void notifyUser(Long userId, String message) {
        try {
            redisTemplate.convertAndSend("feige:notification:user:" + userId, message);
        } catch (Exception e) {
            log.warn("发送用户通知失败: userId={} | error={}", userId, e.getMessage());
        }
    }
}
