package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.Topic;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.TopicService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ContentEnhancedControllerCoverageTest {
    @Mock ContentService contentService;
    @Mock TopicService topicService;
    @Mock HttpServletRequest request;
    @InjectMocks ContentEnhancedController controller;

    @BeforeEach
    void bindRequestContext() {
        when(request.getAttribute("userId")).thenReturn("u1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void forwardWithCommentBuildsSafeContentAndRejectsMissingOriginal() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("u1", null,
                        List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_USER"))));
        Content original = new Content().setContentId("c1").setUserId("anonymous").setTitle("原帖").setContentText("正文")
                .setPlateId("p1");
        when(request.getAttribute("schoolId")).thenReturn(8);
        when(contentService.getContentDetail("c1")).thenReturn(original);
        when(contentService.publishContent(any(Content.class))).thenAnswer(invocation -> invocation.getArgument(0));
        var result = controller.forwardContentWithComment("c1", "补充", request);
        assertEquals(200, result.getCode());
        Content forwarded = result.getData();
        assertEquals("u1", forwarded.getUserId());
        assertEquals(8, forwarded.getSchoolId());
        assertEquals(3, forwarded.getContentType());
        assertTrue(forwarded.getContentText().contains("匿名用户"));
        verify(contentService).incrementForward("c1");
        when(contentService.getContentDetail("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> controller.forwardContentWithComment("missing", null, request));
    }

    @Test
    void topicEndpointsHandleStateSubscriptionsAndLists() {
        Topic active = new Topic().setId("t1").setName("考试").setState(0);
        when(topicService.getById("t1")).thenReturn(active);
        // 收尾11修复: by-name 改为只读查询（list+LambdaQueryWrapper），不再自动建话题
        when(topicService.list(any(com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class)))
                .thenReturn(List.of(active));
        when(topicService.toggleSubscribe("t1", "u1")).thenReturn(true, false);
        when(topicService.isSubscribed("t1", "u1")).thenReturn(true);
        when(topicService.getHotTopics(5)).thenReturn(List.of(active));
        when(topicService.getOfficialTopics()).thenReturn(List.of(active));
        when(topicService.getUserSubscribedTopics("u1")).thenReturn(List.of(active));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("u1", null,
                        List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_USER"))));

        assertSame(active, controller.getTopicDetail("t1").getData());
        assertSame(active, controller.getTopicByName("考试").getData());
        // 不存在的话题应 404 而非自动创建（后续端点均不再走 by-name 只读查询，无需重新桩化 list）
        when(topicService.list(any(com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class)))
                .thenReturn(List.of());
        assertThrows(BusinessException.class, () -> controller.getTopicByName("不存在的话题"));
        assertTrue(controller.toggleSubscribeTopic("t1", request).getData());
        assertFalse(controller.toggleSubscribeTopic("t1", request).getData());
        assertTrue(controller.isSubscribed("t1", request).getData());
        assertEquals(1, controller.getHotTopics(5).getData().size());
        assertEquals(1, controller.getOfficialTopics().getData().size());
        assertEquals(1, controller.getMySubscribedTopics(request).getData().size());
        Topic disabled = new Topic().setState(1);
        when(topicService.getById("disabled")).thenReturn(disabled);
        assertThrows(BusinessException.class, () -> controller.getTopicDetail("disabled"));
    }
}
