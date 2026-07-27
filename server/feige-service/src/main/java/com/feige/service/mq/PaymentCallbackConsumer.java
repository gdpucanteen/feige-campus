package com.feige.service.mq;

import com.feige.service.mq.MessageProducer.PaymentCallbackMessage;
import com.feige.service.domain.operation.entity.Remind;
import com.feige.service.domain.operation.service.RemindService;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.entity.PayRecord;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * P1新增: 支付回调消费者 — 异步处理支付回调后续业务
 *
 * 消费 feige.payment.callback.queue 队列消息
 * 支付成功后需要触发的非核心链路操作:
 *   - 发送支付成功通知 (写入消息表 + WebSocket 推送)
 *   - 更新 ES 索引（VIP/充值相关）
 *   - 触发积分变更
 *   - 推送 WebSocket 消息
 */
@Slf4j
@Component
public class PaymentCallbackConsumer {

    @Autowired
    private PaymentService paymentService;

    @Autowired
    private RemindService remindService;

    @Autowired
    private RedisTemplate<String, Object> redisTemplate;

    private static final String WS_PUSH_CHANNEL = "feige:ws:push:";

    @RabbitListener(queues = "feige.payment.callback.queue")
    public void handlePaymentCallback(PaymentCallbackMessage message) {
        try {
            log.info("收到支付回调消息: orderNum={}, event={}", message.orderNum(), message.event());

            switch (message.event().toUpperCase()) {
                case "PAY_SUCCESS" -> handlePaySuccess(message.orderNum());
                case "REFUND_SUCCESS" -> handleRefundSuccess(message.orderNum());
                case "TRANSFER_SUCCESS" -> handleTransferSuccess(message.orderNum());
                default -> log.warn("未知的支付回调事件: {}", message.event());
            }
        } catch (Exception e) {
            log.error("支付回调处理失败: orderNum={}, event={}, error={}",
                    message.orderNum(), message.event(), e.getMessage(), e);
            throw new RuntimeException("支付回调处理失败", e);
        }
    }

    /**
     * 查询支付记录
     */
    private PayRecord queryPayRecord(String orderNum) {
        LambdaQueryWrapper<PayRecord> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(PayRecord::getOrderNum, orderNum);
        return paymentService.getOne(wrapper, false);
    }

    /**
     * 发送通知 (写入消息表 + WebSocket 推送)
     */
    private void sendNotification(String userId, String title, String content, String bizId, int remindType) {
        // 1. 写入消息表
        try {
            Remind remind = new Remind();
            remind.setUserId(userId);
            remind.setType(remindType);
            remind.setState(0);
            remind.setRelateId(bizId);
            remind.setCreateTime(LocalDateTime.now());
            remindService.createRemind(remind);
        } catch (Exception e) {
            log.warn("写入支付通知消息表失败: userId={} | error={}", userId, e.getMessage());
        }

        // 2. WebSocket 推送
        try {
            Map<String, Object> wsMsg = new HashMap<>();
            wsMsg.put("type", "payment");
            wsMsg.put("title", title);
            wsMsg.put("content", content);
            wsMsg.put("bizId", bizId);
            wsMsg.put("timestamp", System.currentTimeMillis());
            redisTemplate.convertAndSend(WS_PUSH_CHANNEL + userId, wsMsg);
        } catch (Exception e) {
            log.warn("支付通知WebSocket推送失败: userId={} | error={}", userId, e.getMessage());
        }
    }

    private void handlePaySuccess(String orderNum) {
        log.debug("支付成功后续处理: orderNum={}", orderNum);
        PayRecord payRecord = queryPayRecord(orderNum);
        if (payRecord == null) {
            log.warn("支付记录不存在: orderNum={}", orderNum);
            return;
        }

        String userId = payRecord.getUserId();
        String title = "支付成功";
        String content = String.format("您的订单 %s 已支付成功，金额: ¥%s",
            orderNum, payRecord.getAmount());
        sendNotification(userId, title, content, orderNum, 6);

        // 积分变更: 充值/VIP 按金额比例增加积分
        try {
            String orderType = payRecord.getOrderType();
            if ("RECHARGE".equals(orderType) || "VIP".equals(orderType)) {
                // 积分 = 充值金额 * 10 (1元=10积分)
                int points = payRecord.getAmount().multiply(java.math.BigDecimal.TEN).intValue();
                redisTemplate.opsForValue().increment("feige:user:points:" + userId, points);
                log.info("积分变更: userId={}, points={}, orderNum={}", userId, points, orderNum);
            }
        } catch (Exception e) {
            log.warn("积分变更失败: userId={} | error={}", userId, e.getMessage());
        }
    }

    private void handleRefundSuccess(String orderNum) {
        log.debug("退款成功后续处理: orderNum={}", orderNum);
        PayRecord payRecord = queryPayRecord(orderNum);
        if (payRecord == null) {
            log.warn("支付记录不存在: orderNum={}", orderNum);
            return;
        }

        String userId = payRecord.getUserId();
        String title = "退款成功";
        String content = String.format("您的订单 %s 退款 ¥%s 已到账",
            orderNum, payRecord.getRefundAmount() != null ? payRecord.getRefundAmount() : payRecord.getAmount());
        sendNotification(userId, title, content, orderNum, 6);
    }

    private void handleTransferSuccess(String orderNum) {
        log.debug("提现成功后续处理: orderNum={}", orderNum);
        PayRecord payRecord = queryPayRecord(orderNum);
        if (payRecord == null) {
            log.warn("支付记录不存在: orderNum={}", orderNum);
            return;
        }

        String userId = payRecord.getUserId();
        String title = "提现成功";
        String content = String.format("您的提现申请 %s 已处理完成，金额: ¥%s",
            orderNum, payRecord.getAmount());
        sendNotification(userId, title, content, orderNum, 6);
    }
}
