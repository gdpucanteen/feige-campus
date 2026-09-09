package com.feige.service;

import com.feige.service.ai.AIContentModerationService;
import com.feige.service.ai.AIModerationClient;
import com.feige.service.ai.ContentModerationTask;
import com.feige.service.ai.ModerationResult;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.mq.MessageProducer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.RedisTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AIContentModerationService.moderateContent 全分支 + moderateSync + notifyUser 边界
 *
 * DIM 测试质量审计 B3-7 修复: 原用例"异常被吞"分支以裸调用收尾，既不断言后续降级动作
 * 也不断言异常类型——若吞异常范围扩大（如把推送也吞掉）测试不报警。
 * 现在每个吞异常分支都断言"降级链的后续步骤仍然执行/确实跳过"（隔离语义）。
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
        // DIM-B3-7: 短路必须发生在最前端 — 状态/队列/通知全部不可达
        verifyNoInteractions(contentService);
        verifyNoInteractions(messageProducer);
        verify(listOps, never()).leftPush(anyString(), any());
    }

    @Test
    void moderateContent_approved_andUpdateFails() {
        when(aiClient.moderate(anyString(), anyString())).thenReturn(ModerationResult.approved());
        service.moderateContent(task("c1", "u1", "text"));
        verify(contentService).updateContentState("c1", 0);

        // updateContentState 抛异常被吞 — 但审核本身仍要完成且状态更新仍被再次尝试
        doThrow(new RuntimeException("db down")).when(contentService).updateContentState("c1", 0);
        assertDoesNotThrow(() -> service.moderateContent(task("c1", "u1", "text")));
        verify(contentService, times(2)).updateContentState("c1", 0);
        verify(aiClient, times(2)).moderate(anyString(), anyString());
        // 吞掉的只是状态回写，通知链路在 approved 分支本就不触发
        verify(messageProducer, never()).sendNotification(any());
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

        // 状态更新抛异常被吞 — 但入队与通知这两个降级步骤必须仍然执行（隔离语义）
        doThrow(new RuntimeException("db down")).when(contentService).updateContentState("c1", 2);
        assertDoesNotThrow(() -> service.moderateContent(task("c1", "u1", "text")));
        verify(listOps, times(2)).leftPush("feige:review:manual:queue", "c1");
        verify(messageProducer, times(2)).sendNotification(any());

        // redis push 抛异常被吞 — 通知仍然必须发出（不能把通知也一起吞掉）
        when(aiClient.moderate(anyString(), anyString()))
                .thenReturn(ModerationResult.needReview("敏感词"));
        doThrow(new RuntimeException("redis down")).when(listOps).leftPush(anyString(), any());
        assertDoesNotThrow(() -> service.moderateContent(task("c1", "u1", "text")));
        verify(messageProducer, times(3)).sendNotification(any());

        // userId null / "null" / 空 时 notifyUser 跳过 — 通知次数精确停在 3 次
        service.moderateContent(task("c1", null, "text"));
        service.moderateContent(task("c1", "null", "text"));
        service.moderateContent(task("c1", "", "text"));
        verify(messageProducer, times(3)).sendNotification(any());

        // sendNotification 抛异常被吞 — 整个任务不逃逸，状态更新仍被再次尝试
        when(aiClient.moderate(anyString(), anyString()))
                .thenReturn(ModerationResult.needReview("敏感词"));
        doThrow(new RuntimeException("mq down")).when(messageProducer).sendNotification(any());
        assertDoesNotThrow(() -> service.moderateContent(task("c1", "u1", "text")));
        // updateContentState 总次数 = 7: 正常1 + db down 1 + redis down 1 + 非法userId×3 + mq down 1
        verify(contentService, times(7)).updateContentState("c1", 2);
        verify(messageProducer, times(4)).sendNotification(any());
    }

    @Test
    void moderateContent_rejected_branches() {
        when(aiClient.moderate(anyString(), anyString()))
                .thenReturn(ModerationResult.rejected("涉政", "politics"));
        service.moderateContent(task("c1", "u1", "text"));
        verify(contentService).updateContentState("c1", 3);
        verify(messageProducer).sendNotification(any());

        // updateContentState 抛异常被吞 — 拒绝通知必须仍然发出
        doThrow(new RuntimeException("db down")).when(contentService).updateContentState("c1", 3);
        assertDoesNotThrow(() -> service.moderateContent(task("c1", "u1", "text")));
        verify(messageProducer, times(2)).sendNotification(any());
    }

    @Test
    void moderateContent_aiClientThrows_degradeToManualReview() {
        when(aiClient.moderate(anyString(), anyString()))
                .thenThrow(new RuntimeException("ai timeout"));
        service.moderateContent(task("c1", "u1", "text"));
        // INFRA-001: 审核异常降级为待人工(state=2)，绝不默认通过
        verify(contentService).updateContentState("c1", 2);
        verify(listOps).leftPush("feige:review:manual:queue", "c1");
        verify(messageProducer, atLeastOnce()).sendNotification(any());

        // 降级后 updateContentState 也失败 — 入队与通知仍执行
        doThrow(new RuntimeException("db down")).when(contentService).updateContentState("c1", 2);
        assertDoesNotThrow(() -> service.moderateContent(task("c1", "u1", "text")));
        verify(listOps, times(2)).leftPush("feige:review:manual:queue", "c1");

        // 降级后 redis 也失败 — 通知仍执行（INFRA-001/MQ-3 链路完整性）
        doThrow(new RuntimeException("redis down")).when(listOps).leftPush(anyString(), any());
        assertDoesNotThrow(() -> service.moderateContent(task("c1", "u1", "text")));
        verify(messageProducer, times(3)).sendNotification(any());
    }

    @Test
    void moderateSync_returnsResult() {
        ModerationResult result = ModerationResult.approved();
        when(aiClient.moderate("c", "post")).thenReturn(result);
        org.junit.jupiter.api.Assertions.assertSame(result, service.moderateSync("c", "post"));
    }
}
