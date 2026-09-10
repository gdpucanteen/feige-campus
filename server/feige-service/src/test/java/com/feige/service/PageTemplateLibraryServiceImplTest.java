package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.operation.entity.PageBuilderTemplate;
import com.feige.service.domain.operation.mapper.PageBuilderTemplateMapper;
import com.feige.service.domain.operation.service.PageBuilderTemplateSaveCommand;
import com.feige.service.domain.operation.service.PageTemplateService;
import com.feige.service.domain.operation.service.impl.PageTemplateLibraryServiceImpl;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 云端模板库 Service 测试（pm-editor P1-6）
 * 覆盖: schema 校验拦截（入库前必过 validateSchema）、名称/长度校验、分页夹紧、所有权与租户过滤
 */
@ExtendWith(MockitoExtension.class)
class PageTemplateLibraryServiceImplTest extends MybatisPlusTestBase {

    @Mock private PageBuilderTemplateMapper mapper;
    @Mock private PageTemplateService pageTemplateService;

    private PageTemplateLibraryServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PageTemplateLibraryServiceImpl(pageTemplateService);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
    }

    private static final String VALID_SCHEMA = "{\"schemaVersion\":1,\"blocks\":[]}";

    // ============ 保存：校验拦截 ============

    @Test
    void saveTemplateRejectsBlankAndOverlongNameBeforeValidation() {
        BusinessException blank = assertThrows(BusinessException.class, () -> service.saveTemplate(
                new PageBuilderTemplateSaveCommand("  ", null, VALID_SCHEMA, null, 1, "admin")));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), blank.getCode());

        BusinessException tooLong = assertThrows(BusinessException.class, () -> service.saveTemplate(
                new PageBuilderTemplateSaveCommand("名".repeat(61), null, VALID_SCHEMA, null, 1, "admin")));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), tooLong.getCode());

        verifyNoInteractions(pageTemplateService, mapper);
    }

    @Test
    void saveTemplateRejectsInvalidSchemaBeforePersistence() {
        when(pageTemplateService.validateSchema("not-json")).thenThrow(new BusinessException(ErrorCode.VALIDATION_ERROR, "页面配置JSON格式无效"));

        BusinessException exception = assertThrows(BusinessException.class, () -> service.saveTemplate(
                new PageBuilderTemplateSaveCommand("坏模板", null, "not-json", null, 1, "admin")));

        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), exception.getCode());
        verify(mapper, never()).insert(any(PageBuilderTemplate.class));
    }

    @Test
    void saveTemplatePersistsCanonicalSchemaWithDefaults() {
        String canonical = "{\"schemaVersion\":1,\"blocks\":[{\"id\":\"a\",\"type\":\"text\",\"props\":{}}]}";
        when(pageTemplateService.validateSchema(VALID_SCHEMA)).thenReturn(canonical);
        when(mapper.insert(any(PageBuilderTemplate.class))).thenAnswer(invocation -> {
            PageBuilderTemplate template = invocation.getArgument(0);
            template.setId(9L);
            return 1;
        });

        PageBuilderTemplate saved = service.saveTemplate(new PageBuilderTemplateSaveCommand(
                "  首页模板  ", "  描述  ", VALID_SCHEMA, null, null, "  "));

        assertEquals(9L, saved.getId());
        assertEquals("首页模板", saved.getName());
        assertEquals("描述", saved.getDescription());
        // canonical 归一后的 schema 才允许入库
        assertEquals(canonical, saved.getSchema());
        // schoolId/creator 缺省回退：0=平台全局 / admin
        assertEquals(0, saved.getSchoolId());
        assertEquals("admin", saved.getCreatorId());
        assertEquals(0, saved.getIsOfficial());
    }

    @Test
    void saveTemplateRejectsOverlongThumbUrl() {
        BusinessException exception = assertThrows(BusinessException.class, () -> service.saveTemplate(
                new PageBuilderTemplateSaveCommand("模板", null, VALID_SCHEMA, "https://cdn.test/" + "a".repeat(500), 1, "admin")));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), exception.getCode());
        verifyNoInteractions(pageTemplateService);
    }

    // ============ 列表：分页 ============

    @Test
    void listTemplatesClampsPaginationParams() {
        when(mapper.selectPage(any(Page.class), any())).thenAnswer(invocation -> invocation.getArgument(0));

        PageResult<PageBuilderTemplate> result = service.listTemplates(1, "admin", "首页", 0, 1000);

        assertEquals(1, result.getPage());
        assertEquals(100, result.getPageSize());
        assertTrue(result.getList().isEmpty());
    }

    // ============ 详情：租户过滤 ============

    @Test
    void getTemplateHidesCrossSchoolTemplate() {
        when(mapper.selectById(1L)).thenReturn(new PageBuilderTemplate().setId(1L).setSchoolId(2).setIsOfficial(0));

        BusinessException exception = assertThrows(BusinessException.class, () -> service.getTemplate(1L, 1));

        assertEquals(ErrorCode.NOT_FOUND.getCode(), exception.getCode());
    }

    @Test
    void getTemplateExposesOfficialAndGlobalTemplatesCrossSchool() {
        when(mapper.selectById(1L)).thenReturn(new PageBuilderTemplate().setId(1L).setSchoolId(2).setIsOfficial(1));
        assertEquals(1L, service.getTemplate(1L, 1).getId());

        when(mapper.selectById(2L)).thenReturn(new PageBuilderTemplate().setId(2L).setSchoolId(0).setIsOfficial(0));
        assertEquals(2L, service.getTemplate(2L, 1).getId());
    }

    // ============ 删除：仅创建者/平台管理员 ============

    @Test
    void deleteTemplateAllowsCreator() {
        when(mapper.selectById(1L)).thenReturn(new PageBuilderTemplate().setId(1L).setSchoolId(1).setIsOfficial(0).setCreatorId("alice"));

        service.deleteTemplate(1L, 1, "alice");

        verify(mapper).deleteById(1L);
    }

    @Test
    void deleteTemplateRejectsOtherSchoolAdmin() {
        when(mapper.selectById(1L)).thenReturn(new PageBuilderTemplate().setId(1L).setSchoolId(1).setIsOfficial(0).setCreatorId("alice"));

        BusinessException exception = assertThrows(BusinessException.class, () -> service.deleteTemplate(1L, 1, "bob"));

        assertEquals(ErrorCode.FORBIDDEN.getCode(), exception.getCode());
        verify(mapper, never()).deleteById(1L);
    }

    @Test
    void deleteTemplateAllowsPlatformAdmin() {
        when(mapper.selectById(1L)).thenReturn(new PageBuilderTemplate().setId(1L).setSchoolId(1).setIsOfficial(0).setCreatorId("alice"));

        service.deleteTemplate(1L, null, "platform-admin");

        verify(mapper).deleteById(1L);
    }

    @Test
    void deleteTemplateNotFoundForHiddenTemplate() {
        when(mapper.selectById(404L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class, () -> service.deleteTemplate(404L, 1, "alice"));

        assertEquals(ErrorCode.NOT_FOUND.getCode(), exception.getCode());
    }

    // ============ 列表：可见范围（本地可见性断言） ============

    @Test
    void listTemplatesReturnsPageResultFromMapper() {
        Page<PageBuilderTemplate> page = Page.of(1, 20);
        page.setRecords(List.of(new PageBuilderTemplate().setId(7L).setName("活动页")));
        page.setTotal(1);
        when(mapper.selectPage(any(Page.class), any())).thenReturn(page);

        PageResult<PageBuilderTemplate> result = service.listTemplates(1, "admin", null, 1, 20);

        assertEquals(1, result.getTotal());
        assertEquals("活动页", result.getList().get(0).getName());
    }
}
