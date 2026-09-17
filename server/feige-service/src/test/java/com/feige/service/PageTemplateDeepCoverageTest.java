package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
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
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PageTemplateDeepCoverageTest extends MybatisPlusTestBase {
    @Mock PageTemplateMapper pageMapper;
    @Mock PageTemplateRevisionMapper revisionMapper;
    @Mock PageTemplateReleaseOutboxMapper outboxMapper;
    @Mock StringRedisTemplate redis;
    @Mock ValueOperations<String, String> values;

    private PageTemplateServiceImpl service;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        service = spy(new PageTemplateServiceImpl(redis, mapper, revisionMapper, outboxMapper));
        ReflectionTestUtils.setField(service, "baseMapper", pageMapper);
        lenient().when(redis.opsForValue()).thenReturn(values);
    }

    @Test
    void canonicalSchemaNormalizesLegacyArrayAndComponents() throws Exception {
        String array = invoke("canonicalSchema", "[{\"id\":\"b1\",\"type\":\"text\",\"props\":{\"text\":\"hello\"}}]");
        JsonNode arrayNode = mapper.readTree(array);
        assertEquals(1, arrayNode.get("schemaVersion").asInt());
        assertEquals("b1", arrayNode.get("blocks").get(0).get("id").asText());

        String legacy = invoke("canonicalSchema", "{\"version\":1,\"components\":[{\"id\":\"b2\",\"type\":\"image\",\"props\":{}}]}");
        JsonNode legacyNode = mapper.readTree(legacy);
        assertTrue(legacyNode.get("blocks").isArray());
        assertEquals("b2", legacyNode.get("blocks").get(0).get("id").asText());
    }

    @Test
    void canonicalSchemaRejectsDuplicateBlocksInvalidTypesAndUnsafeUrls() {
        String duplicate = "{\"blocks\":[{\"id\":\"same\",\"type\":\"text\",\"props\":{}},{\"id\":\"same\",\"type\":\"text\",\"props\":{}}]}";
        assertThrows(BusinessException.class, () -> invoke("canonicalSchema", duplicate));
        String badType = "{\"blocks\":[{\"id\":\"b\",\"type\":\"unknown\",\"props\":{}}]}";
        assertThrows(BusinessException.class, () -> invoke("canonicalSchema", badType));
        String unsafe = "{\"blocks\":[{\"id\":\"b\",\"type\":\"image\",\"props\":{\"url\":\"javascript:alert(1)\"}}]}";
        assertThrows(BusinessException.class, () -> invoke("canonicalSchema", unsafe));
        assertThrows(BusinessException.class, () -> invoke("canonicalSchema", "not-json"));
    }

    @Test
    void actionUrlPolicyAllowsInternalTelAndFeigeHttpsOnly() {
        assertTrue((Boolean) invoke("isAllowedActionUrl", "/pages/home"));
        assertTrue((Boolean) invoke("isAllowedActionUrl", "tel:+8613800000000"));
        assertTrue((Boolean) invoke("isAllowedActionUrl", "https://feige.com/help"));
        assertTrue((Boolean) invoke("isAllowedActionUrl", "https://sub.feige.com/help"));
        assertFalse((Boolean) invoke("isAllowedActionUrl", "//evil.example/path"));
        assertFalse((Boolean) invoke("isAllowedActionUrl", "https://evil.example/path"));
        assertFalse((Boolean) invoke("isAllowedActionUrl", "javascript:alert(1)"));
    }

    @Test
    void saveDraftCreatesRevisionAndAdvancesDraftPointer() {
        when(pageMapper.insert(any(PageTemplate.class))).thenAnswer(invocation -> {
            ((PageTemplate) invocation.getArgument(0)).setId(11L);
            return 1;
        });
        when(revisionMapper.selectList(any())).thenReturn(List.of());
        when(revisionMapper.insert(any(PageTemplateRevision.class))).thenAnswer(invocation -> {
            ((PageTemplateRevision) invocation.getArgument(0)).setId(101L);
            return 1;
        });
        when(pageMapper.update(any(), any())).thenReturn(1);
        doReturn(null).when(service).getPageById(11L, 1);
        PageTemplateDraftCommand command = new PageTemplateDraftCommand(null, " Home ", " home ", 1, 1,
                "{\"blocks\":[{\"id\":\"b1\",\"type\":\"text\",\"props\":{}}]}", null, null, "admin");
        var result = service.saveDraft(command);
        assertEquals(11L, result.template().getId());
        assertEquals(101L, result.revision().getId());
        assertEquals("home", result.template().getPageKey());
        verify(pageMapper).insert(any(PageTemplate.class));
        ArgumentCaptor<PageTemplateRevision> revisionCaptor = ArgumentCaptor.forClass(PageTemplateRevision.class);
        verify(revisionMapper).insert(revisionCaptor.capture());
        assertEquals("SAVE", revisionCaptor.getValue().getSource());
        assertEquals(1, revisionCaptor.getValue().getRevisionNo());
    }

    @Test
    void saveDraftExistingRejectsVersionConflictAndUpdatesMatchingVersion() {
        PageTemplate existing = new PageTemplate().setId(5L).setPageName("old").setPageKey("home")
                .setPageType(1).setSchoolId(1).setSchema("{\"blocks\":[]}").setVersion(2);
        doReturn(existing).when(service).getPageById(5L, 1);
        assertThrows(BusinessException.class, () -> service.saveDraft(new PageTemplateDraftCommand(5L, "new", "home", 1, 1,
                "{\"blocks\":[]}", 1, null, "admin")));

        when(revisionMapper.selectList(any())).thenReturn(List.of(new PageTemplateRevision().setRevisionNo(2)));
        when(revisionMapper.insert(any(PageTemplateRevision.class))).thenAnswer(invocation -> {
            ((PageTemplateRevision) invocation.getArgument(0)).setId(103L);
            return 1;
        });
        when(pageMapper.update(any(), any())).thenReturn(1);
        var result = service.saveDraft(new PageTemplateDraftCommand(5L, "new", "home", 1, 1,
                "{\"blocks\":[]}", 2, null, "admin"));
        assertEquals(103L, result.revision().getId());
        verify(pageMapper).update(any(), any());
    }

    @Test
    void saveDraftReportsInsertAndUpdatePersistenceFailures() {
        when(pageMapper.insert(any(PageTemplate.class))).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.saveDraft(new PageTemplateDraftCommand(
                null, "Home", "home", 1, 1, "{\"blocks\":[]}", null, null, "admin")));

        reset(pageMapper);
        when(pageMapper.insert(any(PageTemplate.class))).thenThrow(new DataIntegrityViolationException("duplicate"));
        assertThrows(BusinessException.class, () -> service.saveDraft(new PageTemplateDraftCommand(
                null, "Home", "home", 1, 1, "{\"blocks\":[]}", null, null, "admin")));

        PageTemplate existing = new PageTemplate().setId(14L).setPageName("old").setPageKey("home")
                .setSchoolId(1).setVersion(1).setSchema("{\"blocks\":[]}");
        doReturn(existing).when(service).getPageById(14L, 1);
        when(revisionMapper.selectList(any())).thenReturn(List.of());
        when(revisionMapper.insert(any(PageTemplateRevision.class))).thenAnswer(i -> {
            ((PageTemplateRevision) i.getArgument(0)).setId(44L); return 1;
        });
        when(pageMapper.update(any(), any())).thenThrow(new DataIntegrityViolationException("duplicate"));
        assertThrows(BusinessException.class, () -> service.saveDraft(new PageTemplateDraftCommand(
                14L, "new", "home", 1, 1, "{\"blocks\":[]}", 1, null, "admin")));
    }

    @Test
    void publishRequeuesFailedReleaseAndHandlesIdempotentPublishedRelease() {
        PageTemplate page = new PageTemplate().setId(60L).setSchoolId(1).setPageKey("home")
                .setVersion(2).setStatus(0).setSchema("{\"blocks\":[]}").setDraftVersionId(601L);
        PageTemplateRevision revision = new PageTemplateRevision().setId(601L).setTemplateId(60L)
                .setSchema("{\"blocks\":[]}");
        PageTemplateReleaseOutbox failed = new PageTemplateReleaseOutbox().setId(701L).setReleaseId("rel-failed")
                .setTemplateId(60L).setRevisionId(600L).setSchoolId(1).setState("FAILED");
        doReturn(page).when(service).getPageById(60L, 1);
        when(revisionMapper.selectById(601L)).thenReturn(revision);
        when(outboxMapper.selectOne(any())).thenReturn(failed);
        when(outboxMapper.update(any(com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper.class))).thenReturn(1);
        when(pageMapper.update(any(), any())).thenReturn(1);
        PageTemplateReleaseResult queued = service.publish(new PageTemplatePublishCommand(
                60L, 1, 2, 601L, "rel-failed", null, "admin"));
        assertEquals("PENDING", queued.state());
        verify(outboxMapper).update(any(com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper.class));

        PageTemplate published = page.setStatus(1).setPublishedVersionId(601L);
        doReturn(published).when(service).getPageById(60L, 1);
        PageTemplateReleaseOutbox failedPublished = new PageTemplateReleaseOutbox().setId(702L)
                .setReleaseId("rel-published").setTemplateId(60L).setRevisionId(601L).setSchoolId(1).setState("FAILED");
        when(outboxMapper.selectOne(any())).thenReturn(failedPublished);
        PageTemplateReleaseResult replay = service.publish(new PageTemplatePublishCommand(
                60L, 1, 2, 601L, "rel-published", null, "admin"));
        assertEquals("PENDING", replay.state());
        verify(outboxMapper, times(2)).update(any(com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper.class));
    }

    @Test
    void saveDraftRejectsUpdateCasFailureAndRollbackCasFailure() {
        PageTemplate existing = new PageTemplate().setId(15L).setPageName("old").setPageKey("home")
                .setSchoolId(1).setVersion(2).setSchema("{\"blocks\":[]}");
        doReturn(existing).when(service).getPageById(15L, 1);
        when(revisionMapper.selectList(any())).thenReturn(List.of());
        when(revisionMapper.insert(any(PageTemplateRevision.class))).thenAnswer(i -> {
            ((PageTemplateRevision) i.getArgument(0)).setId(45L); return 1;
        });
        when(pageMapper.update(any(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.saveDraft(new PageTemplateDraftCommand(
                15L, "new", "home", 1, 1, "{\"blocks\":[]}", 2, null, "admin")));

        PageTemplateRevision target = new PageTemplateRevision().setId(46L).setTemplateId(15L)
                .setSchema("{\"blocks\":[]}");
        when(revisionMapper.selectById(46L)).thenReturn(target);
        assertThrows(BusinessException.class, () -> service.rollback(new PageTemplateRollbackCommand(
                15L, 1, 2, 46L, "admin")));
    }

    @Test
    void canonicalSchemaRejectsPrimitiveAndOversizedPayloads() {
        assertThrows(BusinessException.class, () -> invoke("canonicalSchema", "1"));
        String oversized = "{\"blocks\":[],\"padding\":\"" + "x".repeat(500_100) + "\"}";
        assertThrows(BusinessException.class, () -> invoke("canonicalSchema", oversized));
        assertThrows(BusinessException.class, () -> invoke("canonicalSchema",
                "{\"blocks\":[{\"id\":\"b\",\"type\":\"text\",\"props\":{\"actionUrl\":\"https://evil.example\"}}]}"));
    }

    @Test
    void versionQueriesAndRollbackValidateOwnershipAndCas() {
        PageTemplate page = new PageTemplate().setId(7L).setSchoolId(1).setVersion(3).setSchema("{\"blocks\":[]}");
        doReturn(page).when(service).getPageById(7L, 1);
        Page<PageTemplateRevision> versions = new Page<>(1, 10);
        versions.setTotal(1);
        versions.setRecords(List.of(new PageTemplateRevision().setId(201L).setTemplateId(7L).setRevisionNo(1)));
        when(revisionMapper.selectPage(any(), any())).thenReturn(versions);
        assertEquals(1, service.listVersions(7L, 1, 10, 1).getTotal());

        PageTemplateRevision revision = new PageTemplateRevision().setId(201L).setTemplateId(7L).setRevisionNo(1)
                .setSchema("{\"blocks\":[]}");
        when(revisionMapper.selectById(201L)).thenReturn(revision);
        assertSame(revision, service.getVersion(7L, 201L, 1));
        PageTemplateRevision wrongOwner = new PageTemplateRevision().setId(202L).setTemplateId(99L);
        when(revisionMapper.selectById(202L)).thenReturn(wrongOwner);
        assertThrows(BusinessException.class, () -> service.getVersion(7L, 202L, 1));

        when(revisionMapper.selectList(any())).thenReturn(List.of());
        when(revisionMapper.insert(any(PageTemplateRevision.class))).thenAnswer(invocation -> {
            ((PageTemplateRevision) invocation.getArgument(0)).setId(203L);
            return 1;
        });
        when(pageMapper.update(any(), any())).thenReturn(1);
        doReturn(page).when(service).getPageById(7L, 1);
        var rolled = service.rollback(new PageTemplateRollbackCommand(
                7L, 1, 3, 201L, "admin"));
        assertEquals(203L, rolled.revision().getId());
        assertEquals("ROLLBACK", rolled.revision().getSource());
    }

    @Test
    void publishedCacheReadsAndWritesRevisionPointers() throws Exception {
        when(values.get("page:template:1:home:current_revision")).thenReturn("101");
        when(values.get("page:template:1:home:r101")).thenReturn(
                "{\"id\":7,\"pageKey\":\"home\",\"schoolId\":1,\"schema\":\"{\\\"blocks\\\":[]}\",\"status\":1}");
        PageTemplate cached = service.getPublishedByKey("home", 1);
        assertNotNull(cached);
        assertEquals("home", cached.getPageKey());

        PageTemplate page = new PageTemplate().setId(7L).setPageKey("home").setSchoolId(1).setSchema("{\"blocks\":[]}").setStatus(1);
        ReflectionTestUtils.invokeMethod(service, "updateRedisCache", page, null);
        ArgumentCaptor<String> cacheKeys = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> cacheValues = ArgumentCaptor.forClass(String.class);
        verify(values, times(4)).set(cacheKeys.capture(), cacheValues.capture(), anyLong(), any());
        assertTrue(cacheKeys.getAllValues().contains("page:template:1:home:current_revision"));
        assertTrue(cacheKeys.getAllValues().contains("page:template:1:home:current_version"));
        assertTrue(cacheValues.getAllValues().stream().anyMatch(value -> value.contains("\"pageKey\":\"home\"")));
    }

    @Test
    void listAndVisibilityQueriesApplySchoolScopeAndRejectForeignPages() {
        PageTemplate global = new PageTemplate().setId(1L).setSchoolId(0).setUpdateTime(java.time.LocalDateTime.now().minusDays(1));
        PageTemplate exact = new PageTemplate().setId(2L).setSchoolId(1).setUpdateTime(java.time.LocalDateTime.now());
        when(pageMapper.selectList(any())).thenReturn(new java.util.ArrayList<>(List.of(global, exact)));
        assertEquals(List.of(exact, global), service.listAll(1));
        when(pageMapper.selectById(3L)).thenReturn(new PageTemplate().setId(3L).setSchoolId(2));
        assertThrows(BusinessException.class, () -> service.getPageById(3L, 1));
        when(pageMapper.selectById(4L)).thenReturn(null);
        assertNull(service.getPageById(4L, 1));
    }

    @Test
    void canonicalSchemaRejectsMalformedVersionsBlocksUrlsAndDeepNesting() {
        assertEquals("{\"schemaVersion\":1,\"blocks\":[]}", invoke("canonicalSchema", " "));
        assertThrows(BusinessException.class, () -> invoke("canonicalSchema", "{\"schemaVersion\":2,\"blocks\":[]}"));
        assertThrows(BusinessException.class, () -> invoke("canonicalSchema", "{\"blocks\":{}}"));
        assertThrows(BusinessException.class, () -> invoke("canonicalSchema", "{\"blocks\":[{\"id\":\"b\",\"type\":\"text\"}]}"));
        assertThrows(BusinessException.class, () -> invoke("canonicalSchema", "{\"blocks\":[{\"id\":\"b\",\"type\":\"text\",\"props\":{\"url\":\"vbscript:run\"}}]}"));
        assertThrows(BusinessException.class, () -> invoke("canonicalSchema", "{\"blocks\":[{\"id\":\"b\",\"type\":\"text\",\"props\":{\"url\":\"data:text/html,x\"}}]}"));
        assertThrows(BusinessException.class, () -> invoke("canonicalSchema", "{\"blocks\":[{\"id\":\"b\",\"type\":\"text\",\"props\":{\"url\":\"file:///tmp/x\"}}]}"));
        assertThrows(BusinessException.class, () -> invoke("canonicalSchema", "{\"blocks\":[{\"id\":\"b\",\"type\":\"text\",\"props\":{\"url\":\"//evil.example\"}}]}"));
        assertThrows(BusinessException.class, () -> invoke("canonicalSchema", "{\"blocks\":[{\"id\":\"b\",\"type\":\"text\",\"props\":{\"url\":\"http://evil.example\"}}]}"));
        String nested = "{\"blocks\":[{\"id\":\"b\",\"type\":\"text\",\"props\":{\"a\":{\"b\":{\"c\":{\"d\":{\"e\":{\"f\":{\"g\":{\"h\":{\"i\":{}}}}}}}}}}]}";
        assertThrows(BusinessException.class, () -> invoke("canonicalSchema", nested));
    }

    @Test
    void publishedPageFallsBackThroughLegacyCacheAndDatabase() throws Exception {
        when(values.get("page:template:1:home:current_revision")).thenReturn(null);
        when(values.get("page:template:1:home:current_version")).thenReturn("42");
        when(values.get("page:template:1:home:v42")).thenReturn(
                "{\"id\":8,\"pageKey\":\"home\",\"schoolId\":1,\"schema\":\"{\\\"blocks\\\":[]}\",\"status\":1}");
        PageTemplate legacyCached = service.getPublishedByKey("home", 1);
        assertEquals(8L, legacyCached.getId());

        reset(values);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenReturn(null);
        PageTemplate persisted = new PageTemplate().setId(9L).setPageKey("home").setSchoolId(1).setStatus(1)
                .setPublishedVersionId(501L).setSchema("{\"blocks\":[]}");
        doReturn(persisted).when(service).getOne(any(), eq(false));
        when(revisionMapper.selectById(501L)).thenReturn(new PageTemplateRevision().setId(501L).setTemplateId(9L)
                .setSchema("{\"schemaVersion\":1,\"blocks\":[]}"));
        assertSame(persisted, service.getPublishedByKey("home", 1));
        verify(values, atLeastOnce()).set(anyString(), anyString(), anyLong(), any());
    }

    @Test
    void legacyCrudAndRevisionlessQueriesCoverMissingAndFallbackPaths() {
        PageTemplateServiceImpl legacy = new PageTemplateServiceImpl(redis, mapper);
        ReflectionTestUtils.setField(legacy, "baseMapper", pageMapper);
        PageTemplate existing = new PageTemplate().setId(10L).setPageKey("old").setSchoolId(1).setSchema("{}");
        when(pageMapper.updateById(existing)).thenReturn(1);
        assertSame(existing, legacy.savePage(existing));
        when(pageMapper.selectById(10L)).thenReturn(null);
        assertDoesNotThrow(() -> legacy.deleteById(10L, 1));
        assertThrows(BusinessException.class, () -> legacy.publish(10L, 1));
        when(pageMapper.selectById(10L)).thenReturn(existing);
        assertTrue(legacy.listVersions(10L, 1, 10, 1).getList().isEmpty());
    }

    @Test
    void cacheReadAndDeleteTolerateRedisFailuresAndDeletePointers() {
        when(values.get("page:template:1:home:current_revision")).thenReturn("7");
        when(values.get("page:template:1:home:r7")).thenReturn("not-json");
        assertNull(service.getPublishedByKey("home", 1));

        PageTemplate page = new PageTemplate().setId(7L).setPageKey("home").setSchoolId(1).setSchema("{}");
        doReturn(page).when(service).getPageById(7L, 1);
        when(values.get("page:template:1:home:current_revision")).thenReturn("7");
        when(values.get("page:template:1:home:current_version")).thenReturn("v");
        when(pageMapper.deleteById(7L)).thenReturn(1);
        service.deleteById(7L, 1);
        verify(redis).delete("page:template:1:home:r7");
        verify(redis).delete("page:template:1:home:vv");
    }

    @Test
    void legacySaveAndPublishPathsWorkWithoutRevisionMappers() {
        PageTemplateServiceImpl legacy = new PageTemplateServiceImpl(redis, mapper);
        ReflectionTestUtils.setField(legacy, "baseMapper", pageMapper);
        when(pageMapper.insert(any(PageTemplate.class))).thenAnswer(invocation -> {
            ((PageTemplate) invocation.getArgument(0)).setId(41L);
            return 1;
        });
        PageTemplate created = legacy.savePage(new PageTemplate().setPageName("legacy").setPageKey("legacy"));
        assertEquals(0, created.getStatus());
        verify(pageMapper).insert(any(PageTemplate.class));

        PageTemplate published = new PageTemplate().setId(41L).setSchoolId(1).setPageKey("legacy")
                .setSchema("{\"blocks\":[]}").setStatus(0);
        when(pageMapper.selectById(41L)).thenReturn(published);
        when(pageMapper.updateById(any(PageTemplate.class))).thenReturn(1);
        legacy.publish(41L, 1);
        assertEquals(1, published.getStatus());
        verify(pageMapper).updateById(published);
    }

    @Test
    void savePageRevisionModeValidatesRequiredFieldsAndDelegatesExistingTemplate() {
        assertThrows(BusinessException.class, () -> service.saveDraft(new PageTemplateDraftCommand(
                null, " ", "home", 1, 1, "{}", null, null, "admin")));
        assertThrows(BusinessException.class, () -> service.saveDraft(new PageTemplateDraftCommand(
                null, "home", " ", 1, 1, "{}", null, null, "admin")));

        PageTemplate existing = new PageTemplate().setId(31L).setPageName("old").setPageKey("old")
                .setPageType(2).setSchoolId(1).setSchema("{\"blocks\":[]}").setVersion(3);
        doReturn(existing).when(service).getPageById(31L, 1);
        when(revisionMapper.selectList(any())).thenReturn(List.of());
        when(revisionMapper.insert(any(PageTemplateRevision.class))).thenAnswer(invocation -> {
            ((PageTemplateRevision) invocation.getArgument(0)).setId(302L);
            return 1;
        });
        when(pageMapper.update(any(), any())).thenReturn(1);
        PageTemplate saved = service.savePage(new PageTemplate().setId(31L).setPageName("new")
                .setPageKey("new-key").setPageType(null).setSchoolId(1)
                .setSchema("{\"blocks\":[]}").setUpdateBy("admin"));
        assertSame(existing, saved);
        verify(revisionMapper).insert(any(PageTemplateRevision.class));
    }

    @Test
    void draftAndPublishRejectPersistenceConflictsAndInvalidRevision() {
        PageTemplate page = new PageTemplate().setId(32L).setPageKey("home").setSchoolId(1)
                .setVersion(2).setStatus(0).setSchema("{\"blocks\":[]}").setDraftVersionId(303L);
        doReturn(page).when(service).getPageById(32L, 1);
        PageTemplateRevision revision = new PageTemplateRevision().setId(303L).setTemplateId(32L)
                .setSchema("{\"blocks\":[]}");
        when(revisionMapper.selectById(anyLong())).thenAnswer(invocation -> {
            long id = invocation.getArgument(0);
            return id == 303L ? revision : null;
        });
        assertThrows(BusinessException.class, () -> service.publish(new PageTemplatePublishCommand(
                32L, 1, 2, 999L, "bad-revision", null, "admin")));

        when(revisionMapper.selectById(999L)).thenReturn(new PageTemplateRevision().setId(999L).setTemplateId(99L));
        assertThrows(BusinessException.class, () -> service.publish(new PageTemplatePublishCommand(
                32L, 1, 2, 999L, "foreign-revision", null, "admin")));

        when(pageMapper.update(any(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.publish(new PageTemplatePublishCommand(
                32L, 1, 2, 303L, "cas-failure", null, "admin")));
    }

    @Test
    void cacheHelpersHandleNullsTransactionsAndLegacyPointers() {
        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(service, "updateRedisCache", null, null));
        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(service, "clearCache", null, 1));
        assertNull(ReflectionTestUtils.invokeMethod(service, "readCachedPage", "missing"));

        PageTemplate page = new PageTemplate().setId(33L).setPageKey("home").setSchoolId(1)
                .setSchema("{\"blocks\":[]}").setStatus(1).setPublishedVersionId(304L);
        doReturn(page).when(service).getPageById(33L, 1);
        when(values.get("page:template:1:home:current_revision")).thenReturn("304");
        when(values.get("page:template:1:home:current_version")).thenReturn("305");
        when(pageMapper.deleteById(33L)).thenReturn(1);
        service.deleteById(33L, 1);
        verify(redis).delete("page:template:1:home:r304");
        verify(redis).delete("page:template:1:home:v305");

        ReflectionTestUtils.invokeMethod(service, "runAfterCommit", (Runnable) () -> page.setStatus(9));
        assertEquals(9, page.getStatus());
    }

    @Test
    void schoolVisibilityAndPublishedLookupCoverGlobalAndFallbackRows() {
        PageTemplate global = new PageTemplate().setSchoolId(0);
        PageTemplate unscoped = new PageTemplate().setSchoolId(null);
        PageTemplate exact = new PageTemplate().setSchoolId(7);
        assertTrue((Boolean) ReflectionTestUtils.invokeMethod(service, "isSchoolVisible", global, 7));
        assertTrue((Boolean) ReflectionTestUtils.invokeMethod(service, "isSchoolVisible", unscoped, 7));
        assertTrue((Boolean) ReflectionTestUtils.invokeMethod(service, "isSchoolVisible", exact, null));
        assertFalse((Boolean) ReflectionTestUtils.invokeMethod(service, "isSchoolVisible", exact, 8));

        doReturn(null).when(service).getOne(any(), eq(false));
        assertNull(ReflectionTestUtils.invokeMethod(service, "findPublishedPage", "home", 7));
        PageTemplate fallback = new PageTemplate().setId(34L).setSchoolId(0).setStatus(1);
        doReturn(null, fallback).when(service).getOne(any(), eq(false));
        assertSame(fallback, ReflectionTestUtils.invokeMethod(service, "findPublishedPage", "home", 7));
    }

    @Test
    void publishCreatesReleaseOutboxAndReturnsIdempotentExistingState() {
        PageTemplate page = new PageTemplate().setId(9L).setSchoolId(1).setPageKey("home").setVersion(2)
                .setStatus(0).setSchema("{\"blocks\":[]}").setDraftVersionId(301L).setUpdateBy("admin");
        PageTemplateRevision revision = new PageTemplateRevision().setId(301L).setTemplateId(9L)
                .setSchema("{\"blocks\":[]}");
        doReturn(page).when(service).getPageById(9L, 1);
        when(revisionMapper.selectById(301L)).thenReturn(revision);
        when(outboxMapper.selectOne(any())).thenReturn(null);
        when(pageMapper.update(any(), any())).thenReturn(1);
        when(outboxMapper.insert(any(PageTemplateReleaseOutbox.class))).thenAnswer(invocation -> {
            ((PageTemplateReleaseOutbox) invocation.getArgument(0)).setId(401L);
            return 1;
        });
        PageTemplateReleaseResult result = service.publish(new PageTemplatePublishCommand(
                9L, 1, 2, 301L, "release-1", null, "admin"));
        assertEquals("PENDING", result.state());
        verify(outboxMapper).insert(any(PageTemplateReleaseOutbox.class));

        PageTemplateReleaseOutbox succeeded = new PageTemplateReleaseOutbox().setId(402L).setReleaseId("release-2")
                .setTemplateId(9L).setRevisionId(301L).setState("SUCCEEDED");
        when(outboxMapper.selectOne(any())).thenReturn(succeeded);
        PageTemplateReleaseResult replay = service.publish(new PageTemplatePublishCommand(
                9L, 1, 2, 301L, "release-2", null, "admin"));
        assertEquals("SUCCEEDED", replay.state());
        verify(outboxMapper, times(1)).insert(any(PageTemplateReleaseOutbox.class));
    }

    @SuppressWarnings("unchecked")
    private <T> T invoke(String method, Object... args) {
        return (T) ReflectionTestUtils.invokeMethod(service, method, args);
    }
}
