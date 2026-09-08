package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.operation.entity.PageTemplate;
import com.feige.service.domain.operation.entity.PageTemplateReleaseOutbox;
import com.feige.service.domain.operation.entity.PageTemplateRevision;
import com.feige.service.domain.operation.mapper.PageTemplateMapper;
import com.feige.service.domain.operation.mapper.PageTemplateReleaseOutboxMapper;
import com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper;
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
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * PageTemplateServiceImpl 第三轮：legacy publish 成功路径、retry FAILED release、getVersion/listVersions 校验、
 * createRevision 系统错误、updateRedisCache/sha256/inspectSchemaNode 深分支
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PageTemplateServiceCoverage3Test extends MybatisPlusTestBase {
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

    private PageTemplate page(Long id, Integer version, Integer status, Long draftRev, Long pubRev) {
        PageTemplate p = new PageTemplate().setId(id).setPageName("p").setPageKey("key1")
                .setSchema("{\"blocks\":[]}").setVersion(version).setStatus(status);
        if (draftRev != null) p.setDraftVersionId(draftRev);
        if (pubRev != null) p.setPublishedVersionId(pubRev);
        return p;
    }

    private PageTemplateRevision rev(Long id, Long templateId, String schema) {
        return new PageTemplateRevision().setId(id).setTemplateId(templateId).setRevisionNo(1)
                .setSchema(schema).setSchemaHash("h");
    }

    @Test
    void publishLegacy_successWithNoRevisionMapper() {
        PageTemplateServiceImpl legacy = spy(new PageTemplateServiceImpl(redis, new ObjectMapper()));
        ReflectionTestUtils.setField(legacy, "baseMapper", mapper);
        doReturn(page(1L, 0, 0, null, null)).when(legacy).getPageById(1L, 0);
        doReturn(true).when(legacy).updateById(any(PageTemplate.class));
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        legacy.publish(1L, 0);
        org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()
                .forEach(s -> s.afterCommit());
        org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        verify(legacy).updateById(argThat(p -> p.getStatus() != null && p.getStatus() == 1));
    }

    @Test
    void publishCommand_retryFailedReleaseAndSucceededEarlyReturn() {
        PageTemplate page = page(1L, 3, 1, 2L, 2L);
        doReturn(page).when(service).getPageById(1L, 0);
        PageTemplateRevision rev = rev(2L, 1L, "{\"blocks\":[]}");
        when(revisionMapper.selectById(2L)).thenReturn(rev);

        // 已发布且成功 → SUCCEEDED 提前返回（无 outbox 记录）
        when(outboxMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        PageTemplateReleaseResult r1 = service.publish(new PageTemplatePublishCommand(1L, 0, 3, 2L, "rel1", null, "u"));
        assertEquals("SUCCEEDED", r1.state());
        verify(service, never()).update(any(Wrapper.class));

        // FAILED release + 同版本重试 → 更新 outbox 为 PENDING + 走完整发布
        PageTemplateReleaseOutbox failed = new PageTemplateReleaseOutbox().setId(9L).setReleaseId("rel2")
                .setTemplateId(1L).setRevisionId(1L).setSchoolId(0).setState("FAILED").setAttempts(2);
        when(outboxMapper.selectOne(any(Wrapper.class))).thenReturn(failed);
        when(service.update(any(Wrapper.class))).thenReturn(true);
        when(outboxMapper.insert(any(PageTemplateReleaseOutbox.class))).thenReturn(1);
        PageTemplateReleaseResult r2 = service.publish(new PageTemplatePublishCommand(1L, 0, 3, 2L, "rel2", null, "u"));
        assertEquals("PENDING", r2.state());
        verify(outboxMapper).update(any(Wrapper.class));
    }

    @Test
    void publishCommand_outboxDuplicateConcurrent() {
        PageTemplate page = page(1L, 0, 0, 2L, null);
        doReturn(page).when(service).getPageById(1L, 0);
        PageTemplateRevision rev = rev(2L, 1L, "{\"blocks\":[]}");
        when(revisionMapper.selectById(2L)).thenReturn(rev);
        when(outboxMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        when(service.update(any(Wrapper.class))).thenReturn(true);
        doThrow(new DuplicateKeyException("dup")).when(outboxMapper).insert(any(PageTemplateReleaseOutbox.class));
        PageTemplateReleaseOutbox concurrent = new PageTemplateReleaseOutbox().setReleaseId("rel3")
                .setTemplateId(1L).setRevisionId(2L).setSchoolId(0).setState("PENDING");
        when(outboxMapper.selectOne(any(Wrapper.class))).thenReturn(null, concurrent);
        PageTemplateReleaseResult r = service.publish(new PageTemplatePublishCommand(1L, 0, 0, 2L, "rel3", null, "u"));
        assertEquals("PENDING", r.state());
    }

    @Test
    void publishCommand_conflictAfterUpdateFails() {
        PageTemplate page = page(1L, 0, 0, 2L, null);
        doReturn(page).when(service).getPageById(1L, 0);
        PageTemplateRevision rev = rev(2L, 1L, "{\"blocks\":[]}");
        when(revisionMapper.selectById(2L)).thenReturn(rev);
        when(outboxMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        when(service.update(any(Wrapper.class))).thenReturn(false);
        assertThrows(BusinessException.class,
                () -> service.publish(new PageTemplatePublishCommand(1L, 0, 0, 2L, "rel4", null, "u")));
    }

    @Test
    void listVersionsAndGetVersion_validationBranches() {
        // 页面不存在
        doReturn(null).when(service).getPageById(99L, 0);
        assertThrows(BusinessException.class, () -> service.listVersions(99L, 1, 10, 0));
        assertThrows(BusinessException.class, () -> service.getVersion(99L, 1L, 0));

        // revisionMapper 为 null → 空页/返回 null
        PageTemplateServiceImpl legacy = spy(new PageTemplateServiceImpl(redis, new ObjectMapper()));
        ReflectionTestUtils.setField(legacy, "baseMapper", mapper);
        doReturn(page(1L, 0, 0, null, null)).when(legacy).getPageById(1L, 0);
        assertTrue(legacy.listVersions(1L, 1, 10, 0).getList().isEmpty());
        assertNull(legacy.getVersion(1L, 1L, 0));

        // revision 不存在或模板不匹配
        doReturn(page(1L, 0, 0, null, null)).when(service).getPageById(1L, 0);
        when(revisionMapper.selectById(5L)).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.getVersion(1L, 5L, 0));
        when(revisionMapper.selectById(6L)).thenReturn(rev(6L, 999L, "{}"));
        assertThrows(BusinessException.class, () -> service.getVersion(1L, 6L, 0));
        when(revisionMapper.selectById(7L)).thenReturn(rev(7L, 1L, "{}"));
        assertNotNull(service.getVersion(1L, 7L, 0));
    }

    @Test
    void rollback_conflictAndCreateRevisionSystemErrors() {
        PageTemplate page = page(1L, 5, 0, null, null);
        doReturn(page).when(service).getPageById(1L, 0);
        when(revisionMapper.selectById(2L)).thenReturn(rev(2L, 1L, "{}"));
        // 版本冲突
        assertThrows(BusinessException.class,
                () -> service.rollback(new PageTemplateRollbackCommand(1L, 0, 4, 2L, "u")));
    }

    @Test
    void createRevision_systemErrorBranches() throws Exception {
        // revisionMapper null → SYSTEM_ERROR
        PageTemplateServiceImpl legacy = spy(new PageTemplateServiceImpl(redis, new ObjectMapper()));
        ReflectionTestUtils.setField(legacy, "baseMapper", mapper);
        assertThrows(BusinessException.class,
                () -> ReflectionTestUtils.invokeMethod(legacy, "createRevision", page(1L, 0, 0, null, null), "{}", "X", "u"));

        // insert 未回填 id → SYSTEM_ERROR
        PageTemplate p = page(1L, 0, 0, null, null);
        when(revisionMapper.selectList(any(Wrapper.class))).thenReturn(Collections.emptyList());
        when(revisionMapper.insert(any(PageTemplateRevision.class))).thenReturn(1);
        assertThrows(BusinessException.class,
                () -> ReflectionTestUtils.invokeMethod(service, "createRevision", p, "{}", "X", "u"));
    }

    @Test
    void createRevision_successWithExistingMaxSeq() throws Exception {
        PageTemplate p = page(1L, 0, 0, null, null);
        PageTemplateRevision existing = new PageTemplateRevision().setTemplateId(1L).setRevisionNo(3);
        when(revisionMapper.selectList(any(Wrapper.class))).thenReturn(Collections.singletonList(existing));
        doAnswer(inv -> {
            ((PageTemplateRevision) inv.getArgument(0)).setId(42L);
            return 1;
        }).when(revisionMapper).insert(any(PageTemplateRevision.class));
        PageTemplateRevision created = ReflectionTestUtils.invokeMethod(service, "createRevision", p, "{}", "X", "u");
        assertNotNull(created);
        assertEquals(4, created.getRevisionNo());
        assertEquals(42L, created.getId());
        assertEquals("VALID", created.getValidationState());
    }

    @Test
    void updateRedisCacheAndSha256() throws Exception {
        PageTemplate p = page(1L, 2, 1, null, 7L);
        PageTemplateRevision rev = rev(7L, 1L, "{\"blocks\":[{\"type\":\"text\",\"text\":\"hi\"}]}");
        ReflectionTestUtils.invokeMethod(service, "updateRedisCache", p, rev);
        verify(values, atLeast(4)).set(anyString(), anyString(), anyLong(), any(java.util.concurrent.TimeUnit.class));

        // sha256 确定性
        String h1 = ReflectionTestUtils.invokeMethod(service, "sha256", "hello");
        String h2 = ReflectionTestUtils.invokeMethod(service, "sha256", "hello");
        assertEquals(h1, h2);
        assertEquals(64, h1.length());
    }

    @Test
    void inspectSchemaNode_deepTypes() {
        // 深对象/数组/文本节点遍历
        String schema = "{\"schemaVersion\":1,\"blocks\":[{\"id\":\"b1\",\"type\":\"text\",\"props\":{\"deep\":{\"x\":1},\"arr\":[1,2,{\"z\":3}],\"actionUrl\":\"https://feige.com/go\"}}],\"meta\":{\"title\":\"t\"}}";
        try {
            ReflectionTestUtils.invokeMethod(service, "canonicalSchema", schema);
        } catch (BusinessException e) {
            fail("合法 schema 不应拒绝: " + e.getMessage());
        }
    }

    @Test
    void valueOrZeroAndReadValue() {
        assertEquals(0, (int) ReflectionTestUtils.invokeMethod(service, "valueOrZero", (Object) null));
        assertEquals(7, (int) ReflectionTestUtils.invokeMethod(service, "valueOrZero", 7));
        when(values.get("page:template:current:key1:0")).thenReturn("v1");
        assertEquals("v1", ReflectionTestUtils.invokeMethod(service, "readValue", "page:template:current:key1:0"));
    }
}
