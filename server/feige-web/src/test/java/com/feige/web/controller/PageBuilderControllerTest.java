package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.operation.entity.PageTemplate;
import com.feige.service.domain.operation.service.PageTemplateService;
import com.feige.service.domain.operation.service.PageTemplateDraftCommand;
import com.feige.service.domain.operation.service.PageTemplateDraftResult;
import com.feige.service.domain.operation.service.PageTemplateReleaseResult;
import com.feige.service.domain.operation.entity.PageTemplateRevision;
import com.feige.service.domain.operation.service.PageTemplateRollbackCommand;
import com.feige.service.domain.operation.service.PageTemplatePublishCommand;
import com.feige.common.result.PageResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import jakarta.servlet.http.HttpServletRequest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 页面编辑器控制器测试
 * 注意: @PreAuthorize 鉴权由 Spring Security 拦截器在 Web 层执行，
 * 纯 Mockito 单元测试不触发拦截器，因此鉴权测试在集成测试中覆盖。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("页面编辑器控制器测试")
class PageBuilderControllerTest {

    @InjectMocks
    private PageBuilderController pageBuilderController;

    @Mock
    private PageTemplateService pageTemplateService;

    @Mock
    private HttpServletRequest request;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("正常场景 - 获取页面列表")
    void testList_success() {
        when(pageTemplateService.listAll(null)).thenReturn(List.of(new PageTemplate()));

        CommonResult<List<PageTemplate>> result = pageBuilderController.list(request);

        assertEquals(200, result.getCode());
        assertFalse(result.getData().isEmpty());
    }

    @Test
    @DisplayName("正常场景 - 获取页面详情")
    void testDetail_success() {
        PageTemplate template = new PageTemplate();
        template.setId(1L);
        when(pageTemplateService.getPageById(1L, null)).thenReturn(template);

        CommonResult<PageTemplate> result = pageBuilderController.detail(1L, request);

        assertEquals(200, result.getCode());
        assertEquals(1L, result.getData().getId());
    }

    @Test
    @DisplayName("正常场景 - 保存页面")
    void testSave_success() {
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
    @DisplayName("参数校验 - 页面配置JSON过大抛出异常")
    void testSave_schemaTooLarge_throwsException() {
        PageBuilderController.SavePageRequest req = new PageBuilderController.SavePageRequest();
        req.setPageName("测试");
        req.setPageKey("test");
        req.setSchema("a".repeat(500_001));

        assertThrows(BusinessException.class, () -> pageBuilderController.save(req, request));
    }

    @Test
    @DisplayName("参数校验 - 非法JSON schema拒绝保存")
    void testSave_malformedSchema_throwsException() {
        PageBuilderController.SavePageRequest req = new PageBuilderController.SavePageRequest();
        req.setPageName("测试");
        req.setPageKey("malformed");
        req.setSchema("{\"blocks\":[");

        assertThrows(BusinessException.class, () -> pageBuilderController.save(req, request));
        verifyNoInteractions(pageTemplateService);
    }

    @Test
    @DisplayName("版本化草稿保存会先清洗 schema")
    void testSaveDraft_sanitizesSchemaBeforeDelegating() {
        PageBuilderController.SavePageRequest req = new PageBuilderController.SavePageRequest();
        req.setPageName("测试");
        req.setPageKey("draft");
        req.setSchema("{\"schemaVersion\":1,\"blocks\":[{\"type\":\"rich-text\",\"props\":{\"content\":\"<img src='x' onerror='alert(1)'>\"}}]}");

        when(pageTemplateService.saveDraft(any(PageTemplateDraftCommand.class)))
                .thenReturn(null);

        pageBuilderController.saveDraft(req, request);

        ArgumentCaptor<PageTemplateDraftCommand> captor = ArgumentCaptor.forClass(PageTemplateDraftCommand.class);
        verify(pageTemplateService).saveDraft(captor.capture());
        String schema = captor.getValue().schema();
        assertNotNull(schema);
        assertFalse(schema.contains("onerror"));
    }

    @Test
    @DisplayName("正常场景 - 删除页面")
    void testDelete_success() {
        doNothing().when(pageTemplateService).deleteById(1L, null);

        CommonResult<Void> result = pageBuilderController.delete(1L, request);

        assertEquals(200, result.getCode());
        verify(pageTemplateService).deleteById(1L, null);
    }

    @Test
    @DisplayName("正常场景 - 发布页面")
    void testPublish_success() {
        doNothing().when(pageTemplateService).publish(1L, null);

        CommonResult<Void> result = pageBuilderController.publish(1L, request);

        assertEquals(200, result.getCode());
        verify(pageTemplateService).publish(1L, null);
    }

    @Test
    @DisplayName("正常场景 - 获取已发布页面")
    void testGetPublished_success() {
        PageTemplate page = new PageTemplate();
        page.setId(1L);
        when(pageTemplateService.getPublishedByKey("home", null)).thenReturn(page);

        CommonResult<PageTemplate> result = pageBuilderController.getPublished("home", request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 获取不存在的已发布页面抛出异常")
    void testGetPublished_notFound_throwsException() {
        when(pageTemplateService.getPublishedByKey("nonexist", null)).thenReturn(null);

        assertThrows(BusinessException.class, () -> pageBuilderController.getPublished("nonexist", request));
    }

    @Test
    @DisplayName("版本列表会夹紧页码和页大小并传递学校")
    void testVersions_clampsPagination() {
        when(request.getAttribute("schoolId")).thenReturn(3);
        PageResult<PageTemplateRevision> expected = PageResult.of(List.of(), 0, 1, 100);
        when(pageTemplateService.listVersions(9L, 1, 100, 3)).thenReturn(expected);

        CommonResult<PageResult<PageTemplateRevision>> result = pageBuilderController.versions(9L, 0, 999, request);

        assertEquals(200, result.getCode());
        assertSame(expected, result.getData());
        verify(pageTemplateService).listVersions(9L, 1, 100, 3);
    }

    @Test
    @DisplayName("版本详情会按模板、版本和学校查询")
    void testVersion_success() {
        when(request.getAttribute("schoolId")).thenReturn(4);
        PageTemplateRevision revision = new PageTemplateRevision();
        when(pageTemplateService.getVersion(2L, 8L, 4)).thenReturn(revision);

        CommonResult<PageTemplateRevision> result = pageBuilderController.version(2L, 8L, request);

        assertEquals(200, result.getCode());
        assertSame(revision, result.getData());
        verify(pageTemplateService).getVersion(2L, 8L, 4);
    }

    @Test
    @DisplayName("发布版本会构造带操作者和发布元数据的命令")
    void testPublishVersion_buildsCommand() {
        when(request.getAttribute("schoolId")).thenReturn(5);
        when(request.getAttribute("userId")).thenReturn("actor-5");
        PageTemplateReleaseResult expected = new PageTemplateReleaseResult("rel-1", 7L, 8L, 2, "PENDING");
        when(pageTemplateService.publish(any(PageTemplatePublishCommand.class))).thenReturn(expected);
        PageBuilderController.PublishPageRequest body = new PageBuilderController.PublishPageRequest();
        body.setExpectedVersion(1);
        body.setRevisionId(8L);
        body.setReleaseId("rel-1");
        body.setReleaseNote("nightly");

        CommonResult<PageTemplateReleaseResult> result = pageBuilderController.publishVersion(7L, body, request);

        assertEquals(200, result.getCode());
        assertSame(expected, result.getData());
        ArgumentCaptor<PageTemplatePublishCommand> captor = ArgumentCaptor.forClass(PageTemplatePublishCommand.class);
        verify(pageTemplateService).publish(captor.capture());
        PageTemplatePublishCommand command = captor.getValue();
        assertEquals(7L, command.id());
        assertEquals(5, command.schoolId());
        assertEquals(1, command.expectedVersion());
        assertEquals(8L, command.revisionId());
        assertEquals("rel-1", command.releaseId());
        assertEquals("nightly", command.releaseNote());
        assertEquals("actor-5", command.actorId());
    }

    @Test
    @DisplayName("回滚会构造目标版本和操作者命令")
    void testRollback_buildsCommand() {
        when(request.getAttribute("schoolId")).thenReturn(6);
        when(request.getAttribute("userId")).thenReturn("actor-6");
        PageTemplateDraftResult expected = new PageTemplateDraftResult(new PageTemplate(), new PageTemplateRevision());
        when(pageTemplateService.rollback(any(PageTemplateRollbackCommand.class))).thenReturn(expected);
        PageBuilderController.RollbackPageRequest body = new PageBuilderController.RollbackPageRequest();
        body.setExpectedVersion(3);
        body.setTargetRevisionId(12L);

        CommonResult<PageTemplateDraftResult> result = pageBuilderController.rollback(10L, body, request);

        assertEquals(200, result.getCode());
        assertSame(expected, result.getData());
        ArgumentCaptor<PageTemplateRollbackCommand> captor = ArgumentCaptor.forClass(PageTemplateRollbackCommand.class);
        verify(pageTemplateService).rollback(captor.capture());
        assertEquals(10L, captor.getValue().id());
        assertEquals(6, captor.getValue().schoolId());
        assertEquals(3, captor.getValue().expectedVersion());
        assertEquals(12L, captor.getValue().targetRevisionId());
        assertEquals("actor-6", captor.getValue().actorId());
    }

    @Test
    @DisplayName("保存页面会拒绝已被其他页面占用的 pageKey")
    void testSave_duplicatePageKey_rejected() {
        PageTemplate existing = new PageTemplate().setId(99L);
        when(pageTemplateService.getPublishedByKey("home", null)).thenReturn(existing);
        PageBuilderController.SavePageRequest req = new PageBuilderController.SavePageRequest();
        req.setPageName("Home");
        req.setPageKey("home");

        assertThrows(BusinessException.class, () -> pageBuilderController.save(req, request));
        verify(pageTemplateService, never()).savePage(any());
    }

    @Test
    @DisplayName("更新不存在页面会返回 NOT_FOUND")
    void testSave_updateMissing_rejected() {
        when(request.getAttribute("schoolId")).thenReturn(2);
        when(pageTemplateService.getPublishedByKey("home", 2)).thenReturn(null);
        when(pageTemplateService.getPageById(77L, 2)).thenReturn(null);
        PageBuilderController.SavePageRequest req = new PageBuilderController.SavePageRequest();
        req.setId(77L);
        req.setPageName("Home");
        req.setPageKey("home");

        assertThrows(BusinessException.class, () -> pageBuilderController.save(req, request));
        verify(pageTemplateService, never()).savePage(any());
    }
}
