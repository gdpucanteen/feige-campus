package com.feige.service;

import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.mq.EsIndexConsumer;
import com.feige.service.mq.MessageProducer;
import com.feige.service.mq.MqIdempotentService;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.test.util.ReflectionTestUtils;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * EsIndexConsumer：幂等/去重、INDEX/DELETE/未知动作、失败 NACK 全分支
 */
class EsIndexConsumerCoverage2Test {

    @Mock private ContentService contentService;
    @Mock private EsSearchService esSearchService;
    @Mock private MqIdempotentService idempotentService;
    @Mock private Channel channel;

    private EsIndexConsumer consumer;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        consumer = new EsIndexConsumer();
        ReflectionTestUtils.setField(consumer, "contentService", contentService);
        ReflectionTestUtils.setField(consumer, "esSearchService", esSearchService);
        ReflectionTestUtils.setField(consumer, "idempotentService", idempotentService);
    }

    private MessageProducer.EsIndexMessage msg(String contentId, String action) {
        return new MessageProducer.EsIndexMessage(contentId, action);
    }

    @Test
    void duplicate_ackAndSkip() throws Exception {
        when(idempotentService.checkAndMark(anyString())).thenReturn(false);
        consumer.handleEsIndexMessage(msg("c1", "INDEX"), channel, 1L);
        verify(channel).basicAck(1L, false);
        verify(contentService, never()).getContentDetail(anyString());
    }

    @Test
    void doIndex_branches() throws Exception {
        when(idempotentService.checkAndMark(anyString())).thenReturn(true);
        // 内容存在 → 索引
        when(contentService.getContentDetail("c1")).thenReturn(new Content().setContentId("c1"));
        consumer.handleEsIndexMessage(msg("c1", "INDEX"), channel, 1L);
        verify(esSearchService).indexContent(any(Content.class));
        // 内容不存在 → 跳过
        when(contentService.getContentDetail("c2")).thenReturn(null);
        consumer.handleEsIndexMessage(msg("c2", "INDEX"), channel, 2L);
        verify(esSearchService, times(1)).indexContent(any(Content.class));
        // 索引异常 → 抛错 → NACK
        doThrow(new RuntimeException("es down")).when(esSearchService).indexContent(any(Content.class));
        when(contentService.getContentDetail("c3")).thenReturn(new Content().setContentId("c3"));
        consumer.handleEsIndexMessage(msg("c3", "INDEX"), channel, 3L);
        verify(channel).basicNack(3L, false, false);
        verify(idempotentService).clearMark(anyString());
    }

    @Test
    void doDelete_branches() throws Exception {
        when(idempotentService.checkAndMark(anyString())).thenReturn(true);
        consumer.handleEsIndexMessage(msg("c1", "DELETE"), channel, 1L);
        verify(esSearchService).deleteContent("c1");
        // 删除异常 → NACK
        doThrow(new RuntimeException("es down")).when(esSearchService).deleteContent("c2");
        consumer.handleEsIndexMessage(msg("c2", "DELETE"), channel, 2L);
        verify(channel).basicNack(2L, false, false);
        // NACK 异常被吞
        doThrow(new RuntimeException("nack fail")).when(channel).basicNack(anyLong(), anyBoolean(), anyBoolean());
        doThrow(new RuntimeException("es down")).when(esSearchService).deleteContent("c3");
        consumer.handleEsIndexMessage(msg("c3", "DELETE"), channel, 3L);
    }

    @Test
    void unknownAction_andNullService() throws Exception {
        when(idempotentService.checkAndMark(anyString())).thenReturn(true);
        consumer.handleEsIndexMessage(msg("c1", "REFRESH"), channel, 1L);
        verify(channel).basicAck(1L, false);
        // esSearchService 未注入
        ReflectionTestUtils.setField(consumer, "esSearchService", null);
        consumer.handleEsIndexMessage(msg("c1", "INDEX"), channel, 2L);
        consumer.handleEsIndexMessage(msg("c1", "DELETE"), channel, 3L);
        verify(channel, times(3)).basicAck(anyLong(), eq(false));
    }
}
