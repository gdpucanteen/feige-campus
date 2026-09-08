package com.feige.service.mq;

import com.feige.service.mq.MessageProducer.PaymentCallbackMessage;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.operation.entity.Remind;
import com.feige.service.domain.operation.service.RemindService;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.social.service.ScoreRecordService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.rabbitmq.client.Channel;

import java.math.BigDecimal;
import java.math.RoundingMode;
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
 *   - 触发积分变更（INFRA-003修复: 走 ScoreRecordService 统一入口）
 *   - 推送 WebSocket 消息
 *
 * SVC-005修复: 新增 FULFILL_RETRY 事件处理，重试支付履约
 * SVC-006修复: 新增 RIDER_INCOME_COMPENSATE 事件处理，重试骑手打款
 *
 * ┌─ 防复发措施 (RC-5: MQ 消息可靠性) ──────────────────────────────┐
 * │ 所有 MQ 消费者必须遵循以下模板:                                  │
 * │ 1. messageId 在 try 块外定义 — 确保 catch 可清除幂等标记         │
 * │ 2. checkAndMark(id, critical) — 关键消息用 fail-close 模式       │
 * │ 3. 成功后 basicAck — 手动确认                                    │
 * │ 4. 失败后 clearMark + basicNack(requeue=false) — 进死信队列      │
 * │ 5. 资金操作必须有: 金额>0 + 金额≤上限 + 终态校验 (三重校验)      │
 * └────────────────────────────────────────────────────────────────┘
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

    // INFRA-003修复: 注入 ScoreRecordService，积分变更走统一入口
    @Autowired
    private ScoreRecordService scoreRecordService;

    // SVC-006修复: 注入 WalletService 和 ErrandOrderService，用于骑手打款补偿
    @Autowired
    private WalletService walletService;

    @Autowired
    private ErrandOrderService errandOrderService;

    // MQ-2修复: 注入消息幂等性服务
    @Autowired
    private MqIdempotentService idempotentService;

    private static final String WS_PUSH_CHANNEL = "feige:ws:push:";

    @RabbitListener(queues = "feige.payment.callback.queue")
    public void handlePaymentCallback(PaymentCallbackMessage message,
                                      Channel channel,
                                      @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag) {
        // MQ-2修复: 消息幂等性检查 — 防止支付回调重复处理
        // 历史问题修复: messageId 提到 try 块外面，以便 catch 中清除幂等标记允许重试
        String messageId = "payment-callback-" + message.orderNum() + "-" + message.event();
        try {
            // BUG-P2-42修复: 支付回调为关键消息，使用 fail-close 模式防止 Redis 故障期间重复履约
            // BUG-11修复: 三态检查区分"重复消息"与"Redis 故障降级拒绝"——
            // 降级拒绝(DEGRADED_REJECT)绝不能当重复消息 ACK 丢弃，必须 NACK 送死信队列并告警
            MqIdempotentService.CheckResult checkResult = idempotentService.checkAndMarkStatus(messageId, true);
            if (checkResult == MqIdempotentService.CheckResult.DUPLICATE) {
                log.info("重复支付回调消息已跳过(幂等保护): orderNum={}, event={}, messageId={}", message.orderNum(), message.event(), messageId);
                // BUG-P1-16修复: 幂等消息手动 ACK，防止重复消费
                channel.basicAck(deliveryTag, false);
                return;
            }
            if (checkResult == MqIdempotentService.CheckResult.DEGRADED_REJECT) {
                // Redis 故障期间 fail-close 拒绝: 送入死信队列等待 Redis 恢复后人工/定时重放
                log.error("支付回调消息因Redis故障被fail-close拒绝，转入死信队列(需人工干预): orderNum={}, event={}, messageId={}",
                        message.orderNum(), message.event(), messageId);
                try {
                    channel.basicNack(deliveryTag, false, false);
                } catch (Exception nackEx) {
                    log.error("fail-close NACK 失败(消息将重复投递): orderNum={}, error={}", message.orderNum(), nackEx.getMessage(), nackEx);
                }
                return;
            }

            log.info("收到支付回调消息: orderNum={}, event={}", message.orderNum(), message.event());

            switch (message.event().toUpperCase()) {
                case "PAY_SUCCESS" -> handlePaySuccess(message.orderNum());
                case "REFUND_SUCCESS" -> handleRefundSuccess(message.orderNum());
                case "TRANSFER_SUCCESS" -> handleTransferSuccess(message.orderNum());
                case "FULFILL_RETRY" -> handleFulfillRetry(message.orderNum());
                case "RIDER_INCOME_COMPENSATE" -> handleRiderIncomeCompensate(message.orderNum());
                default -> log.warn("未知的支付回调事件: {}", message.event());
            }

            // BUG-P1-16修复: 处理成功后手动 ACK
            channel.basicAck(deliveryTag, false);
        } catch (Exception e) {
            log.error("支付回调处理失败: orderNum={}, event={}, error={}",
                    message.orderNum(), message.event(), e.getMessage(), e);
            // 历史问题修复: 清除幂等标记，允许消息重试（否则抛异常后消息重投也会被幂等拦截）
            idempotentService.clearMark(messageId);
            // BUG-P1-16修复: 手动 NACK 并不重新入队(requeue=false)，让消息进入死信队列
            // 避免在 auto 模式下消息被自动 ACK 后丢失
            try {
                channel.basicNack(deliveryTag, false, false);
            } catch (Exception nackEx) {
                log.error("NACK 失败: orderNum={}, error={}", message.orderNum(), nackEx.getMessage(), nackEx);
            }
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

        // INFRA-003修复: 积分变更走 ScoreRecordService 统一入口，不再直接操作 Redis
        // INFRA-004修复: 积分计算精度修复，使用 setScale 避免截断
        try {
            String orderType = payRecord.getOrderType();
            if ("RECHARGE".equals(orderType) || "VIP".equals(orderType)) {
                // 积分 = 充值金额 * 10 (1元=10积分)
                // INFRA-004修复: 使用 setScale(0, RoundingMode.DOWN) 替代 intValue() 避免精度丢失
                int points = payRecord.getAmount().multiply(BigDecimal.TEN)
                        .setScale(0, RoundingMode.DOWN).intValueExact();
                // INFRA-003修复: 调用 ScoreRecordService.addScore() 统一入口，同步更新 User 表和 ScoreRecord
                scoreRecordService.addScore(userId, 8, orderNum, points);
                log.info("积分变更(走ScoreRecordService): userId={}, points={}, orderNum={}", userId, points, orderNum);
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

    /**
     * SVC-005修复: 重试支付履约
     * 当 fulfillBusinessOrder 失败时，通过 MQ 消息触发重试
     */
    private void handleFulfillRetry(String orderNum) {
        log.info("重试支付履约: orderNum={}", orderNum);
        try {
            paymentService.retryFulfillOrder(orderNum);
        } catch (Exception e) {
            log.error("支付履约重试失败: orderNum={}, error={}", orderNum, e.getMessage(), e);
            throw e; // 重新抛出，让 RabbitMQ 重试或进入死信队列
        }
    }

    /**
     * SVC-006修复: 骑手打款补偿
     * 当 confirmFinish 中 addIncome 失败时，通过 MQ 消息触发重试
     * P1修复: 补充终态校验 — 仅当订单状态为 FINISHED 时才打款，防止订单被取消/申诉后退回仍补偿打款
     * Bug #106修复: 补偿时校验打款金额与订单原始金额一致，不一致则告警+人工审核
     */
    private void handleRiderIncomeCompensate(String orderId) {
        log.info("骑手打款补偿: orderId={}", orderId);
        // MQ-02修复: 使用幂等 key 防止补偿消息重复消费导致骑手重复收入
        String idempotentKey = "rider_income_compensate:" + orderId;
        if (!idempotentService.checkAndMark(idempotentKey)) {
            log.warn("骑手打款补偿: 幂等保护跳过(已处理过), orderId={}", orderId);
            return;
        }
        try {
            ErrandOrder order = errandOrderService.getById(orderId);
            if (order == null) {
                log.warn("骑手打款补偿: 订单不存在 orderId={}", orderId);
                return;
            }
            // P1修复: 终态校验 — 仅 FINISHED 状态的订单才允许补偿打款
            if (order.getOrderState() == null || order.getOrderState() != com.feige.common.enums.ErrandOrderState.FINISHED.getCode()) {
                log.warn("骑手打款补偿: 订单非终态(FINISHED)，跳过打款 orderId={}, currentState={}",
                        orderId, order.getOrderState());
                return;
            }
            if (order.getApplicantId() == null || order.getOrderCost() == null) {
                log.warn("骑手打款补偿: 订单缺少骑手或费用信息 orderId={}", orderId);
                return;
            }
            // Bug #106修复: 校验打款金额大于0且合理
            // 补偿金额必须与订单原始金额一致（从订单记录获取），金额异常则告警+人工审核
            BigDecimal compensationAmount = order.getOrderCost();
            if (compensationAmount.compareTo(BigDecimal.ZERO) <= 0) {
                log.error("骑手打款补偿: 金额异常(<=0)，跳过打款并告警 orderId={}, amount={}",
                        orderId, compensationAmount);
                // 告警: 金额异常需要人工审核
                // 不抛异常，因为抛异常会导致消息重试，但金额异常不是临时性问题
                return;
            }
            // Bug #106修复: 校验单笔打款金额上限（防止异常大额打款）
            final BigDecimal MAX_COMPENSATION_AMOUNT = new BigDecimal("10000");
            if (compensationAmount.compareTo(MAX_COMPENSATION_AMOUNT) > 0) {
                log.error("骑手打款补偿: 金额超限(>{})，跳过打款并告警 orderId={}, amount={}",
                        MAX_COMPENSATION_AMOUNT, orderId, compensationAmount);
                return;
            }
            walletService.addIncome(order.getApplicantId(), order.getId(),
                    compensationAmount, "跑腿订单收入(补偿): " + order.getOrderTitle());
            log.info("骑手打款补偿成功: orderId={}, riderId={}, amount={}",
                    orderId, order.getApplicantId(), compensationAmount);
        } catch (Exception e) {
            // MQ-02修复: 处理失败时清除幂等标记，允许重试
            idempotentService.clearMark(idempotentKey);
            log.error("骑手打款补偿失败: orderId={}, error={}", orderId, e.getMessage(), e);
            throw e; // 重新抛出，让 RabbitMQ 重试或进入死信队列
        }
    }
}
