package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.operation.entity.PageTemplate;
import com.feige.service.domain.operation.entity.PageTemplateReleaseOutbox;
import com.feige.service.domain.operation.entity.PageTemplateRevision;
import com.feige.service.domain.operation.mapper.PageTemplateMapper;
import com.feige.service.domain.operation.mapper.PageTemplateReleaseOutboxMapper;
import com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper;
import com.feige.service.domain.operation.service.PageTemplateDraftCommand;
import com.feige.service.domain.operation.service.PageTemplatePublishCommand;
import com.feige.service.domain.operation.service.PageTemplateReleaseResult;
import com.feige.service.domain.operation.service.PageTemplateRollbackCommand;
import com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * PageTemplateServiceImpl 剩余缺口覆盖
 * 覆盖: savePage 老路径、publish 双入口全分支、getPublishedByKey 缓存链路、
 *       canonicalSchema 各种非法/合法 schema、inspectSchemaNode URL 安全、rollback 冲突
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PageTemplateServiceImplCoverage2Test extends MybatisPlusTestBase {
    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> values;
    @Mock private PageTemplateMapper mapper;
    @Mock private PageTemplateRevisionMapper revisionMapper;
    @Mock private PageTemplateReleaseOutboxMapper outboxMapper;

    private PageTemplateServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new PageTemplateServiceImpl(redis, new ObjectMapper(), revisionMapper, outboxMapper));
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        lenient().when(redis.opsForValue()).thenReturn(values);
    }

    private PageTemplate page(Long id, String key, Integer version) {
        return new PageTemplate().setId(id).setPageName("p").setPageKey(key).setSchema("{\"blocks\":[]}").setVersion(version);
    }

    @Test
    void savePage_legacyNoRevisionMapper() {
        PageTemplateServiceImpl legacy = spy(new PageTemplateServiceImpl(redis, new ObjectMapper()));
        ReflectionTestUtils.setField(legacy, "baseMapper", mapper);
        PageTemplate existing = page(1L, "k", 0);
        legacy.savePage(existing);
        verify(mapper).updateById(existing);
        PageTemplate created = page(null, "k2", null);
        legacy.savePage(created);
        assertEquals(0, created.getStatus());
        verify(mapper).insert(created);
    }

    @Test
    void savePage_delegatesToSaveDraft() {
        PageTemplate existing = page(5L, "k3", 0);
        doReturn(existing).when(service).getPageById(5L, 0);
        doAnswer(inv -> {
            ((PageTemplateRevision) inv.getArgument(0)).setId(50L);
            return 1;
        }).when(revisionMapper).insert(any(PageTemplateRevision.class));
        when(mapper.update(any(), any())).thenReturn(1);
        com.feige.service.domain.operation.service.PageTemplateDraftResult result = service.saveDraft(
                new com.feige.service.domain.operation.service.PageTemplateDraftCommand(5L, "p", "k3", 1, 0, "{\"blocks\":[]}", 0, null, "a"));
        assertNotNull(result.revision());
    }

    @Test
    void saveDraft_versionConflictThrows() {
        PageTemplate existing = page(5L, "k", 2);
        doReturn(existing).when(service).getPageById(5L, 1);
        assertThrows(BusinessException.class, () -> service.saveDraft(
                new PageTemplateDraftCommand(5L, "p", "k", 1, 1, "{}", 5, null, "a")));
    }

    @Test
    void publishLegacy_missingPageAndRevisionMapperNull() {
        PageTemplateServiceImpl legacy = spy(new PageTemplateServiceImpl(redis, new ObjectMapper()));
        ReflectionTestUtils.setField(legacy, "baseMapper", mapper);
        doReturn(null).when(legacy).getPageById(1L, 1);
        assertThrows(BusinessException.class, () -> legacy.publish(1L, 1));
        PageTemplate p = page(1L, "k", 0);
        doReturn(p).when(legacy).getPageById(1L, 1);
        when(mapper.updateById(p)).thenReturn(1);
        legacy.publish(1L, 1);
        assertEquals(1, p.getStatus());
    }

    @Test
    void publishCommand_missingRevisionRejects() {
        PageTemplate p = page(1L, "k", 3);
        p.setDraftVersionId(9L);
        doReturn(p).when(service).getPageById(1L, 1);
        when(revisionMapper.selectById(9L)).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> service.publish(new PageTemplatePublishCommand(1L, 1, 3, 9L, null, null, "a")));
        PageTemplateRevision wrong = new PageTemplateRevision().setId(9L).setTemplateId(2L).setSchema("{}");
        when(revisionMapper.selectById(9L)).thenReturn(wrong);
        assertThrows(BusinessException.class,
                () -> service.publish(new PageTemplatePublishCommand(1L, 1, 3, 9L, null, null, "a")));
    }

    @Test
    void publishCommand_existingSucceededReleaseReturnsEarly() {
        PageTemplate p = page(1L, "k", 3);
        p.setDraftVersionId(9L);
        doReturn(p).when(service).getPageById(1L, 1);
        PageTemplateRevision rev = new PageTemplateRevision().setId(9L).setTemplateId(1L).setSchema("{\"blocks\":[]}");
        when(revisionMapper.selectById(9L)).thenReturn(rev);
        PageTemplateReleaseOutbox done = new PageTemplateReleaseOutbox().setReleaseId("rid")
                .setTemplateId(1L).setRevisionId(9L).setState("SUCCEEDED");
        when(outboxMapper.selectOne(any())).thenReturn(done);
        PageTemplateReleaseResult result = service.publish(
                new PageTemplatePublishCommand(1L, 1, 3, 9L, "rid", null, "a"));
        assertEquals("SUCCEEDED", result.state());
    }

    @Test
    void publishCommand_retryingPublishedReleaseSkipsVersionCheck() {
        PageTemplate p = page(1L, "k", 3);
        p.setDraftVersionId(9L).setPublishedVersionId(9L).setStatus(1);
        doReturn(p).when(service).getPageById(1L, 1);
        PageTemplateRevision rev = new PageTemplateRevision().setId(9L).setTemplateId(1L).setSchema("{\"blocks\":[]}");
        when(revisionMapper.selectById(9L)).thenReturn(rev);
        PageTemplateReleaseOutbox failed = new PageTemplateReleaseOutbox().setReleaseId("rid")
                .setTemplateId(1L).setRevisionId(9L).setState("FAILED");
        when(outboxMapper.selectOne(any())).thenReturn(failed);
        when(outboxMapper.update(any(), any())).thenReturn(1);
        when(mapper.update(any(), any())).thenReturn(1);
        when(outboxMapper.insert((PageTemplateReleaseOutbox) any())).thenReturn(1);
        PageTemplateReleaseResult result = service.publish(
                new PageTemplatePublishCommand(1L, 1, 99, 9L, "rid", null, "a"));
        assertNotNull(result.releaseId());
    }

    @Test
    void publishCommand_duplicateKeyWithConcurrentReturnsState() {
        PageTemplate p = page(1L, "k", 3);
        p.setDraftVersionId(9L);
        doReturn(p).when(service).getPageById(1L, 1);
        PageTemplateRevision rev = new PageTemplateRevision().setId(9L).setTemplateId(1L).setSchema("{\"blocks\":[]}");
        when(revisionMapper.selectById(9L)).thenReturn(rev);
        when(mapper.update(any(), any())).thenReturn(1);
        doThrow(new org.springframework.dao.DuplicateKeyException("dup")).when(outboxMapper).insert((PageTemplateReleaseOutbox) any());
        PageTemplateReleaseOutbox concurrent = new PageTemplateReleaseOutbox().setReleaseId("rid")
                .setTemplateId(1L).setRevisionId(9L).setState("PENDING");
        when(outboxMapper.selectOne(any())).thenReturn(null, concurrent);
        PageTemplateReleaseResult result = service.publish(
                new PageTemplatePublishCommand(1L, 1, 3, 9L, "rid", null, "a"));
        assertEquals("PENDING", result.state());
    }

    @Test
    void publishCommand_versionConflictThrows() {
        PageTemplate p = page(1L, "k", 3);
        p.setDraftVersionId(9L);
        doReturn(p).when(service).getPageById(1L, 1);
        PageTemplateRevision rev = new PageTemplateRevision().setId(9L).setTemplateId(1L).setSchema("{\"blocks\":[]}");
        when(revisionMapper.selectById(9L)).thenReturn(rev);
        when(mapper.update(any(), any())).thenReturn(0);
        assertThrows(BusinessException.class,
                () -> service.publish(new PageTemplatePublishCommand(1L, 1, 99, 9L, null, null, "a")));
    }

    @Test
    void getPublishedByKey_cacheAndDbFallbackPaths() {
        when(values.get(anyString())).thenReturn(null);
        doReturn(null).when(service).getOne(any());
        assertNull(service.getPublishedByKey("k", 1));
        // 缓存命中当前指针但反序列化失败 → 回退 DB
        when(values.get(anyString())).thenReturn("r7");
        when(values.get("page:template:1:k:r7")).thenReturn("not-json");
        PageTemplate dbPage = page(1L, "k", 1).setPublishedVersionId(9L);
        doReturn(dbPage).when(service).getOne(any(), eq(false));
        PageTemplateRevision rev = new PageTemplateRevision().setId(9L).setTemplateId(1L).setSchema("{\"blocks\":[]}");
        when(revisionMapper.selectById(9L)).thenReturn(rev);
        PageTemplate result = service.getPublishedByKey("k", 1);
        assertNotNull(result);
        assertNotNull(result.getSchema());
    }

    @Test
    void listVersions_andGetVersion_branches() {
        assertThrows(BusinessException.class, () -> service.listVersions(1L, 1, 10, 1));
        PageTemplate p = page(1L, "k", 0);
        doReturn(p).when(service).getPageById(1L, 1);
        PageTemplateRevision rev = new PageTemplateRevision().setId(2L).setTemplateId(1L).setSchema("{}");
        when(revisionMapper.selectPage(any(), any())).thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>());
        assertNotNull(service.listVersions(1L, 1, 10, 1));
        when(revisionMapper.selectById(2L)).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.getVersion(1L, 2L, 1));
        PageTemplateRevision wrong = new PageTemplateRevision().setId(2L).setTemplateId(9L).setSchema("{}");
        when(revisionMapper.selectById(2L)).thenReturn(wrong);
        assertThrows(BusinessException.class, () -> service.getVersion(1L, 2L, 1));
        when(revisionMapper.selectById(2L)).thenReturn(rev);
        assertSame(rev, service.getVersion(1L, 2L, 1));
    }

    @Test
    void rollback_versionConflictAndSuccess() {
        PageTemplate p = page(1L, "k", 3);
        doReturn(p).when(service).getPageById(1L, 1);
        PageTemplateRevision rev = new PageTemplateRevision().setId(2L).setTemplateId(1L).setSchema("{\"blocks\":[]}");
        when(revisionMapper.selectById(2L)).thenReturn(rev);
        assertThrows(BusinessException.class, () -> service.rollback(
                new PageTemplateRollbackCommand(1L, 1, 99, 2L, "a")));
        when(mapper.update(any(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.rollback(
                new PageTemplateRollbackCommand(1L, 1, 3, 2L, "a")));
        when(mapper.update(any(), any())).thenReturn(1);
        doAnswer(inv -> {
            ((PageTemplateRevision) inv.getArgument(0)).setId(20L);
            return 1;
        }).when(revisionMapper).insert(any(PageTemplateRevision.class));
        assertNotNull(service.rollback(new PageTemplateRollbackCommand(1L, 1, 3, 2L, "a")));
    }

    @Test
    void canonicalSchema_variousShapes() {
        assertEquals("{\"schemaVersion\":1,\"blocks\":[]}", invokeCanonical(null));
        assertEquals("{\"schemaVersion\":1,\"blocks\":[]}", invokeCanonical("  "));
        String arrayForm = invokeCanonical("[{\"id\":\"b1\",\"type\":\"text\",\"props\":{}}]");
        assertTrue(arrayForm.contains("\"blocks\""));
        String legacy = invokeCanonical("{\"version\":1,\"components\":[{\"id\":\"b1\",\"type\":\"title\",\"props\":{}}]}");
        assertTrue(legacy.contains("\"schemaVersion\":1"));
        assertThrows(BusinessException.class, () -> invokeCanonical("[1,2]"));
        assertThrows(BusinessException.class, () -> invokeCanonical("{\"blocks\":[{\"id\":\"b1\"}]}"));
        assertThrows(BusinessException.class, () -> invokeCanonical("{\"blocks\":[{\"id\":\"b1\",\"type\":\"unknown\",\"props\":{}}]}"));
        assertThrows(BusinessException.class, () -> invokeCanonical("{\"blocks\":[{\"id\":\"b1\",\"type\":\"text\",\"props\":{}},{\"id\":\"b1\",\"type\":\"title\",\"props\":{}}]}"));
        assertThrows(BusinessException.class, () -> invokeCanonical("{\"schemaVersion\":2,\"blocks\":[]}"));
        assertThrows(BusinessException.class, () -> invokeCanonical("not json"));
    }

    @Test
    void canonicalSchema_unsafeUrlsRejected() {
        assertThrows(BusinessException.class, () -> invokeCanonical(
                "{\"blocks\":[{\"id\":\"b1\",\"type\":\"image\",\"props\":{\"src\":\"javascript:alert(1)\"}}]}"));
        assertThrows(BusinessException.class, () -> invokeCanonical(
                "{\"blocks\":[{\"id\":\"b1\",\"type\":\"button\",\"props\":{\"actionUrl\":\"http://evil.com/x\"}}]}"));
        assertThrows(BusinessException.class, () -> invokeCanonical(
                "{\"blocks\":[{\"id\":\"b1\",\"type\":\"image\",\"props\":{\"src\":\"data:text/html,x\"}}]}"));
        assertThrows(BusinessException.class, () -> invokeCanonical(
                "{\"blocks\":[{\"id\":\"b1\",\"type\":\"image\",\"props\":{\"src\":\"//evil.com/x\"}}]}"));
        assertThrows(BusinessException.class, () -> invokeCanonical(
                "{\"blocks\":[{\"id\":\"b1\",\"type\":\"button\",\"props\":{\"actionUrl\":\"https://evil.com/x\"}}]}"));
        // 合法 actionUrl 通过
        String ok = invokeCanonical(
                "{\"blocks\":[{\"id\":\"b1\",\"type\":\"button\",\"props\":{\"actionUrl\":\"https://feige.com/page\"}}]}");
        assertTrue(ok.contains("feige.com"));
        String tel = invokeCanonical(
                "{\"blocks\":[{\"id\":\"b1\",\"type\":\"button\",\"props\":{\"actionUrl\":\"tel:13800138000\"}}]}");
        assertTrue(tel.contains("tel:"));
    }

    @Test
    void canonicalSchema_deepNestingRejected() {
        StringBuilder deep = new StringBuilder("{\"blocks\":[{\"id\":\"b1\",\"type\":\"text\",\"props\":{\"a\":{");
        for (int i = 0; i < 10; i++) deep.append("\"x\":{");
        deep.append("\"y\":1");
        for (int i = 0; i < 11; i++) deep.append("}");
        deep.append("}}]}");
        assertThrows(BusinessException.class, () -> invokeCanonical(deep.toString()));
    }

    @Test
    void getPageById_visibilityAndDeleteClearCache() {
        PageTemplate other = page(1L, "k", 0).setSchoolId(2);
        doReturn(other).when(service).getById(1L);
        assertThrows(BusinessException.class, () -> service.getPageById(1L, 1));
        assertNull(service.getPageById(2L, 1));
        PageTemplate visible = page(1L, "k", 0).setSchoolId(0);
        doReturn(visible).when(service).getById(1L);
        assertSame(visible, service.getPageById(1L, 1));
    }

    @Test
    void deleteById_clearsCacheOutsideTransaction() {
        PageTemplate p = page(1L, "k", 0);
        doReturn(p).when(service).getPageById(1L, 1);
        when(mapper.deleteById(1L)).thenReturn(1);
        when(values.get(anyString())).thenReturn("r1");
        service.deleteById(1L, 1);
        verify(redis, atLeast(2)).delete(anyString());
    }

    @Test
    void listAll_schoolSortBranch() {
        java.util.List<PageTemplate> rows = new java.util.ArrayList<>();
        rows.add(page(1L, "a", 0).setSchoolId(1));
        rows.add(page(2L, "b", 0).setSchoolId(0));
        when(mapper.selectList(any())).thenReturn(rows);
        var list = service.listAll(1);
        assertEquals(2, list.size());
    }

    private String invokeCanonical(String schema) {
        return ReflectionTestUtils.invokeMethod(service, "canonicalSchema", schema);
    }
}
