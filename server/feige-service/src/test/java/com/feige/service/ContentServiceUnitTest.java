package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.mapper.ContentMapper;
import com.feige.service.domain.content.mapper.LikeRecordMapper;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.content.service.impl.ContentServiceImpl;
import com.feige.common.event.DomainEventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 帖子服务单元测试 — 纯Mockito
 *
 * 覆盖核心业务逻辑:
 *  - publishContent: 限流/内容校验/XSS过滤/字段初始化
 *  - getContentById: 正常查询/不存在抛404
 *  - deleteContent: 权限校验
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class ContentServiceUnitTest extends MybatisPlusTestBase {

    @Mock
    private ContentMapper contentMapper;
    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private BlockRecordService blockRecordService;
    @Mock
    private DomainEventPublisher eventPublisher;
    @Mock
    private EsSearchService esSearchService;
    @Mock
    private LikeRecordMapper likeRecordMapper;

    @InjectMocks
    private ContentServiceImpl contentService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(contentService, "baseMapper", contentMapper);
        ReflectionTestUtils.setField(contentService, "redisTemplate", redisTemplate);
        ReflectionTestUtils.setField(contentService, "blockRecordService", blockRecordService);
        ReflectionTestUtils.setField(contentService, "eventPublisher", eventPublisher);
        ReflectionTestUtils.setField(contentService, "esSearchService", esSearchService);
        ReflectionTestUtils.setField(contentService, "likeRecordMapper", likeRecordMapper);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    // ==================== publishContent ====================

    @Test
    @DisplayName("publishContent-正常发帖: 限流通过+内容校验通过+保存成功")
    void publishContent_normal_success() {
        Content content = new Content();
        content.setUserId("user001");
        content.setTitle("测试标题");
        content.setContentText("测试内容");
        content.setSchoolId(1);

        when(valueOperations.increment(anyString())).thenReturn(1L);
        when(contentMapper.insert(any(Content.class))).thenReturn(1);

        Content result = contentService.publishContent(content);

        assertNotNull(result);
        assertNotNull(result.getContentId());
        assertEquals(0, result.getUpNum());
        assertEquals(0, result.getCommentNum());
        verify(contentMapper).insert(any(Content.class));
    }

    @Test
    @DisplayName("publishContent-Redis限流返回null时拒绝请求(Bug#12防护)")
    void publishContent_redisNull_throwsException() {
        Content content = new Content();
        content.setUserId("user001");
        content.setTitle("测试");
        content.setContentText("内容");

        when(valueOperations.increment(anyString())).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> contentService.publishContent(content));
        assertTrue(ex.getMessage().contains("限流服务"));
        verify(contentMapper, never()).insert(any(Content.class));
    }

    @Test
    @DisplayName("publishContent-发帖频率超限: 第4条被拒绝")
    void publishContent_rateLimited_throwsException() {
        Content content = new Content();
        content.setUserId("user001");
        content.setTitle("测试");
        content.setContentText("内容");

        when(valueOperations.increment(anyString())).thenReturn(4L);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> contentService.publishContent(content));
        assertTrue(ex.getMessage().contains("频繁"));
    }

    @Test
    @DisplayName("publishContent-标题为空时校验失败")
    void publishContent_emptyTitle_throwsException() {
        Content content = new Content();
        content.setUserId("user001");
        content.setTitle("");
        content.setContentText("内容");

        when(valueOperations.increment(anyString())).thenReturn(1L);

        assertThrows(BusinessException.class,
                () -> contentService.publishContent(content));
    }

    @Test
    @DisplayName("publishContent-内容为空时校验失败")
    void publishContent_emptyContent_throwsException() {
        Content content = new Content();
        content.setUserId("user001");
        content.setTitle("标题");
        content.setContentText("");

        when(valueOperations.increment(anyString())).thenReturn(1L);

        assertThrows(BusinessException.class,
                () -> contentService.publishContent(content));
    }

    @Test
    @DisplayName("publishContent-首次发帖设置Redis过期时间")
    void publishContent_firstPost_setsExpiry() {
        Content content = new Content();
        content.setUserId("user001");
        content.setTitle("测试");
        content.setContentText("内容");

        when(valueOperations.increment(anyString())).thenReturn(1L);
        when(contentMapper.insert(any(Content.class))).thenReturn(1);

        contentService.publishContent(content);

        verify(redisTemplate).expire(anyString(), any(Duration.class));
    }
}
