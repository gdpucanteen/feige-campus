package com.feige.service;

import com.feige.service.domain.content.service.ContentSecurityService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.WeChatContentModerationService;
import com.feige.service.domain.content.service.impl.ContentSecurityServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * ContentSecurityServiceImpl：checkText / checkImageAsync / handleImageCallback / getAuditState 全分支
 */
class ContentSecurityServiceCoverage2Test {

    @Mock private WeChatContentModerationService weChatService;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOps;
    @Mock private ObjectProvider<ContentService> provider;
    @Mock private ContentService contentService;

    private ContentSecurityService service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = new ContentSecurityServiceImpl(weChatService, redisTemplate, provider);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOps);
    }

    @Test
    void checkText_emptyAndPassedAndBlocked() {
        assertTrue(service.checkText("", "u1"));
        assertTrue(service.checkText("   ", "u1"));
        when(weChatService.checkText("hello", "u1"))
                .thenReturn(new WeChatContentModerationService.ModerationResult(true, "pass", null));
        assertTrue(service.checkText("hello", "u1"));
        when(weChatService.checkText("bad", "u1"))
                .thenReturn(new WeChatContentModerationService.ModerationResult(false, "违规", "porn"));
        assertFalse(service.checkText("bad", "u1"));
    }

    @Test
    void checkImageAsync_traceAndFallback() {
        when(weChatService.submitImageCheckAsync("http://img", "u1")).thenReturn("trace-1");
        service.checkImageAsync("http://img", "content", "c1", "u1");
        verify(valueOps).set("content:audit:c1", "0", java.time.Duration.ofDays(7));
        verify(valueOps).set("feige:audit:trace:trace-1", "c1|content", java.time.Duration.ofDays(7));

        when(weChatService.submitImageCheckAsync("http://img2", "u1")).thenReturn(null);
        service.checkImageAsync("http://img2", "content", "c2", "u1");
        verify(valueOps).set("content:audit:c2", "1", java.time.Duration.ofDays(7));
    }

    @Test
    void handleImageCallback_passedAndBlocked() {
        service.handleImageCallback("c1", "content", true, null);
        verify(valueOps).set("content:audit:c1", "1", java.time.Duration.ofDays(7));

        when(provider.getIfAvailable()).thenReturn(contentService);
        service.handleImageCallback("c1", "content", false, "porn");
        verify(valueOps).set("content:audit:c1", "2", java.time.Duration.ofDays(7));
        verify(contentService).updateContentState("c1", 3);

        // 非 content 类型不联动下架
        service.handleImageCallback("c1", "comment", false, "porn");
        verify(contentService, times(1)).updateContentState(anyString(), anyInt());

        // provider 无服务 → 跳过
        when(provider.getIfAvailable()).thenReturn(null);
        service.handleImageCallback("c1", "content", false, "porn");

        // 联动下架抛异常被吞
        when(provider.getIfAvailable()).thenReturn(contentService);
        doThrow(new RuntimeException("db down")).when(contentService).updateContentState("c1", 3);
        service.handleImageCallback("c1", "content", false, "porn");
    }

    @Test
    void getAuditState_branches() {
        when(valueOps.get("content:audit:c1")).thenReturn(null);
        assertEquals(1, service.getAuditState("c1"));
        when(valueOps.get("content:audit:c1")).thenReturn("2");
        assertEquals(2, service.getAuditState("c1"));
        when(valueOps.get("content:audit:c1")).thenReturn("not-a-number");
        assertEquals(1, service.getAuditState("c1"));
    }
}
