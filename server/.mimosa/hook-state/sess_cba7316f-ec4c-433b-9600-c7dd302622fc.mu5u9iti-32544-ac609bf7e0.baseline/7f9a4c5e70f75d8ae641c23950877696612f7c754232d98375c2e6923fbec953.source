package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.TopicService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * ContentEnhancedController.forwardContentWithComment：转发帖 全分支
 */
class ContentEnhancedControllerCoverage2Test {

    @Mock private ContentService contentService;
    @Mock private TopicService topicService;
    @Mock private HttpServletRequest request;

    private ContentEnhancedController controller;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        controller = new ContentEnhancedController(contentService, topicService);
        when(request.getAttribute("userId")).thenReturn("u1");
        when(request.getAttribute("schoolId")).thenReturn(1);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private Content original(String userId, String title, String text) {
        Content c = new Content();
        c.setUserId(userId);
        c.setTitle(title);
        c.setContentText(text);
        c.setPlateId("9");
        return c;
    }

    @Test
    void forward_branches() {
        // 原帖不存在 → 404
        when(contentService.getContentDetail("c1")).thenReturn(null);
        assertThrows(BusinessException.class, () -> controller.forwardContentWithComment("c1", "hi", request));

        // 带评论 + 匿名作者 + 长标题/长内容
        Content orig = original("anonymous", "t".repeat(120), "x".repeat(600));
        when(contentService.getContentDetail("c1")).thenReturn(orig);
        Content result = new Content();
        when(contentService.publishContent(any())).thenReturn(result);
        assertSame(result, controller.forwardContentWithComment("c1", "评论内容", request).getData());
        verify(contentService).incrementForward("c1");

        // 无评论 + 普通作者 + 短内容
        Content orig2 = original("u9", "短标题", "正文");
        when(contentService.getContentDetail("c2")).thenReturn(orig2);
        controller.forwardContentWithComment("c2", null, request);
        verify(contentService, times(2)).publishContent(any());
    }

    @Test
    void forward_commentTooLong_rejected() {
        // BUG-8修复: 转发附言超1000字应拒绝且不创建新帖
        String longComment = "a".repeat(1001);
        assertThrows(BusinessException.class,
                () -> controller.forwardContentWithComment("c1", longComment, request));
        verify(contentService, never()).publishContent(any());
        verify(contentService, never()).incrementForward(any());
    }
}
