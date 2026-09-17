package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.operation.entity.PageBuilderTemplate;
import com.feige.service.domain.operation.service.PageBuilderTemplateSaveCommand;
import com.feige.service.domain.operation.service.PagePreviewSchema;
import com.feige.service.domain.operation.service.PageTemplateLibraryService;
import com.feige.service.domain.operation.service.PageTemplateService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import jakarta.servlet.http.HttpServletRequest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 云端模板库 Controller 测试（pm-editor P1-6 / P1-7）
 * 注意: @PreAuthorize 与 @RateLimit 由 Spring Security/AOP 在 Web 层执行，
 * 纯 Mockito 单元测试不触发拦截器（与 PageBuilderControllerTest 同口径），鉴权由集成测试覆盖。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("云端模板库控制器测试")
class PageTemplateLibraryControllerTest {

    @InjectMocks
    private PageTemplateLibraryController controller;

    @Mock
    private PageTemplateLibraryService pageTemplateLibraryService;

    @Mock
    private HttpServletRequest request;

    private void stubSchool(Integer schoolId) {
        if (schoolId != null) when(request.getAttribute("schoolId")).thenReturn(schoolId);
    }

    private void stubUser(String username) {
        when(request.getUserPrincipal()).thenReturn(() -> username);
    }

    @Test
    @DisplayName("列表 - 携带租户与创建人上下文分页查询")
    void testList_success() {
        stubSchool(1);
        stubUser("alice");
        when(pageTemplateLibraryService.listTemplates(1, "alice", null, 1, 20))
                .thenReturn(PageResult.of(List.of(new PageBuilderTemplate().setId(1L).setName("活动页")), 1, 1, 20));

        CommonResult<PageResult<PageBuilderTemplate>> result = controller.list(1, 20, null, request);

        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getTotal());
        assertEquals("活动页", result.getData().getList().get(0).getName());
    }

    @Test
    @DisplayName("保存 - 校验通过时携带 schoolId/actorId 委派 service")
    void testSave_success() {
        stubSchool(1);
        stubUser("alice");
        when(pageTemplateLibraryService.saveTemplate(any(PageBuilderTemplateSaveCommand.class)))
                .thenReturn(new PageBuilderTemplate().setId(9L).setName("首页模板"));

        PageTemplateLibraryController.SaveTemplateRequest body = new PageTemplateLibraryController.SaveTemplateRequest()
                .setName("首页模板").setDescription("desc").setSchema("{\"blocks\":[]}");

        CommonResult<PageBuilderTemplate> result = controller.save(body, request);

        assertEquals(200, result.getCode());
        assertEquals(9L, result.getData().getId());
        ArgumentCaptor<PageBuilderTemplateSaveCommand> captor = ArgumentCaptor.forClass(PageBuilderTemplateSaveCommand.class);
        verify(pageTemplateLibraryService).saveTemplate(captor.capture());
        assertEquals("alice", captor.getValue().creatorId());
        assertEquals(1, captor.getValue().schoolId());
    }

    @Test
    @DisplayName("保存 - schema 超过 500KB 直接拦截，不进入 service")
    void testSave_schemaTooLarge_rejected() {
        PageTemplateLibraryController.SaveTemplateRequest body = new PageTemplateLibraryController.SaveTemplateRequest()
                .setName("大模板").setSchema("a".repeat(500_001));

        BusinessException exception = assertThrows(BusinessException.class, () -> controller.save(body, request));

        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), exception.getCode());
        verifyNoInteractions(pageTemplateLibraryService);
    }

    @Test
    @DisplayName("详情 - 委派 service 并透传租户")
    void testDetail_success() {
        stubSchool(null);
        when(pageTemplateLibraryService.getTemplate(9L, null)).thenReturn(new PageBuilderTemplate().setId(9L));

        CommonResult<PageBuilderTemplate> result = controller.detail(9L, request);

        assertEquals(200, result.getCode());
        assertEquals(9L, result.getData().getId());
    }

    @Test
    @DisplayName("删除 - 委派 service（所有权由 service 裁决）")
    void testDelete_success() {
        stubSchool(2);
        stubUser("bob");

        CommonResult<Void> result = controller.delete(9L, request);

        assertEquals(200, result.getCode());
        verify(pageTemplateLibraryService).deleteTemplate(9L, 2, "bob");
    }

    // ============ 真机预览（pm-editor P1-7） ============

    @Test
    @DisplayName("preview-schema - 委派 PageTemplateService 并透传租户")
    void testPreviewSchema_success() {
        stubSchool(null);
        // PageBuilderController 由本测试类的 @InjectMocks 构建，此处直接验证其 previewSchema 分支
        PageBuilderController pageBuilderController = new PageBuilderController();
        PageTemplateService pageTemplateService = org.mockito.Mockito.mock(PageTemplateService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(pageBuilderController, "pageTemplateService", pageTemplateService);
        when(pageTemplateService.getPreviewSchema(1L, null)).thenReturn(
                new PagePreviewSchema(1L, "首页", "home", PagePreviewSchema.SOURCE_DRAFT, 11L, "{\"blocks\":[]}"));

        CommonResult<PagePreviewSchema> result = pageBuilderController.previewSchema(1L, request);

        assertEquals(200, result.getCode());
        assertEquals(PagePreviewSchema.SOURCE_DRAFT, result.getData().source());
        assertTrue(result.getData().schema().contains("blocks"));
        verify(pageTemplateService).getPreviewSchema(eq(1L), isNull());
    }

    @Test
    @DisplayName("preview-schema - 页面不存在时透出 NOT_FOUND")
    void testPreviewSchema_notFound() {
        stubSchool(1);
        PageBuilderController pageBuilderController = new PageBuilderController();
        PageTemplateService pageTemplateService = org.mockito.Mockito.mock(PageTemplateService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(pageBuilderController, "pageTemplateService", pageTemplateService);
        when(pageTemplateService.getPreviewSchema(eq(404L), anyInt()))
                .thenThrow(new BusinessException(ErrorCode.NOT_FOUND, "页面不存在"));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> pageBuilderController.previewSchema(404L, request));

        assertEquals(ErrorCode.NOT_FOUND.getCode(), exception.getCode());
    }
}
