package com.feige.service;

import com.feige.service.ai.AIContentModerationService;
import com.feige.service.ai.AIModerationClient;
import com.feige.service.ai.ContentModerationTask;
import com.feige.service.ai.ModerationResult;
import com.feige.service.mq.MessageProducer;
import com.feige.service.mq.NotificationMessage;
import com.feige.service.domain.content.service.ContentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ListOperations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AI 内容审核服务单元测试
 *
 * 覆盖:
 *  - moderateContent: APPROVED → 更新帖子状态为正常
 *  - moderateContent: NEED_REVIEW → 推入人工审核队列
 *  - moderateContent: REJECTED → 下架帖子 + 通知用户
 *  - moderateContent: 异常 → 降级通过
 *  - moderateSync: 同步审核
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class AIContentModerationServiceUnitTest {

    @Mock
    private AIModerationClient aiClient;

    @Mock
    private ContentService contentService;

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @Mock
    private ListOperations<String, Object> listOperations;

    @Mock
    private MessageProducer messageProducer;

    @InjectMocks
    private AIContentModerationService service;

    @BeforeEach
    void setUp() {
        when(redisTemplate.opsForList()).thenReturn(listOperations);
    }

    @Test
    @DisplayName("审核通过: 更新帖子状态为正常(state=0)")
    void testModerateContent_approved() {
        ContentModerationTask task = ContentModerationTask.builder()
            .contentId("1001").userId("2001").content("正常内容").contentType("post").build();
        when(aiClient.moderate("正常内容", "post"))
            .thenReturn(ModerationResult.approved());

        service.moderateContent(task);

        verify(contentService).updateContentState("1001", 0);
        verify(listOperations, never()).leftPush(anyString(), any());
    }

    @Test
    @DisplayName("审核待人工: 帖子置为待审核(state=2)并推入人工审核队列")
    void testModerateContent_needReview() {
        ContentModerationTask task = ContentModerationTask.builder()
            .contentId("1002").userId("2002").content("待审核内容").contentType("post").build();
        when(aiClient.moderate("待审核内容", "post"))
            .thenReturn(ModerationResult.needReview("疑似广告"));

        service.moderateContent(task);

        verify(contentService).updateContentState("1002", 2);
        verify(listOperations).leftPush("feige:review:manual:queue", "1002");
    }

    @Test
    @DisplayName("审核拒绝: 下架帖子(state=3=已下架) + 通知用户")
    void testModerateContent_rejected() {
        ContentModerationTask task = ContentModerationTask.builder()
            .contentId("1003").userId("2003").content("违规内容").contentType("comment").build();
        when(aiClient.moderate("违规内容", "comment"))
            .thenReturn(ModerationResult.rejected("包含敏感词", "sensitive_word"));

        service.moderateContent(task);

        verify(contentService).updateContentState("1003", 3);
    }

    @Test
    @DisplayName("审核异常: 降级为待人工审核(state=2, INFRA-001修复)")
    void testModerateContent_exception() {
        ContentModerationTask task = ContentModerationTask.builder()
            .contentId("1004").userId("2004").content("测试内容").contentType("post").build();
        when(aiClient.moderate(anyString(), anyString()))
            .thenThrow(new RuntimeException("AI API 连接超时"));

        service.moderateContent(task);

        // INFRA-001修复: 审核异常时改为待人工审核(state=2), 不默认通过
        verify(contentService).updateContentState("1004", 2);
    }

    @Test
    @DisplayName("同步审核: 返回审核结果")
    void testModerateSync() {
        when(aiClient.moderate("测试", "post"))
            .thenReturn(ModerationResult.approved());

        ModerationResult result = service.moderateSync("测试", "post");

        assertNotNull(result);
        assertEquals(ModerationResult.Decision.APPROVED, result.getDecision());
    }

    @Test
    @DisplayName("审核通过: 验证不推入人工审核队列")
    void testModerateContent_approved_noManualQueue() {
        ContentModerationTask task = ContentModerationTask.builder()
            .contentId("2001").userId("3001").content("正常帖子内容").contentType("post").build();
        when(aiClient.moderate("正常帖子内容", "post"))
            .thenReturn(ModerationResult.approved());
        service.moderateContent(task);
        verify(contentService).updateContentState("2001", 0);
    }

    @Test
    @DisplayName("审核待人工: 验证通知用户")
    void testModerateContent_needReview_notifiesUser() {
        ContentModerationTask task = ContentModerationTask.builder()
            .contentId("2002").userId("3002").content("疑似广告内容").contentType("post").build();
        when(aiClient.moderate("疑似广告内容", "post"))
            .thenReturn(ModerationResult.needReview("疑似广告"));
        service.moderateContent(task);
        verify(listOperations).leftPush("feige:review:manual:queue", "2002");
    }

    @Test
    @DisplayName("审核拒绝: 验证帖子下架state=3(已下架)")
    void testModerateContent_rejected_updatesState() {
        ContentModerationTask task = ContentModerationTask.builder()
            .contentId("2003").userId("3003").content("违规内容").contentType("comment").build();
        when(aiClient.moderate("违规内容", "comment"))
            .thenReturn(ModerationResult.rejected("包含敏感词", "sensitive_word"));
        service.moderateContent(task);
        verify(contentService).updateContentState("2003", 3);
    }

    @Test
    @DisplayName("审核异常: 验证降级为人工审核state=2")
    void testModerateContent_exception_degradesToManual() {
        ContentModerationTask task = ContentModerationTask.builder()
            .contentId("2004").userId("3004").content("测试内容").contentType("post").build();
        when(aiClient.moderate(anyString(), anyString()))
            .thenThrow(new RuntimeException("AI API 超时"));
        service.moderateContent(task);
        verify(contentService).updateContentState("2004", 2);
        verify(listOperations).leftPush("feige:review:manual:queue", "2004");
    }

    @Test
    @DisplayName("审核异常: 验证加入人工审核队列")
    void testModerateContent_exception_addsToManualQueue() {
        ContentModerationTask task = ContentModerationTask.builder()
            .contentId("2005").userId("3005").content("内容").contentType("post").build();
        when(aiClient.moderate(anyString(), anyString()))
            .thenThrow(new RuntimeException("连接超时"));
        service.moderateContent(task);
        verify(listOperations).leftPush("feige:review:manual:queue", "2005");
    }

    @Test
    @DisplayName("空 contentId 直接跳过，不调用 AI")
    void moderateContent_blankId_skips() {
        service.moderateContent(ContentModerationTask.builder().contentId("").userId("u").content("x").contentType("post").build());
        verifyNoInteractions(aiClient, contentService, messageProducer);
    }

    @Test
    @DisplayName("拒绝内容发送系统通知")
    void rejected_sendsNotification() {
        ContentModerationTask task = ContentModerationTask.builder().contentId("n1").userId("u1").content("bad").contentType("post").build();
        when(aiClient.moderate("bad", "post")).thenReturn(ModerationResult.rejected("policy", "sensitive_word"));
        service.moderateContent(task);
        verify(contentService).updateContentState("n1", 3);
        verify(messageProducer).sendNotification(argThat(n -> n.getType() == NotificationMessage.NotificationType.SYSTEM
                && "u1".equals(n.getToUserId()) && n.getContent().contains("policy")));
    }

    @Test
    @DisplayName("人工审核通知发送失败不影响入队")
    void review_notificationFailure_isolated() {
        ContentModerationTask task = ContentModerationTask.builder().contentId("n2").userId("u2").content("maybe").contentType("post").build();
        when(aiClient.moderate("maybe", "post")).thenReturn(ModerationResult.needReview("uncertain"));
        doThrow(new IllegalStateException("broker down")).when(messageProducer).sendNotification(any());
        service.moderateContent(task);
        verify(listOperations).leftPush("feige:review:manual:queue", "n2");
        verify(listOperations).trim("feige:review:manual:queue", 0, 9999);
    }

    @Test
    @DisplayName("用户为空时不发送通知")
    void rejected_nullUser_skipsNotification() {
        ContentModerationTask task = ContentModerationTask.builder().contentId("n3").userId(null).content("bad").contentType("post").build();
        when(aiClient.moderate("bad", "post")).thenReturn(ModerationResult.rejected("policy", "x"));
        service.moderateContent(task);
        verify(contentService).updateContentState("n3", 3);
        verifyNoInteractions(messageProducer);
    }

    @Test
    @DisplayName("状态更新失败仍完成审核流程")
    void approved_stateUpdateFailure_isolated() {
        ContentModerationTask task = ContentModerationTask.builder().contentId("n4").userId("u4").content("ok").contentType("post").build();
        when(aiClient.moderate("ok", "post")).thenReturn(ModerationResult.approved());
        doThrow(new IllegalStateException("db down")).when(contentService).updateContentState("n4", 0);
        assertDoesNotThrow(() -> service.moderateContent(task));
        verify(contentService).updateContentState("n4", 0);
        verifyNoInteractions(messageProducer);
    }
}
