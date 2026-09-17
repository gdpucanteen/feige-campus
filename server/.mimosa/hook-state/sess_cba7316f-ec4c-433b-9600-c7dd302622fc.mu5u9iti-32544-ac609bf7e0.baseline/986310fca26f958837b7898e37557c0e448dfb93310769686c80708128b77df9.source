package com.feige.service;

import com.feige.service.domain.content.service.ContentSecurityService;
import com.feige.service.domain.content.service.WeChatContentModerationService;
import com.feige.service.domain.content.service.impl.ContentSecurityServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * T2.1: UGC 内容安全服务单元测试
 *
 * 覆盖:
 *  - checkText: 违规文本被拒(返回false)
 *  - checkText: 正常文本通过(返回true)
 *  - checkText: 空内容跳过校验(返回true)
 *  - checkText: Fail-Closed(审核不可用时拒绝)
 *  - checkImageAsync: 异步送审状态存入Redis(0=待审)
 *  - handleImageCallback: 回调拒绝时状态置为2
 *  - handleImageCallback: 回调通过时状态置为1
 *  - getAuditState: 无记录默认通过(1)
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
@DisplayName("T2.1: ContentSecurityService UGC内容安全")
class ContentSecurityServiceUnitTest {

    @Mock private WeChatContentModerationService moderationService;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;
    @Mock private org.springframework.beans.factory.ObjectProvider<com.feige.service.domain.content.service.ContentService> contentServiceProvider;

    private ContentSecurityService contentSecurityService;

    @BeforeEach
    void setUp() {
        contentSecurityService = new ContentSecurityServiceImpl(moderationService, redisTemplate, contentServiceProvider);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    @Nested
    @DisplayName("checkText 文本审核")
    class CheckTextTests {

        @Test
        @DisplayName("违规文本被拒(返回false)")
        void violationText_rejected() {
            when(moderationService.checkText("违规内容", "user001"))
                    .thenReturn(new WeChatContentModerationService.ModerationResult(
                            false, "内容包含违规信息", "politics"));

            assertFalse(contentSecurityService.checkText("违规内容", "user001"));
        }

        @Test
        @DisplayName("正常文本通过(返回true)")
        void normalText_passed() {
            when(moderationService.checkText("今天天气真好", "user001"))
                    .thenReturn(new WeChatContentModerationService.ModerationResult(
                            true, "pass", null));

            assertTrue(contentSecurityService.checkText("今天天气真好", "user001"));
        }

        @Test
        @DisplayName("空内容跳过校验(返回true)")
        void emptyContent_skipped() {
            assertTrue(contentSecurityService.checkText("", "user001"));
            assertTrue(contentSecurityService.checkText(null, "user001"));
            assertTrue(contentSecurityService.checkText("   ", "user001"));
        }

        @Test
        @DisplayName("Fail-Closed: 审核不可用时拒绝(返回false)")
        void moderationUnavailable_rejected() {
            when(moderationService.checkText(anyString(), anyString()))
                    .thenReturn(new WeChatContentModerationService.ModerationResult(
                            false, "内容审核服务暂不可用，请稍后重试", null));

            assertFalse(contentSecurityService.checkText("任意内容", "user001"));
        }
    }

    @Nested
    @DisplayName("checkImageAsync 图片异步审核")
    class CheckImageAsyncTests {

        @Test
        @DisplayName("异步送审成功: 状态存入Redis(0=待审)并记录trace映射")
        void asyncCheck_stateStoredAsPending() {
            when(moderationService.submitImageCheckAsync(anyString(), anyString()))
                    .thenReturn("trace-abc");

            contentSecurityService.checkImageAsync(
                    "https://oss.com/image.jpg", "content", "content001", "user001");

            verify(valueOperations).set(
                    eq("content:audit:content001"),
                    eq("0"),
                    any(Duration.class));
            verify(valueOperations).set(
                    eq("feige:audit:trace:trace-abc"),
                    eq("content001|content"),
                    any(Duration.class));
        }

        @Test
        @DisplayName("送审不可用: 先发后审兜底置为通过(1)")
        void asyncCheck_unavailable_fallbackToPassed() {
            when(moderationService.submitImageCheckAsync(anyString(), anyString()))
                    .thenReturn(null);

            contentSecurityService.checkImageAsync(
                    "https://oss.com/image.jpg", "content", "content002", "user001");

            verify(valueOperations).set(
                    eq("content:audit:content002"),
                    eq("1"),
                    any(Duration.class));
        }
    }

    @Nested
    @DisplayName("handleImageCallback 图片回调")
    class HandleImageCallbackTests {

        @Test
        @DisplayName("回调拒绝时状态置为2")
        void callbackRejected_stateSetTo2() {
            contentSecurityService.handleImageCallback("content001", "post", false, "porn");

            verify(valueOperations).set(
                    eq("content:audit:content001"),
                    eq("2"),
                    any(Duration.class));
        }

        @Test
        @DisplayName("回调通过时状态置为1")
        void callbackPassed_stateSetTo1() {
            contentSecurityService.handleImageCallback("content001", "post", true, null);

            verify(valueOperations).set(
                    eq("content:audit:content001"),
                    eq("1"),
                    any(Duration.class));
        }
    }

    @Nested
    @DisplayName("getAuditState 审核状态查询")
    class GetAuditStateTests {

        @Test
        @DisplayName("无记录默认通过(1)")
        void noRecord_defaultsToPassed() {
            when(valueOperations.get("content:audit:unknown")).thenReturn(null);

            assertEquals(1, contentSecurityService.getAuditState("unknown"));
        }

        @Test
        @DisplayName("有待审记录返回0")
        void pendingRecord_returns0() {
            when(valueOperations.get("content:audit:content001")).thenReturn("0");

            assertEquals(0, contentSecurityService.getAuditState("content001"));
        }

        @Test
        @DisplayName("有拒绝记录返回2")
        void rejectedRecord_returns2() {
            when(valueOperations.get("content:audit:content002")).thenReturn("2");

            assertEquals(2, contentSecurityService.getAuditState("content002"));
        }
    }
}
