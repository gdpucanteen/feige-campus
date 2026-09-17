package com.feige.service.ai;

import com.feige.common.enums.ContentState;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.mq.MessageProducer;
import com.feige.service.mq.NotificationMessage;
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

    @Autowired
    private MessageProducer messageProducer;

    // P2-8b: AI 审核驳回扣除信用分 — 可缺省依赖
    @Autowired(required = false)
    private com.feige.service.domain.user.service.UserCreditService userCreditService;

    private static final String MANUAL_REVIEW_QUEUE_KEY = "feige:review:manual:queue";
    // SVC-AI-MOD-02修复: 限制人工审核队列最大长度，防止无限增长
    private static final int MAX_REVIEW_QUEUE_LENGTH = 10000;

    /**
     * 监听内容审核队列
     * R10-BUG-1修复: 显式指定 AUTO ACK 专用工厂 aiListenerContainerFactory
     * （Bean 位于 feige-web config/RabbitMQConfig）。此前走全局 MANUAL 工厂且本方法
     * 不做 basicAck，prefetch 耗尽后审核队列停摆；AUTO 模式下方法正常返回即 ACK、
     * 抛异常自动 nack(defaultRequeueRejected=false → DLX)。
     */
    @RabbitListener(queues = "feige.ai.content.moderation.queue", containerFactory = "aiListenerContainerFactory")
    public void moderateContent(ContentModerationTask task) {
        // SVC-AI-MOD-01 修复: 检查 contentId 是否为 null
        if (task.getContentId() == null || task.getContentId().isEmpty()) {
            log.warn("AI 内容审核跳过: contentId 为 null 或空");
            return;
        }
        log.info("AI 内容审核开始: contentId={} | userId={}", task.getContentId(), task.getUserId());

        try {
            ModerationResult result = aiClient.moderate(task.getContent(), task.getContentType());

            switch (result.getDecision()) {
                case APPROVED -> {
                    log.info("AI 审核通过: contentId={}", task.getContentId());
                    // 审核通过: 将帖子状态改为正常 (state=0)
                    try {
                        contentService.updateContentState(task.getContentId(), 0);
                    } catch (Exception e) {
                        log.error("审核通过后更新帖子状态失败: contentId={}", task.getContentId(), e);
                    }
                }
                case NEED_REVIEW -> {
                    log.info("AI 审核待人工: contentId={} | reason={}", task.getContentId(), result.getReason());
                    // 状态置为待审核（枚举2），下架于信息流直至人工复核
                    try {
                        contentService.updateContentState(task.getContentId(), ContentState.PENDING_REVIEW.getCode());
                    } catch (Exception e) {
                        log.error("待人工审核更新帖子状态失败: contentId={}", task.getContentId(), e);
                    }
                    // 加入人工审核队列 (Redis List)
                    try {
                        redisTemplate.opsForList().leftPush(MANUAL_REVIEW_QUEUE_KEY, task.getContentId());
                        // SVC-AI-MOD-02修复: 裁剪队列到最大长度，丢弃最旧的待审核项
                        redisTemplate.opsForList().trim(MANUAL_REVIEW_QUEUE_KEY, 0, MAX_REVIEW_QUEUE_LENGTH - 1);
                    } catch (Exception e) {
                        log.error("加入人工审核队列失败: contentId={}", task.getContentId(), e);
                    }
                    // MQ-3修复: 待人工审核时也通知用户
                    notifyUser(task.getUserId(), "您的内容正在人工审核中，请耐心等待审核结果");
                }
                case REJECTED -> {
                    log.warn("AI 审核拒绝: contentId={} | reason={}", task.getContentId(), result.getReason());
                    // 将帖子状态改为下架 (枚举3=已下架)
                    try {
                        contentService.updateContentState(task.getContentId(), ContentState.TAKEN_DOWN.getCode());
                    } catch (Exception e) {
                        log.error("审核拒绝后更新帖子状态失败: contentId={}", task.getContentId(), e);
                    }
                    // P2-8b: AI 审核驳回扣除信用分 -15
                    if (userCreditService != null && task.getUserId() != null) {
                        userCreditService.adjust(task.getUserId(), -15, "ai_rejected:" + task.getContentId());
                    }
                    // 通知用户 (通过 Redis pub/sub 或直接写消息表)
                    notifyUser(task.getUserId(), "您的帖子因「" + result.getReason() + "」被拒绝，请修改后重新发布");
                }
            }
        } catch (Exception e) {
            log.error("AI 内容审核异常: contentId={} | error={}", task.getContentId(), e.getMessage(), e);
            // INFRA-001修复: 审核异常时改为待人工审核(枚举2=待审核), 不默认通过
            try {
                contentService.updateContentState(task.getContentId(), ContentState.PENDING_REVIEW.getCode());
            } catch (Exception ex) {
                log.error("异常降级后更新帖子状态失败: contentId={}", task.getContentId(), ex);
            }
            // 加入人工审核队列
            try {
                redisTemplate.opsForList().leftPush(MANUAL_REVIEW_QUEUE_KEY, task.getContentId());
                // SVC-AI-MOD-02修复: 裁剪队列到最大长度
                redisTemplate.opsForList().trim(MANUAL_REVIEW_QUEUE_KEY, 0, MAX_REVIEW_QUEUE_LENGTH - 1);
            } catch (Exception ex) {
                log.error("异常降级后加入人工审核队列失败: contentId={}", task.getContentId(), ex);
            }
            // MQ-3修复: 审核异常(state=2)时通过通知队列告知用户，避免用户不知情
            notifyUser(task.getUserId(), "您的内容正在人工审核中，请耐心等待审核结果");
        }
    }

    /**
     * 同步审核接口 (用于评论等实时性要求高的场景)
     */
    public ModerationResult moderateSync(String content, String contentType) {
        return aiClient.moderate(content, contentType);
    }

    /**
     * 通知用户 — INFRA-002修复: 通过 RabbitMQ notification.queue 发送, 由 NotificationConsumer 消费
     */
    private void notifyUser(String userId, String message) {
        // SVC-AI-MOD-03修复: userId null 检查，避免发送到无效用户
        if (userId == null || "null".equals(userId) || userId.isEmpty()) {
            log.warn("notifyUser 跳过: userId 为 null 或空");
            return;
        }
        try {
            NotificationMessage notification = NotificationMessage.builder()
                    .type(NotificationMessage.NotificationType.SYSTEM)
                    .toUserId(userId)
                    .title("内容审核通知")
                    .content(message)
                    .build();
            messageProducer.sendNotification(notification);
        } catch (Exception e) {
            log.warn("发送用户通知失败: userId={} | error={}", userId, e.getMessage());
        }
    }
}
