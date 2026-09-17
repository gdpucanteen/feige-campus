package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.operation.entity.PageTemplate;
import com.feige.service.domain.operation.entity.PageTemplateRevision;
import com.feige.service.domain.operation.mapper.PageTemplateMapper;
import com.feige.service.domain.operation.mapper.PageTemplateReleaseOutboxMapper;
import com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper;
import com.feige.service.domain.operation.service.PagePreviewSchema;
import com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

/**
 * pm-editor P1-7 真机预览 schema + P1-6 validateSchema 入口测试
 * 覆盖: 草稿优先 → 已发布回退 → schema 列兜底；跨租户隐藏；校验入口与 canonicalSchema 同源
 */
@ExtendWith(MockitoExtension.class)
class PageTemplatePreviewSchemaTest extends MybatisPlusTestBase {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private PageTemplateMapper pageTemplateMapper;
    @Mock private PageTemplateRevisionMapper revisionMapper;
    @Mock private PageTemplateReleaseOutboxMapper outboxMapper;

    private PageTemplateServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PageTemplateServiceImpl(redisTemplate, new ObjectMapper(), revisionMapper, outboxMapper);
        ReflectionTestUtils.setField(service, "baseMapper", pageTemplateMapper);
    }

    private PageTemplate page(long id, Long draftId, Long publishedId, String schemaColumn) {
        return new PageTemplate().setId(id).setPageName("首页").setPageKey("home")
                .setSchoolId(0).setSchema(schemaColumn)
                .setDraftVersionId(draftId).setPublishedVersionId(publishedId);
    }

    @Test
    void previewSchemaPrefersCurrentDraftRevision() {
        String draftSchema = "{\"schemaVersion\":1,\"blocks\":[{\"id\":\"d\",\"type\":\"text\",\"props\":{}}]}";
        when(pageTemplateMapper.selectById(1L)).thenReturn(page(1L, 11L, 12L, "{\"schemaVersion\":1,\"blocks\":[]}"));
        when(revisionMapper.selectById(11L)).thenReturn(new PageTemplateRevision().setId(11L).setTemplateId(1L)
                .setSchema(draftSchema));

        PagePreviewSchema preview = service.getPreviewSchema(1L, 1);

        assertEquals(PagePreviewSchema.SOURCE_DRAFT, preview.source());
        assertEquals(11L, preview.revisionId());
        assertEquals(draftSchema, preview.schema());
        assertEquals("首页", preview.pageName());
    }

    @Test
    void previewSchemaFallsBackToPublishedRevisionWithoutDraft() {
        when(pageTemplateMapper.selectById(1L)).thenReturn(page(1L, null, 12L, "{\"schemaVersion\":1,\"blocks\":[]}"));
        when(revisionMapper.selectById(12L)).thenReturn(new PageTemplateRevision().setId(12L).setTemplateId(1L)
                .setSchema("{\"schemaVersion\":1,\"blocks\":[{\"id\":\"p\",\"type\":\"text\",\"props\":{}}]}"));

        PagePreviewSchema preview = service.getPreviewSchema(1L, null);

        assertEquals(PagePreviewSchema.SOURCE_PUBLISHED, preview.source());
        assertEquals(12L, preview.revisionId());
    }

    @Test
    void previewSchemaFallsBackToSchemaColumnWithoutRevisions() {
        String legacy = "{\"schemaVersion\":1,\"blocks\":[{\"id\":\"c\",\"type\":\"text\",\"props\":{}}]}";
        when(pageTemplateMapper.selectById(1L)).thenReturn(page(1L, null, null, legacy));

        PagePreviewSchema preview = service.getPreviewSchema(1L, 1);

        assertEquals(PagePreviewSchema.SOURCE_LEGACY, preview.source());
        assertNull(preview.revisionId());
        assertEquals(legacy, preview.schema());
    }

    @Test
    void previewSchemaRejectsCrossSchoolPage() {
        when(pageTemplateMapper.selectById(1L)).thenReturn(page(1L, null, null, "{}").setSchoolId(2));

        BusinessException exception = assertThrows(BusinessException.class, () -> service.getPreviewSchema(1L, 1));

        // 复用 getPageById 的租户校验：跨校页面 FORBIDDEN，与页面详情端点同口径
        assertEquals(ErrorCode.FORBIDDEN.getCode(), exception.getCode());
    }

    @Test
    void previewSchemaRejectsMissingPage() {
        when(pageTemplateMapper.selectById(404L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class, () -> service.getPreviewSchema(404L, 1));

        assertEquals(ErrorCode.NOT_FOUND.getCode(), exception.getCode());
    }

    // ============ validateSchema（模板库共用校验入口，与 canonicalSchema 同源） ============

    @Test
    void validateSchemaRejectsMalformedJsonAndUnsafeUrlAndUnknownType() {
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> service.validateSchema("{broken")).getCode());

        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), assertThrows(BusinessException.class, () -> service.validateSchema(
                "{\"schemaVersion\":1,\"blocks\":[{\"id\":\"b\",\"type\":\"button\",\"props\":{\"actionUrl\":\"javascript:alert(1)\"}}]}")).getCode());

        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), assertThrows(BusinessException.class, () -> service.validateSchema(
                "{\"schemaVersion\":1,\"blocks\":[{\"id\":\"b\",\"type\":\"nope\",\"props\":{}}]}")).getCode());
    }

    @Test
    void validateSchemaCanonicalizesLegacyArrayForm() {
        String canonical = service.validateSchema("[{\"id\":\"a\",\"type\":\"text\",\"props\":{\"content\":\"hi\"}}]");

        assertEquals("{\"schemaVersion\":1,\"blocks\":[{\"id\":\"a\",\"type\":\"text\",\"props\":{\"content\":\"hi\"}}]}", canonical);
    }
}
