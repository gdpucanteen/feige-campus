package com.feige.service;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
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
import com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PageTemplateServiceVersioningTest {

    @Mock private PageTemplateMapper pageTemplateMapper;
    @Mock private PageTemplateRevisionMapper revisionMapper;
    @Mock private PageTemplateReleaseOutboxMapper outboxMapper;
    @Mock private StringRedisTemplate redisTemplate;

    private PageTemplateServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PageTemplateServiceImpl(redisTemplate, new ObjectMapper(), revisionMapper, outboxMapper);
        ReflectionTestUtils.setField(service, "baseMapper", pageTemplateMapper);
    }

    @Test
    void saveDraft_rejectsStaleExpectedVersion() {
        PageTemplate page = new PageTemplate().setId(1L).setVersion(4).setSchoolId(7).setPageName("Home").setPageKey("home");
        when(pageTemplateMapper.selectById(1L)).thenReturn(page);

        assertThrows(BusinessException.class, () -> service.saveDraft(new PageTemplateDraftCommand(
                1L, "Home", "home", 0, 7, "{\"blocks\":[]}", 3, "m-1", "admin")));
    }

    @Test
    void saveDraft_normalizesLegacyArrayAndCreatesRevision() {
        PageTemplate page = new PageTemplate().setId(1L).setVersion(0).setSchoolId(7).setPageName("Home").setPageKey("home");
        when(pageTemplateMapper.selectById(1L)).thenReturn(page);
        when(revisionMapper.selectList(any())).thenReturn(List.of());
        doAnswer(invocation -> {
            PageTemplateRevision revision = invocation.getArgument(0);
            revision.setId(101L);
            return 1;
        }).when(revisionMapper).insert(any(PageTemplateRevision.class));
        when(pageTemplateMapper.update(any(), any())).thenReturn(1);

        var result = service.saveDraft(new PageTemplateDraftCommand(
                1L, "Home", "home", 0, 7,
                "[{\"id\":\"b1\",\"type\":\"text\",\"props\":{}}]",
                0, "m-1", "admin"));

        assertEquals(101L, result.revision().getId());
        assertEquals(1, result.revision().getRevisionNo());
        verify(revisionMapper).insert(any(PageTemplateRevision.class));
    }

    @Test
    void saveDraft_normalizesLegacyComponentsObject() {
        PageTemplate page = new PageTemplate().setId(1L).setVersion(0).setSchoolId(7).setPageName("Home").setPageKey("home");
        when(pageTemplateMapper.selectById(1L)).thenReturn(page);
        when(revisionMapper.selectList(any())).thenReturn(List.of());
        doAnswer(invocation -> {
            PageTemplateRevision revision = invocation.getArgument(0);
            revision.setId(102L);
            return 1;
        }).when(revisionMapper).insert(any(PageTemplateRevision.class));
        when(pageTemplateMapper.update(any(), any())).thenReturn(1);

        var result = service.saveDraft(new PageTemplateDraftCommand(
                1L, "Home", "home", 0, 7,
                "{\"version\":1,\"components\":[{\"id\":\"legacy\",\"type\":\"text\",\"props\":{}}]}",
                0, "m-2", "admin"));

        assertTrue(result.revision().getSchema().contains("\"blocks\""));
        assertTrue(result.revision().getSchema().contains("\"schemaVersion\":1"));
    }

    @Test
    void saveDraft_rejectsInsecureAssetProtocol() {
        assertThrows(BusinessException.class, () -> service.saveDraft(new PageTemplateDraftCommand(
                1L, "Home", "home", 0, 7,
                "{\"schemaVersion\":1,\"blocks\":[{\"id\":\"image\",\"type\":\"image\",\"props\":{\"src\":\"http://evil.example/image.png\"}}]}",
                0, "m-3", "admin")));
    }

    @Test
    void publish_createsDurableOutboxAndUsesDraftRevision() {
        PageTemplate page = new PageTemplate().setId(1L).setVersion(0).setSchoolId(7).setPageKey("home")
                .setPageName("Home").setStatus(0).setDraftVersionId(101L).setSchema("{\"schemaVersion\":1,\"blocks\":[]}");
        PageTemplate updated = new PageTemplate().setId(1L).setVersion(1).setSchoolId(7).setPageKey("home")
                .setPageName("Home").setStatus(1).setPublishedVersionId(101L)
                .setSchema("{\"schemaVersion\":1,\"blocks\":[]}");
        PageTemplateRevision revision = new PageTemplateRevision().setId(101L).setTemplateId(1L).setSchema("{\"schemaVersion\":1,\"blocks\":[]}");
        when(pageTemplateMapper.selectById(1L)).thenReturn(page, updated);
        when(revisionMapper.selectById(101L)).thenReturn(revision);
        when(pageTemplateMapper.update(any(), any())).thenReturn(1);
        when(outboxMapper.selectOne(any())).thenReturn(null);

        var result = service.publish(new PageTemplatePublishCommand(1L, 7, 0, 101L, "release-1", "initial", "admin"));

        assertEquals("release-1", result.releaseId());
        assertEquals("PENDING", result.state());
        verify(outboxMapper).insert(any(PageTemplateReleaseOutbox.class));
    }
}
