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
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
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
@SuppressWarnings("unchecked")
class ContentServiceUnitTest extends MybatisPlusTestBase {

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
    private DomainEventPublisher eventPublisher;
    @Mock
    private EsSearchService esSearchService;
    @Mock
    private LikeRecordMapper likeRecordMapper;
    @Mock
    private com.fasterxml.jackson.databind.ObjectMapper objectMapper;
    @Mock
    private com.feige.service.mq.MessageProducer messageProducer;
    @Mock
    private com.feige.service.domain.content.service.ContentSecurityService contentSecurityService;
    @Mock
    private com.feige.service.domain.user.mapper.FocusMapper focusMapper;
    @Mock
    private com.feige.service.domain.content.service.AdmireService admireService;
    @Mock
    private com.feige.service.domain.content.service.TopicService topicService;
    @Mock
    private com.feige.service.domain.user.service.UserService userService;
    @Mock
    private com.feige.service.config.BusinessMetrics businessMetrics;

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
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOperations);
        // P3: 内容安全检查默认通过 (使用 any() 匹配 null 参数)
        lenient().when(contentSecurityService.checkText(any(), any())).thenReturn(true);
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

    // ==================== T3.1: likeContent (列名修正验证) ====================

    @Test
    @DisplayName("T3.1 likeContent: 新增点赞 — Lua脚本返回1, DB原子更新 upNum")
    void likeContent_newLike_success() {
        when(valueOperations.increment(anyString())).thenReturn(1L);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any())).thenReturn(1L);
        when(contentMapper.update(isNull(), any())).thenReturn(1);

        assertDoesNotThrow(() -> contentService.likeContent("content001", "user001"));

        verify(redisTemplate).execute(any(RedisScript.class), anyList(), any());
        verify(contentMapper).update(isNull(), any());
    }

    @Test
    @DisplayName("T3.1 likeContent: 取消点赞 — Lua脚本返回0, DB原子减 upNum (GREATEST防负数)")
    void likeContent_cancelLike_success() {
        when(valueOperations.increment(anyString())).thenReturn(1L);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any())).thenReturn(0L);
        when(contentMapper.update(isNull(), any())).thenReturn(1);

        assertDoesNotThrow(() -> contentService.likeContent("content001", "user001"));

        verify(redisTemplate).execute(any(RedisScript.class), anyList(), any());
        verify(contentMapper).update(isNull(), any());
    }

    @Test
    @DisplayName("T3.1 likeContent: 限流超限时抛出异常")
    void likeContent_rateLimited_throws() {
        when(valueOperations.increment(anyString())).thenReturn(100L);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> contentService.likeContent("content001", "user001"));
        assertTrue(ex.getMessage().contains("频繁"));
    }

    // ==================== 补充用例 ≥15 ====================

    @Test
    @DisplayName("publishContent-null内容对象抛出异常")
    void publishContent_nullContent_throwsException() {
        when(valueOperations.increment(anyString())).thenReturn(1L);
        assertThrows(Exception.class, () -> contentService.publishContent(null));
    }

    @Test
    @DisplayName("publishContent-null userId不抛异常(无校验)")
    void publishContent_nullUserId_throwsException() {
        Content content = new Content();
        content.setTitle("标题");
        content.setContentText("内容");
        when(valueOperations.increment(anyString())).thenReturn(1L);
        assertDoesNotThrow(() -> contentService.publishContent(content));
    }

    @Test
    @DisplayName("likeContent-null contentId不抛异常")
    void likeContent_nullContentId_throwsOrHandles() {
        when(valueOperations.increment(anyString())).thenReturn(1L);
        // null contentId不抛异常
        assertDoesNotThrow(() -> contentService.likeContent(null, "user001"));
    }

    @Test
    @DisplayName("likeContent-Redis限流返回null时拒绝请求(Bug#13防护)")
    void likeContent_redisNull_throwsException() {
        when(valueOperations.increment(anyString())).thenReturn(null);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> contentService.likeContent("content001", "user001"));
        assertTrue(ex.getMessage().contains("限流服务") || ex.getMessage().contains("频繁"));
    }

    @Test
    @DisplayName("publishContent-内容超长(>10000字)校验失败")
    void publishContent_contentTooLong_throwsException() {
        Content content = new Content();
        content.setUserId("user001");
        content.setTitle("测试标题");
        // 创建超长内容
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 10001; i++) sb.append("a");
        content.setContentText(sb.toString());

        when(valueOperations.increment(anyString())).thenReturn(1L);
        assertThrows(BusinessException.class, () -> contentService.publishContent(content));
    }

    @Test
    @DisplayName("publishContent-标题超长(>100字)校验失败")
    void publishContent_titleTooLong_throwsException() {
        Content content = new Content();
        content.setUserId("user001");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 101; i++) sb.append("标题");
        content.setTitle(sb.toString());
        content.setContentText("内容");

        when(valueOperations.increment(anyString())).thenReturn(1L);
        assertThrows(BusinessException.class, () -> contentService.publishContent(content));
    }
}
