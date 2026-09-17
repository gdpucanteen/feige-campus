package com.feige.service;

import com.feige.service.ai.AIContentModerationService;
import com.feige.service.ai.AIModerationClient;
import com.feige.service.ai.ContentModerationTask;
import com.feige.service.ai.ModerationResult;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.mq.MessageProducer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.RedisTemplate;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AIContentModerationService.moderateContent 全分支 + moderateSync + notifyUser 边界
 */
class AIContentModerationServiceCoverageTest {

    @Mock private AIModerationClient aiClient;
    @Mock private ContentService contentService;
    @Mock private RedisTemplate<String, Object> redisTemplate;
    @Mock private MessageProducer messageProducer;
    @Mock private ListOperations<String, Object> listOps;

    private AIContentModerationService service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = new AIContentModerationService();
        org.springframework.test.util.ReflectionTestUtils.setField(service, "aiClient", aiClient);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "contentService", contentService);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "redisTemplate", redisTemplate);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "messageProducer", messageProducer);
        when(redisTemplate.opsForList()).thenReturn(listOps);
    }

    private ContentModerationTask task(String contentId, String userId, String content) {
        return ContentModerationTask.builder().contentId(contentId).userId(userId).content(content).contentType("post").build();
    }

    @Test
    void moderateContent_emptyContentId_skips() {
        service.moderateContent(task("", "u1", "text"));
        service.moderateContent(task(null, "u1", "text"));
        verifyNoInteractions(aiClient);
    }

    @Test
    void moderateContent_approved_andUpdateFails() {
        when(aiClient.moderate(anyString(), anyString())).thenReturn(ModerationResult.approved());
        service.moderateContent(task("c1", "u1", "text"));
        verify(contentService).updateContentState("c1", 0);

        // updateContentState 抛异常被吞掉
        doThrow(new RuntimeException("db down")).when(contentService).updateContentState("c1", 0);
        service.moderateContent(task("c1", "u1", "text"));
    }

    @Test
    void moderateContent_needReview_allBranches() {
        when(aiClient.moderate(anyString(), anyString()))
                .thenReturn(ModerationResult.needReview("敏感词"));
        service.moderateContent(task("c1", "u1", "text"));
        verify(contentService).updateContentState("c1", 2);
        verify(listOps).leftPush("feige:review:manual:queue", "c1");
        verify(listOps).trim("feige:review:manual:queue", 0, 9999);
        verify(messageProducer).sendNotification(any());

        // updateContentState 抛异常
        doThrow(new RuntimeException("db down")).when(contentService).updateContentState("c1", 2);
        service.moderateContent(task("c1", "u1", "text"));

        // redis push 抛异常
        when(aiClient.moderate(anyString(), anyString()))
                .thenReturn(ModerationResult.needReview("敏感词"));
        doThrow(new RuntimeException("redis down")).when(listOps).leftPush(anyString(), any());
        service.moderateContent(task("c1", "u1", "text"));

        // userId null / "null" / 空 时 notifyUser 跳过
        service.moderateContent(task("c1", null, "text"));
        service.moderateContent(task("c1", "null", "text"));
        service.moderateContent(task("c1", "", "text"));

        // sendNotification 抛异常被吞
        when(aiClient.moderate(anyString(), anyString()))
                .thenReturn(ModerationResult.needReview("敏感词"));
        doThrow(new RuntimeException("mq down")).when(messageProducer).sendNotification(any());
        service.moderateContent(task("c1", "u1", "text"));
    }

    @Test
    void moderateContent_rejected_branches() {
        when(aiClient.moderate(anyString(), anyString()))
                .thenReturn(ModerationResult.rejected("涉政", "politics"));
        service.moderateContent(task("c1", "u1", "text"));
        verify(contentService).updateContentState("c1", 3);
        verify(messageProducer).sendNotification(any());

        // updateContentState 抛异常
        doThrow(new RuntimeException("db down")).when(contentService).updateContentState("c1", 3);
        service.moderateContent(task("c1", "u1", "text"));
    }

    @Test
    void moderateContent_aiClientThrows_degradeToManualReview() {
        when(aiClient.moderate(anyString(), anyString()))
                .thenThrow(new RuntimeException("ai timeout"));
        service.moderateContent(task("c1", "u1", "text"));
        verify(contentService).updateContentState("c1", 2);
        verify(listOps).leftPush("feige:review:manual:queue", "c1");
        verify(messageProducer, atLeastOnce()).sendNotification(any());

        // 降级后 updateContentState 也失败
        doThrow(new RuntimeException("db down")).when(contentService).updateContentState("c1", 2);
        service.moderateContent(task("c1", "u1", "text"));

        // 降级后 redis 也失败
        doThrow(new RuntimeException("redis down")).when(listOps).leftPush(anyString(), any());
        service.moderateContent(task("c1", "u1", "text"));
    }

    @Test
    void moderateSync_returnsResult() {
        ModerationResult result = ModerationResult.approved();
        when(aiClient.moderate("c", "post")).thenReturn(result);
        org.junit.jupiter.api.Assertions.assertSame(result, service.moderateSync("c", "post"));
    }
}
