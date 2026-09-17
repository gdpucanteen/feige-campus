package com.feige.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.mapper.ContentMapper;
import com.feige.service.domain.content.mapper.LikeRecordMapper;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.content.service.impl.ContentServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * P0-3 跨校广场单元测试 — getCrossContents 分支覆盖
 *
 * 覆盖: cross 开关（返回目标学校公开内容）/ 越权（schoolId<=0 不查库返回空页、
 * 匿名浏览不触发拉黑查询）/ 空态（无内容返回空列表）/ 树洞匿名化
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
@SuppressWarnings("unchecked")
class ContentCrossSchoolTest extends MybatisPlusTestBase {

    @Mock
    private ContentMapper contentMapper;
    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private SetOperations<String, String> setOperations;
    @Mock
    private BlockRecordService blockRecordService;
    @Mock
    private com.feige.common.event.DomainEventPublisher eventPublisher;
    @Mock
    private EsSearchService esSearchService;
    @Mock
    private LikeRecordMapper likeRecordMapper;
    @Mock
    private com.feige.service.mq.MessageProducer messageProducer;
    @Mock
    private com.feige.service.domain.content.service.ContentSecurityService contentSecurityService;
    @Mock
    private com.feige.service.domain.user.service.FocusService focusService;
    @Mock
    private com.feige.service.domain.content.service.AdmireService admireService;
    @Mock
    private com.feige.service.domain.content.service.TopicService topicService;
    @Mock
    private com.feige.service.domain.user.service.UserService userService;
    @Mock
    private com.feige.service.config.BusinessMetrics businessMetrics;

    private ContentServiceImpl contentService;

    @BeforeEach
    void setUp() {
        contentService = spy(new ContentServiceImpl(redisTemplate, blockRecordService, eventPublisher,
                esSearchService, likeRecordMapper, new com.fasterxml.jackson.databind.ObjectMapper(),
                messageProducer, contentSecurityService, focusService, admireService, topicService,
                userService, businessMetrics));
        ReflectionTestUtils.setField(contentService, "baseMapper", contentMapper);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOperations);
    }

    private void stubPageReturn(Page<Content> page) {
        doReturn(page).when(contentService).page(any(), any());
    }

    @Test
    @DisplayName("cross-正常: 返回目标学校公开内容")
    void crossContents_targetSchool_returnsPage() {
        Page<Content> page = new Page<>(1, 10);
        Content c = new Content().setContentId("c1").setSchoolId(2).setVisibleRange(0);
        page.setRecords(List.of(c));
        page.setTotal(1);
        stubPageReturn(page);

        Page<Content> result = contentService.getCrossContents(1, 10, 2, null, -1, "viewer1");

        assertSame(page, result);
        assertEquals(1, result.getTotal());
        assertEquals("c1", result.getRecords().get(0).getContentId());
    }

    @Test
    @DisplayName("cross-越权防护: schoolId<=0（未登录且未指定学校）返回空页，不查库")
    void crossContents_nonPositiveSchoolId_returnsEmptyWithoutDb() {
        Page<Content> result = contentService.getCrossContents(1, 10, 0, null, -1, "viewer1");

        assertNotNull(result);
        assertEquals(0, result.getTotal());
        assertTrue(result.getRecords() == null || result.getRecords().isEmpty());
        verify(contentMapper, never()).selectPage(any(), any());
    }

    @Test
    @DisplayName("cross-匿名浏览: 无 viewer 时不触发拉黑过滤，仍查目标学校")
    void crossContents_anonymousViewer_skipsBlockFilter() {
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of());
        stubPageReturn(page);

        Page<Content> result = contentService.getCrossContents(1, 10, 3, null, -1, null);

        assertSame(page, result);
        verify(blockRecordService, never()).list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
    }

    @Test
    @DisplayName("cross-空态: 目标学校无公开内容返回空列表")
    void crossContents_noContent_returnsEmptyList() {
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        stubPageReturn(page);

        Page<Content> result = contentService.getCrossContents(1, 10, 5, null, -1, "viewer1");

        assertSame(page, result);
        assertTrue(result.getRecords().isEmpty());
        assertEquals(0, result.getTotal());
    }

    @Test
    @DisplayName("cross-树洞匿名化: contentType=2 的帖子作者ID被隐藏")
    void crossContents_anonymousType_masksUserId() {
        Page<Content> page = new Page<>(1, 10);
        Content treeHole = new Content().setContentId("c2").setContentType(2).setUserId("realUser");
        page.setRecords(List.of(treeHole));
        stubPageReturn(page);

        Page<Content> result = contentService.getCrossContents(1, 10, 2, null, -1, null);

        assertEquals("anonymous", result.getRecords().get(0).getUserId());
    }
}
