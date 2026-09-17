package com.feige.service.config;

import com.feige.common.event.DomainEvent;
import com.feige.common.event.ContentPublishedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * P3: 领域事件指标监听器
 *
 * 通过 Spring @EventListener 监听领域事件，
 * 将事件发布计数和失败计数写入 BusinessMetrics。
 *
 * 使用 @Async 避免阻塞事件发布线程。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DomainEventMetricsListener {

    private final BusinessMetrics businessMetrics;

    /**
     * 监听所有领域事件 — 统计发布次数
     */
    @Async
    @EventListener
    public void onDomainEvent(DomainEvent event) {
        try {
            businessMetrics.incrementEventPublished(event.getEventType());
        } catch (Exception e) {
            log.debug("事件指标采集失败: eventType={}, error={}", event.getEventType(), e.getMessage());
        }
    }

    /**
     * 监听内容发布事件 — 可扩展为专项指标
     */
    @Async
    @EventListener
    public void onContentPublished(ContentPublishedEvent event) {
        log.debug("内容发布事件指标: contentId={}, userId={}", event.getContentId(), event.getUserId());
    }
}
