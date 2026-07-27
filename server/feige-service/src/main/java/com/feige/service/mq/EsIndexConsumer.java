package com.feige.service.mq;

import com.feige.service.mq.MessageProducer.EsIndexMessage;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.ContentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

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

    @RabbitListener(queues = "feige.es.index.queue")
    public void handleEsIndexMessage(EsIndexMessage message) {
        try {
            log.info("收到ES索引消息: contentId={}, action={}", message.contentId(), message.action());

            switch (message.action().toUpperCase()) {
                case "INDEX" -> doIndex(message.contentId());
                case "DELETE" -> doDelete(message.contentId());
                default -> log.warn("未知的ES索引操作: {}", message.action());
            }
        } catch (Exception e) {
            log.error("ES索引处理失败: contentId={}, action={}, error={}",
                    message.contentId(), message.action(), e.getMessage(), e);
            throw new RuntimeException("ES索引处理失败", e);
        }
    }

    private void doIndex(String contentId) {
        log.debug("ES 索引: contentId={}", contentId);

        if (esSearchService == null) {
            log.debug("EsSearchService 未注入, 跳过索引");
            return;
        }

        // 从 DB 查询帖子
        Content content = contentService.getContentDetail(contentId);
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
            // 不抛出异常, 避免消息反复重试进入死信队列
            // ES 索引失败不影响主流程, 后续可通过定时任务补偿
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
            log.error("ES删除失败: contentId={} | error={}", contentId, e.getMessage());
        }
    }
}
