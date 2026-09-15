package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.HotPostService;
import com.feige.service.domain.content.service.PlateModeratorService;
import com.feige.service.domain.content.service.PlateService;
import com.feige.service.domain.user.entity.School;
import com.feige.service.domain.user.service.SchoolService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ContentControllerModerationCoverageTest {
    @Mock ContentService contentService;
    @Mock SchoolService schoolService;
    @Mock PlateService plateService;
    @Mock HotPostService hotPostService;
    @Mock StringRedisTemplate redisTemplate;
    @Mock PlateModeratorService plateModeratorService;
    @Mock ValueOperations<String, String> valueOperations;
    @Mock HttpServletRequest request;
    @InjectMocks ContentController controller;

    @BeforeEach
    void requestAttributes() {
        when(request.getAttribute("userId")).thenReturn("moderator");
        when(request.getAttribute("schoolId")).thenReturn(7);
    }

    @Test
    void publishAnonymousOverridesClientTypeAndSearchTruncatesLongKeyword() {
        var dto = new com.feige.web.dto.content.ContentPublishDTO();
        dto.setTitle("title");
        dto.setContentText("body");
        dto.setContentType(1);
        dto.setIsAnonymous(true);
        when(contentService.publishContent(any(Content.class))).thenAnswer(i -> i.getArgument(0));
        var published = controller.publish(dto, request).getData();
        assertEquals(2, published.getContentType());
        assertEquals(7, published.getSchoolId());

        Page<Content> page = new Page<>(1, 10);
        when(contentService.searchContents(eq(1), eq(10), eq(7), anyString(), eq(-1), isNull())).thenReturn(page);
        controller.searchContents(1, 10, "x".repeat(60), -1, null, request);
        verify(contentService).searchContents(1, 10, 7, "x".repeat(50), -1, null);
    }

    @Test
    void cacheHitReturnsCachedPageAndTopAndTopicUseJwtSchool() {
        when(request.getAttribute("userId")).thenReturn(null);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        String json = "{\"list\":[],\"total\":0,\"page\":1,\"pageSize\":10,\"hasMore\":false}";
        when(valueOperations.get(anyString())).thenReturn(json);
        assertNotNull(controller.getHomeContents(1, 10, "", "hot", -1, null, null, request).getData());
        verify(contentService, never()).getHomeContents(anyInt(), anyInt(), anyInt(), anyString(), anyString(), anyInt(), any());

        when(contentService.getTopContents(7, "p1")).thenReturn(List.of(new Content()));
        assertEquals(1, controller.getTopContents("p1", request).getData().size());
        when(contentService.getTopicDetail("campus", 7)).thenReturn(Map.of("tag", "campus"));
        assertEquals("campus", controller.getTopicDetail("campus", request).getData().get("tag"));
        Page<Content> solved = new Page<>(1, 10);
        solved.setRecords(List.of(new Content()));
        when(contentService.getSolvedContents(1, 10, 7)).thenReturn(solved);
        assertEquals(1, controller.getSolvedContents(1, 10, request).getData().getList().size());
    }

    @Test
    void moderatorActionsRejectMissingOrUnauthorizedAndDelegateAuthorized() {
        Content content = new Content().setContentId("c1");
        when(contentService.getContentDetail("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> controller.moderateDelete("missing", request));
        when(contentService.getContentDetail("c1")).thenReturn(content);
        when(plateModeratorService.canManageContent("moderator", content)).thenReturn(false);
        assertThrows(BusinessException.class, () -> controller.moderateDelete("c1", request));
        when(plateModeratorService.canManageContent("moderator", content)).thenReturn(true);
        assertEquals(200, controller.moderateDelete("c1", request).getCode());
        // 收尾9修复: 版主删除应走 deleteContentByModerator（跳过帖主校验），而非 deleteContent
        verify(contentService).deleteContentByModerator("c1", "moderator");
        verify(contentService, never()).deleteContent("c1", "moderator");
        controller.moderateToggleTop("c1", true, request);
        controller.moderateToggleTop("c1", false, request);
        controller.moderateToggleSpecial("c1", true, request);
        controller.moderateToggleSpecial("c1", false, request);
        controller.moderateFold("c1", null, request);
        controller.moderateFold("c1", "reason", request);
        verify(contentService).toggleTop("c1", true);
        verify(contentService).toggleSpecial("c1", false);
        verify(contentService).foldContent("c1", "moderator", "reason");
        verify(contentService).foldContent("c1", "moderator", "版主折叠");
    }

    @Test
    void moderatorCheckSolvedForwardAndSchoolSecretsBehaveSafely() {
        when(contentService.getContentDetail("missing")).thenReturn(null);
        assertFalse(controller.checkModerator("missing", request).getData());
        Content content = new Content().setContentId("c1");
        when(contentService.getContentDetail("c1")).thenReturn(content);
        when(plateModeratorService.canManageContent("moderator", content)).thenReturn(true);
        assertTrue(controller.checkModerator("c1", request).getData());
        controller.toggleSolved("c1", true, request);
        controller.toggleSolved("c1", false, request);
        controller.forward("c1", request);
        verify(contentService).toggleSolved("c1", "moderator", true);
        verify(contentService).incrementForward("c1");

        School school = new School().setAppSecret("secret");
        when(schoolService.getSchoolList(any())).thenReturn(List.of(school));
        assertNull(controller.getSchoolList(null).getData().get(0).getAppSecret());
    }
}
