package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.ai.service.AITokenService;
import com.feige.service.domain.ai.service.CozeService;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.ai.service.EsSearchService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AIController.aiSearch：AI 语义/ES/MySQL 降级 全分支
 */
class AIControllerCoverage2Test {

    @Mock private AITokenService aiTokenService;
    @Mock private ContentService contentService;
    @Mock private CozeService cozeService;
    @Mock private EsSearchService esSearchService;
    @Mock private com.feige.service.domain.ai.service.AIChatSessionService aiChatSessionService;
    @Mock private HttpServletRequest request;

    private AIController controller;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        controller = new AIController(aiTokenService, contentService, cozeService, esSearchService, aiChatSessionService);
        when(request.getAttribute("userId")).thenReturn("u1");
        when(request.getAttribute("schoolId")).thenReturn(1);
    }

    @Test
    void aiSearch_branches() {
        // 未登录 → UNAUTHORIZED
        when(request.getAttribute("userId")).thenReturn(null);
        assertThrows(BusinessException.class, () -> controller.aiSearch("hi", 0, request));
        when(request.getAttribute("userId")).thenReturn("u1");

        // searchWay=2 + ES 可用
        when(cozeService.expandSearchKeywords("hi")).thenReturn(List.of("hi", "hello"));
        when(esSearchService.isAvailable()).thenReturn(true);
        when(esSearchService.search("hi hello", 1, 0, 20, -1)).thenReturn(List.of(new Content()));
        assertEquals(1, ((java.util.List<?>) ((java.util.Map<?, ?>) controller.aiSearch("hi", 2, request).getData()).get("contents")).size());

        // searchWay=2 + ES 不可用 + 有记录
        when(esSearchService.isAvailable()).thenReturn(false);
        Page<Content> p1 = new Page<>();
        p1.setRecords(List.of(new Content()));
        when(contentService.searchContents(1, 20, 1, "hi", -1, "u1")).thenReturn(p1);
        assertEquals(1, ((java.util.List<?>) ((java.util.Map<?, ?>) controller.aiSearch("hi", 2, request).getData()).get("contents")).size());

        // searchWay=2 + ES 不可用 + 空
        when(contentService.searchContents(1, 20, 1, "hi", -1, "u1")).thenReturn(null);
        assertEquals(0, ((java.util.List<?>) ((java.util.Map<?, ?>) controller.aiSearch("hi", 2, request).getData()).get("contents")).size());

        // searchWay=0 + ES 可用
        when(esSearchService.isAvailable()).thenReturn(true);
        when(esSearchService.search("hi", 1, 0, 20, -1)).thenReturn(List.of(new Content()));
        assertEquals(1, ((java.util.List<?>) ((java.util.Map<?, ?>) controller.aiSearch("hi", 0, request).getData()).get("contents")).size());

        // searchWay=1 + ES 不可用 + 空 records
        when(esSearchService.isAvailable()).thenReturn(false);
        Page<Content> p2 = new Page<>();
        when(contentService.searchContents(1, 20, 1, "hi", -1, "u1")).thenReturn(p2);
        assertEquals(0, ((java.util.List<?>) ((java.util.Map<?, ?>) controller.aiSearch("hi", 1, request).getData()).get("contents")).size());

        verify(aiTokenService, times(5)).consumeToken("u1", 1);
    }
}
