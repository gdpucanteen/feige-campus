package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.operation.entity.PageTemplate;
import com.feige.service.domain.operation.service.PageTemplateService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.*;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("页面编辑器控制器测试")
class PageBuilderControllerTest {

    @InjectMocks
    private PageBuilderController pageBuilderController;

    @Mock
    private PageTemplateService pageTemplateService;

    @Mock
    private HttpServletRequest request;

    private void setAdminContext() {
        Authentication auth = new UsernamePasswordAuthenticationToken(
                "admin", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private void setUserContext() {
        Authentication auth = new UsernamePasswordAuthenticationToken(
                "user", null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("正常场景 - 获取页面列表")
    void testList_success() {
        when(pageTemplateService.listAll()).thenReturn(List.of(new PageTemplate()));

        CommonResult<List<PageTemplate>> result = pageBuilderController.list();

        assertEquals(200, result.getCode());
        assertFalse(result.getData().isEmpty());
    }

    @Test
    @DisplayName("正常场景 - 获取页面详情")
    void testDetail_success() {
        PageTemplate template = new PageTemplate();
        template.setId(1L);
        when(pageTemplateService.getPageById(1L)).thenReturn(template);

        CommonResult<PageTemplate> result = pageBuilderController.detail(1L);

        assertEquals(200, result.getCode());
        assertEquals(1L, result.getData().getId());
    }

    @Test
    @DisplayName("正常场景 - 管理员保存页面")
    void testSave_admin_success() {
        setAdminContext();
        PageTemplate saved = new PageTemplate();
        saved.setId(1L);
        when(pageTemplateService.savePage(any())).thenReturn(saved);

        PageBuilderController.SavePageRequest req = new PageBuilderController.SavePageRequest();
        req.setPageName("首页");
        req.setPageKey("home");
        req.setPageType(1);
        req.setSchema("{\"layout\":\"grid\"}");

        CommonResult<PageTemplate> result = pageBuilderController.save(req, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("权限校验 - 非管理员保存页面抛出FORBIDDEN")
    void testSave_notAdmin_throwsException() {
        setUserContext();

        PageBuilderController.SavePageRequest req = new PageBuilderController.SavePageRequest();

        assertThrows(BusinessException.class, () -> pageBuilderController.save(req, request));
    }

    @Test
    @DisplayName("参数校验 - 页面配置JSON过大抛出异常")
    void testSave_schemaTooLarge_throwsException() {
        setAdminContext();

        PageBuilderController.SavePageRequest req = new PageBuilderController.SavePageRequest();
        req.setSchema("a".repeat(500_001));

        assertThrows(BusinessException.class, () -> pageBuilderController.save(req, request));
    }

    @Test
    @DisplayName("正常场景 - 管理员删除页面")
    void testDelete_admin_success() {
        setAdminContext();
        doNothing().when(pageTemplateService).deleteById(1L);

        CommonResult<Void> result = pageBuilderController.delete(1L, request);

        assertEquals(200, result.getCode());
        verify(pageTemplateService).deleteById(1L);
    }

    @Test
    @DisplayName("权限校验 - 非管理员删除页面抛出FORBIDDEN")
    void testDelete_notAdmin_throwsException() {
        setUserContext();
        assertThrows(BusinessException.class, () -> pageBuilderController.delete(1L, request));
    }

    @Test
    @DisplayName("正常场景 - 管理员发布页面")
    void testPublish_admin_success() {
        setAdminContext();
        doNothing().when(pageTemplateService).publish(1L);

        CommonResult<Void> result = pageBuilderController.publish(1L, request);

        assertEquals(200, result.getCode());
        verify(pageTemplateService).publish(1L);
    }

    @Test
    @DisplayName("权限校验 - 非管理员发布页面抛出FORBIDDEN")
    void testPublish_notAdmin_throwsException() {
        setUserContext();
        assertThrows(BusinessException.class, () -> pageBuilderController.publish(1L, request));
    }

    @Test
    @DisplayName("正常场景 - 获取已发布页面")
    void testGetPublished_success() {
        PageTemplate page = new PageTemplate();
        page.setId(1L);
        when(pageTemplateService.getPublishedByKey("home")).thenReturn(page);

        CommonResult<PageTemplate> result = pageBuilderController.getPublished("home");

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 获取不存在的已发布页面抛出异常")
    void testGetPublished_notFound_throwsException() {
        when(pageTemplateService.getPublishedByKey("nonexist")).thenReturn(null);

        assertThrows(BusinessException.class, () -> pageBuilderController.getPublished("nonexist"));
    }
}
