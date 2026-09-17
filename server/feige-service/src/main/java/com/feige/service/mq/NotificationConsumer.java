package com.feige.service.mq;

import com.feige.service.domain.operation.entity.Remind;
import com.feige.service.domain.operation.service.RemindService;
import com.feige.service.domain.social.service.WeChatSubscribeService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import com.rabbitmq.client.Channel;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * P1新增: 通知消息消费者 — 异步处理通知推送
 *
 * 消费 feige.notification.queue 队列消息
 * 根据 NotificationType 分发到不同的通知渠道:
 *   - 写入 DB 消息表 (Remind, 供客户端拉取)
 *   - Redis pub/sub → WebSocket 实时推送 (在线用户)
 *   - 微信订阅消息 (离线用户, 订单/支付类)
 */
@Slf4j
@Component
public class NotificationConsumer {

    @Autowired
    private RemindService remindService;

    @Autowired
    private RedisTemplate<String, Object> redisTemplate;

    @Autowired(required = false)
    private WeChatSubscribeService weChatSubscribeService;

    // MQ-2修复: 注入消息幂等性服务
    @Autowired
    private MqIdempotentService idempotentService;

    private static final String WS_PUSH_CHANNEL = "feige:ws:push:";

    @RabbitListener(queues = "feige.notification.queue")
    public void handleNotification(NotificationMessage message, Channel channel, @Header(AmqpHeaders.DELIVERY_TAG) long tag) {
        // MQ-2修复: 消息幂等性检查 — 防止重复消费
        // 历史问题修复: messageId 提到 try 块外面，以便 catch 中清除幂等标记允许重试
        // 审计P1修复: 幂等键补入 fromUserId——原键同帖所有互动者共享（bizId+toUserId 相同），
        // 同一帖子第二个及之后的点赞/评论者通知被整批误判"重复消息"丢弃，作者每帖每天
        // 最多收到 1 条互动通知；补入 fromUserId 后不同互动者互不去重，同互动者重投仍幂等
        String messageId = message.getBizId() != null
                ? "notification-" + message.getType() + "-" + message.getBizId() + "-" + message.getToUserId()
                        + "-" + message.getFromUserId()
                : MqIdempotentService.generateMessageId(
                    "notification-" + message.getType() + "-" + message.getToUserId() + "-" + System.currentTimeMillis());
        try {
            if (!idempotentService.checkAndMark(messageId)) {
                log.info("重复消息已跳过(幂等保护): type={}, toUserId={}, messageId={}", message.getType(), message.getToUserId(), messageId);
                channel.basicAck(tag, false);
                return;
            }

            log.info("收到通知消息: type={}, toUserId={}", message.getType(), message.getToUserId());

            switch (message.getType()) {
                case CHAT -> handleChatNotification(message);
                case LIKE -> handleLikeNotification(message);
                case COMMENT -> handleCommentNotification(message);
                case FOLLOW -> handleFollowNotification(message);
                case ORDER_STATUS -> handleOrderNotification(message);
                case PAYMENT -> handlePaymentNotification(message);
                case SYSTEM -> handleSystemNotification(message);
                case ERRAND -> handleErrandNotification(message);
                case MENTION -> handleMentionNotification(message);
            }
            // INFRA-046修复: 消费成功后手动ACK
            channel.basicAck(tag, false);
        } catch (Exception e) {
            log.error("处理通知消息失败: type={}, toUserId={}, error={}",
                    message.getType(), message.getToUserId(), e.getMessage(), e);
            // 历史问题修复: 清除幂等标记，允许消息重试（否则消息进入死信队列后永远不会被重新处理）
            idempotentService.clearMark(messageId);
            try {
                // 消费失败: nack并requeue=false, 消息进入死信队列
                channel.basicNack(tag, false, false);
            } catch (Exception nackEx) {
                log.error("NACK失败: {}", nackEx.getMessage());
            }
        }
    }

    /**
     * 写入消息表 + WebSocket 推送
     */
    private void persistAndPush(NotificationMessage msg, int remindType) {
        // SVC-MQ-NOTIFY-01 修复: toUserId 为 null 时跳过，防止写入无效消息记录
        if (msg.getToUserId() == null) {
            log.warn("跳过消息持久化: toUserId 为 null, type={}, title={}", msg.getType(), msg.getTitle());
            return;
        }
        // 1. 写入 DB 消息表
        try {
            Remind remind = new Remind();
            remind.setUserId(String.valueOf(msg.getToUserId()));
            remind.setType(remindType);
            remind.setState(0); // 未读
            remind.setFromUserId(msg.getFromUserId() != null ? String.valueOf(msg.getFromUserId()) : null);
            remind.setRelateId(msg.getBizId());
            remind.setCreateTime(LocalDateTime.now());
            remindService.createRemind(remind);
        } catch (Exception e) {
            log.warn("写入消息表失败: toUserId={} | error={}", msg.getToUserId(), e.getMessage());
        }

        // 2. WebSocket 实时推送 (通过 Redis pub/sub, Web 模块订阅后推送到 WebSocket)
        try {
            Map<String, Object> wsMsg = new HashMap<>();
            wsMsg.put("type", msg.getType().name().toLowerCase());
            wsMsg.put("title", msg.getTitle());
            wsMsg.put("content", msg.getContent());
            wsMsg.put("bizId", msg.getBizId());
            wsMsg.put("fromUserId", msg.getFromUserId());
            wsMsg.put("timestamp", System.currentTimeMillis());
            redisTemplate.convertAndSend(WS_PUSH_CHANNEL + msg.getToUserId(), wsMsg);
        } catch (Exception e) {
            log.warn("WebSocket推送失败: toUserId={} | error={}", msg.getToUserId(), e.getMessage());
        }
    }

    /**
     * 发送微信订阅消息 (离线用户)
     */
    private void sendWeChatSubscribe(NotificationMessage msg, int kind) {
        if (weChatSubscribeService == null) return;
        try {
            Map<String, String> data = new HashMap<>();
            data.put("thing1", msg.getTitle() != null ? msg.getTitle() : "新消息");
            // SVC-MQ-NOTIFY-02修复: 使用 codePointCount 按字符截断，防止切断 emoji 等多字节字符
            String content = Objects.requireNonNull(msg.getContent(), "消息内容不能为null");
            // FIX-BUG-06修复: 空字符串保护 — 微信模板消息 thing2 为空会导致发送失败
            if (content.isEmpty()) {
                content = " ";
            }
            int codePointCount = content.codePointCount(0, content.length());
            if (codePointCount > 20) {
                content = content.substring(0, content.offsetByCodePoints(0, 20));
            }
            data.put("thing2", content);
            data.put("date3", LocalDateTime.now().toString());
            weChatSubscribeService.sendSubscribeMessage(String.valueOf(msg.getToUserId()), kind, data);
        } catch (Exception e) {
            log.warn("微信订阅消息发送失败: toUserId={} | error={}", msg.getToUserId(), e.getMessage());
        }
    }

    private void handleChatNotification(NotificationMessage msg) {
        log.debug("处理私信通知: from={}, to={}", msg.getFromUserId(), msg.getToUserId());
        persistAndPush(msg, 1); // type=1: 私信
    }

    private void handleLikeNotification(NotificationMessage msg) {
        log.debug("处理点赞通知: from={}, to={}", msg.getFromUserId(), msg.getToUserId());
        persistAndPush(msg, 2); // type=2: 点赞
    }

    private void handleCommentNotification(NotificationMessage msg) {
        log.debug("处理评论通知: from={}, to={}", msg.getFromUserId(), msg.getToUserId());
        persistAndPush(msg, 3); // type=3: 评论
    }

    private void handleFollowNotification(NotificationMessage msg) {
        log.debug("处理关注通知: from={}, to={}", msg.getFromUserId(), msg.getToUserId());
        persistAndPush(msg, 4); // type=4: 关注
    }

    private void handleOrderNotification(NotificationMessage msg) {
        log.debug("处理订单状态通知: to={}, bizId={}", msg.getToUserId(), msg.getBizId());
        persistAndPush(msg, 5); // type=5: 订单状态
        // 订单状态变更发送微信订阅消息
        sendWeChatSubscribe(msg, 1);
    }

    private void handlePaymentNotification(NotificationMessage msg) {
        log.debug("处理支付结果通知: to={}, bizId={}", msg.getToUserId(), msg.getBizId());
        persistAndPush(msg, 6); // type=6: 支付结果
    }

    private void handleSystemNotification(NotificationMessage msg) {
        log.debug("处理系统公告通知: to={}", msg.getToUserId());
        // 系统公告: toUserId 为 null 时表示广播
        if (msg.getToUserId() == null) {
            // 广播消息: 仅通过 WebSocket 推送, 不写入消息表
            try {
                Map<String, Object> wsMsg = new HashMap<>();
                wsMsg.put("type", "system");
                wsMsg.put("title", msg.getTitle());
                wsMsg.put("content", msg.getContent());
                wsMsg.put("timestamp", System.currentTimeMillis());
                redisTemplate.convertAndSend(WS_PUSH_CHANNEL + "broadcast", wsMsg);
            } catch (Exception e) {
                log.warn("系统公告广播失败: error={}", e.getMessage());
            }
        } else {
            persistAndPush(msg, 7); // type=7: 系统通知
        }
    }

    private void handleErrandNotification(NotificationMessage msg) {
        log.debug("处理跑腿通知: to={}, bizId={}", msg.getToUserId(), msg.getBizId());
        persistAndPush(msg, 8); // type=8: 跑腿
        // 跑腿通知发送微信订阅消息
        sendWeChatSubscribe(msg, 1);
    }

    private void handleMentionNotification(NotificationMessage msg) {
        log.debug("处理提及通知: from={}, to={}", msg.getFromUserId(), msg.getToUserId());
        persistAndPush(msg, 7);
    }
}
