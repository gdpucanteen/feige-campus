package com.feige.service.mq;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.mq.MessageProducer.EsIndexMessage;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.ContentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import com.rabbitmq.client.Channel;

/**
 * P1新增: ES 索引消费者 — 异步同步帖子到 Elasticsearch
 *
 * 消费 feige.es.index.queue 队列消息
 * 将 DB 中的帖子变更异步同步到 ES，避免同步阻塞主流程
 */
@Slf4j
@Component
public class EsIndexConsumer {

    @Autowired
    private ContentService contentService;

    @Autowired(required = false)
    private EsSearchService esSearchService;

    // MQ-2修复: 注入消息幂等性服务
    @Autowired
    private MqIdempotentService idempotentService;

    @RabbitListener(queues = "feige.es.index.queue")
    public void handleEsIndexMessage(EsIndexMessage message, Channel channel, @Header(AmqpHeaders.DELIVERY_TAG) long tag) {
        // MQ-2修复: 消息幂等性检查 — 防止重复索引
        // 历史问题修复: messageId 提到 try 块外面，以便 catch 中清除幂等标记允许重试
        String messageId = "es-index-" + message.contentId() + "-" + message.action();
        try {
            if (!idempotentService.checkAndMark(messageId)) {
                log.info("重复ES索引消息已跳过(幂等保护): contentId={}, action={}, messageId={}", message.contentId(), message.action(), messageId);
                channel.basicAck(tag, false);
                return;
            }

            log.info("收到ES索引消息: contentId={}, action={}", message.contentId(), message.action());

            switch (message.action().toUpperCase()) {
                case "INDEX" -> doIndex(message.contentId());
                case "DELETE" -> doDelete(message.contentId());
                default -> log.warn("未知的ES索引操作: {}", message.action());
            }
            // INFRA-046修复: 消费成功后手动ACK
            channel.basicAck(tag, false);
        } catch (Exception e) {
            log.error("ES索引处理失败: contentId={}, action={}, error={}",
                    message.contentId(), message.action(), e.getMessage(), e);
            // 历史问题修复: 清除幂等标记，允许消息重试
            idempotentService.clearMark(messageId);
            try {
                // 消费失败: nack并requeue=false, 消息进入死信队列
                channel.basicNack(tag, false, false);
            } catch (Exception nackEx) {
                log.error("NACK失败: {}", nackEx.getMessage());
            }
        }
    }

    private void doIndex(String contentId) {
        log.debug("ES 索引: contentId={}", contentId);

        if (esSearchService == null) {
            log.debug("EsSearchService 未注入, 跳过索引");
            return;
        }

        // 从 DB 查询帖子
        Content content;
        try {
            content = contentService.getContentDetail(contentId);
        } catch (BusinessException e) {
            if (e.getErrorCode() == ErrorCode.CONTENT_NOT_FOUND) {
                // V2复审修复(V2-D2-11): 仅自己可见帖(visibleRange!=0)/已删除帖在 getContentDetail
                // 统一按 404 拒绝 — 不可见帖本就不应进索引，属于预期业务结果，跳过即可
                //（由消费主流程正常 ACK），不再抛异常导致每条私有帖必然进入死信队列污染告警
                log.info("帖子不可索引(私有或已删除)，跳过ES索引: contentId={}", contentId);
                return;
            }
            throw e;
        }
        if (content == null) {
            log.warn("帖子不存在, 跳过ES索引: contentId={}", contentId);
            return;
        }

        // 调用 EsSearchService 索引帖子
        try {
            esSearchService.indexContent(content);
            log.info("ES索引成功: contentId={}", contentId);
        } catch (Exception e) {
            log.error("ES索引失败: contentId={} | error={}", contentId, e.getMessage());
            // INFRA-041修复: rethrow异常, 统一由外层handleEsIndexMessage处理(进入死信队列)
            throw new RuntimeException("ES索引失败: " + contentId, e);
        }
    }

    private void doDelete(String contentId) {
        log.debug("ES 删除: contentId={}", contentId);

        if (esSearchService == null) {
            log.debug("EsSearchService 未注入, 跳过删除");
            return;
        }

        try {
            esSearchService.deleteContent(contentId);
            log.info("ES删除成功: contentId={}", contentId);
        } catch (Exception e) {
            log.error("ES删除失败: contentId={} | error={}", contentId, e.getMessage(), e);
            // 历史问题修复: rethrow异常，与 doIndex 一致，统一由外层 handleEsIndexMessage 处理(进入死信队列)
            throw new RuntimeException("ES删除失败: " + contentId, e);
        }
    }
}
