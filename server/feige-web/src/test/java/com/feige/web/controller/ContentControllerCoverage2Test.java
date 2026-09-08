package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.Plate;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.HotPostService;
import com.feige.service.domain.content.service.PlateModeratorService;
import com.feige.service.domain.content.service.PlateService;
import com.feige.service.domain.user.entity.School;
import com.feige.service.domain.user.service.SchoolService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * ContentController：热帖库/版主置顶加精折叠 全分支
 */
class ContentControllerCoverage2Test {

    @Mock private ContentService contentService;
    @Mock private SchoolService schoolService;
    @Mock private PlateService plateService;
    @Mock private HotPostService hotPostService;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private PlateModeratorService plateModeratorService;
    @Mock private HttpServletRequest request;

    private ContentController controller;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        controller = new ContentController(contentService, schoolService, plateService,
                hotPostService, redisTemplate, plateModeratorService);
        when(request.getAttribute("userId")).thenReturn("mod1");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(plateModeratorService.canManageContent(eq("mod1"), any())).thenReturn(true);
    }

    @Test
    void hotPostLibrary() {
        when(hotPostService.getHotPostLibraryDetail(1)).thenReturn(java.util.List.of(java.util.Map.of("id", "h1")));
        assertEquals(1, ((java.util.List<?>) controller.getHotPostLibrary(request).getData()).size());
        when(request.getAttribute("schoolId")).thenReturn(null);
        controller.getHotPostLibrary(request);
    }

    @Test
    void moderateToggleTop() {
        Content c = new Content();
        when(contentService.getContentDetail("c1")).thenReturn(c);
        controller.moderateToggleTop("c1", true, request);
        verify(contentService).toggleTop("c1", true);
        controller.moderateToggleTop("c1", false, request);
        verify(contentService).toggleTop("c1", false);
        when(contentService.getContentDetail("c1")).thenReturn(null);
        assertThrows(BusinessException.class, () -> controller.moderateToggleTop("c1", true, request));
        when(contentService.getContentDetail("c1")).thenReturn(c);
        when(plateModeratorService.canManageContent("mod1", c)).thenReturn(false);
        assertThrows(BusinessException.class, () -> controller.moderateToggleTop("c1", true, request));
    }

    @Test
    void moderateToggleSpecial() {
        Content c = new Content();
        when(contentService.getContentDetail("c1")).thenReturn(c);
        controller.moderateToggleSpecial("c1", true, request);
        verify(contentService).toggleSpecial("c1", true);
        controller.moderateToggleSpecial("c1", false, request);
        when(contentService.getContentDetail("c1")).thenReturn(null);
        assertThrows(BusinessException.class, () -> controller.moderateToggleSpecial("c1", true, request));
    }

    @Test
    void moderateFold() {
        Content c = new Content();
        when(contentService.getContentDetail("c1")).thenReturn(c);
        controller.moderateFold("c1", null, request);
        verify(contentService).foldContent(eq("c1"), eq("mod1"), anyString());
        controller.moderateFold("c1", "广告", request);
        verify(contentService).foldContent("c1", "mod1", "广告");
        when(contentService.getContentDetail("c1")).thenReturn(null);
        assertThrows(BusinessException.class, () -> controller.moderateFold("c1", "x", request));
    }
}
