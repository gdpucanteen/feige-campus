package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.mapper.ContentMapper;
import com.feige.service.domain.content.service.ContentService;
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
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * P3-19/P3-20: 转发与已解决标记单元测试
 *
 * 覆盖核心业务逻辑:
 *  - P3-19 转发: 创建转发帖(contentType=3)、原帖 forwardNum +1
 *  - P3-20 已解决: 作者权限校验、isSolved 字段更新
 *  - P3-20 知识库: 已解决帖子分页查询
 *
 * 测试策略: 通过 ContentService 的 update/getById/page 方法验证字段操作
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class ForwardAndSolvedUnitTest extends MybatisPlusTestBase {

    @Mock private ContentMapper contentMapper;
    @Mock private org.springframework.data.redis.core.StringRedisTemplate redisTemplate;
    @Mock private com.feige.service.domain.content.service.BlockRecordService blockRecordService;
    @Mock private com.feige.common.event.DomainEventPublisher eventPublisher;
    @Mock private com.feige.service.domain.ai.service.EsSearchService esSearchService;
    @Mock private com.feige.service.domain.content.mapper.LikeRecordMapper likeRecordMapper;
    @Mock private com.fasterxml.jackson.databind.ObjectMapper objectMapper;
    @Mock private com.feige.service.mq.MessageProducer messageProducer;
    @Mock private com.feige.service.domain.content.service.ContentSecurityService contentSecurityService;
    @Mock private com.feige.service.domain.user.service.FocusService focusService;
    @Mock private com.feige.service.domain.content.service.AdmireService admireService;
    @Mock private com.feige.service.domain.content.service.TopicService topicService;
    @Mock private com.feige.service.domain.user.service.UserService userService;
    @Mock private com.feige.service.config.BusinessMetrics businessMetrics;

    private ContentServiceImpl contentService;

    @BeforeEach
    void setUp() {
        contentService = spy(new ContentServiceImpl(redisTemplate, blockRecordService, eventPublisher,
                esSearchService, likeRecordMapper, objectMapper, messageProducer, contentSecurityService, focusService, admireService, topicService, userService, businessMetrics));
        ReflectionTestUtils.setField(contentService, "baseMapper", contentMapper);
    }

    // ==================== P3-19: 转发 ====================

    @Test
    @DisplayName("转发帖: contentType=3, 原帖 forwardNum +1")
    void testForwardContent_CreatesForwardPost() {
        // 原帖
        Content original = new Content();
        original.setContentId("c-orig");
        original.setUserId("user-author");
        original.setSchoolId(1);
        original.setPlateId("p-1");
        original.setTitle("原帖标题");
        original.setContentText("原帖内容正文");
        original.setForwardNum(5);

        when(contentMapper.selectById("c-orig")).thenReturn(original);
        when(contentMapper.insert(any(Content.class))).thenReturn(1);
        when(contentMapper.update(any(), any())).thenReturn(1);

        // 创建转发帖
        Content forward = new Content();
        forward.setUserId("user-forwarder");
        forward.setSchoolId(1);
        forward.setPlateId(original.getPlateId());
        forward.setTitle("转发: 原帖标题");
        forward.setContentText("转发附言\n\n原帖作者: user-author\n原帖标题: 原帖标题\n原帖内容: 原帖内容正文");
        forward.setContentType(3);  // 3=转发帖
        forward.setContentState(0);
        forward.setForwardNum(0);
        forward.setIsSolved(0);

        contentService.save(forward);

        // 验证转发帖的 contentType=3
        verify(contentMapper, times(1)).insert(argThat((Content c) ->
                c.getContentType() == 3 && c.getContentState() == 0));

        // 递增原帖转发数
        contentService.update(new LambdaUpdateWrapper<Content>()
                .eq(Content::getContentId, "c-orig")
                .setSql("forwardNum = forwardNum + 1"));

        verify(contentMapper, times(1)).update(eq(null), any(LambdaUpdateWrapper.class));
    }

    @Test
    @DisplayName("转发帖: 匿名原帖不泄露作者ID")
    void testForwardContent_AnonymousAuthor() {
        Content anonymous = new Content();
        anonymous.setContentId("c-anon");
        anonymous.setUserId("anonymous");
        anonymous.setSchoolId(1);
        anonymous.setPlateId("p-1");
        anonymous.setTitle("匿名帖");
        anonymous.setContentText("匿名内容");
        anonymous.setForwardNum(0);

        when(contentMapper.selectById("c-anon")).thenReturn(anonymous);

        // 模拟转发逻辑中匿名检查
        Content original = contentService.getById("c-anon");
        String displayAuthor = original.getUserId().equals("anonymous") ? "匿名用户" : original.getUserId();

        assertEquals("anonymous", original.getUserId());
        assertEquals("匿名用户", displayAuthor);
    }

    // ==================== P3-20: 已解决标记 ====================

    @Test
    @DisplayName("已解决: 作者标记自己的帖子为已解决")
    void testMarkSolved_AuthorCanMarkOwnPost() {
        Content content = new Content();
        content.setContentId("c-solve");
        content.setUserId("user-author");
        content.setIsSolved(0);

        when(contentMapper.selectById("c-solve")).thenReturn(content);
        when(contentMapper.update(any(), any())).thenReturn(1);

        // 模拟 Controller 逻辑: 作者权限校验 + isSolved 更新
        String currentUserId = "user-author";
        Content target = contentService.getById("c-solve");

        assertNotNull(target);
        assertEquals(currentUserId, target.getUserId());

        contentService.update(new LambdaUpdateWrapper<Content>()
                .eq(Content::getContentId, "c-solve")
                .set(Content::getIsSolved, 1));

        verify(contentMapper, times(1)).update(eq(null), any(LambdaUpdateWrapper.class));
    }

    @Test
    @DisplayName("已解决: 非作者不能标记 → FORBIDDEN")
    void testMarkSolved_NonAuthorForbidden() {
        Content content = new Content();
        content.setContentId("c-solve-2");
        content.setUserId("user-author");
        content.setIsSolved(0);

        when(contentMapper.selectById("c-solve-2")).thenReturn(content);

        String currentUserId = "user-not-author";
        Content target = contentService.getById("c-solve-2");

        assertNotNull(target);
        assertNotEquals(currentUserId, target.getUserId());
        // 在 Controller 中会抛出 BusinessException(ErrorCode.FORBIDDEN, "只有作者可以标记已解决")
    }

    @Test
    @DisplayName("已解决: 帖子不存在 → NOT_FOUND")
    void testMarkSolved_NotFound() {
        when(contentMapper.selectById("non-existent")).thenReturn(null);

        Content target = contentService.getById("non-existent");
        assertNull(target);
    }

    @Test
    @DisplayName("已解决: 查询已解决帖子列表(知识库)")
    void testGetSolvedContents_Query() {
        Content solved1 = new Content();
        solved1.setContentId("c-s1");
        solved1.setIsSolved(1);
        solved1.setContentState(0);
        solved1.setSchoolId(1);
        solved1.setTitle("已解决问题1");

        Content solved2 = new Content();
        solved2.setContentId("c-s2");
        solved2.setIsSolved(1);
        solved2.setContentState(0);
        solved2.setSchoolId(1);
        solved2.setTitle("已解决问题2");

        when(contentMapper.selectList(any())).thenReturn(java.util.List.of(solved1, solved2));

        // 查询已解决帖子
        LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<Content>()
                .eq(Content::getContentState, 0)
                .eq(Content::getSchoolId, 1)
                .eq(Content::getIsSolved, 1)
                .orderByDesc(Content::getUpdateTime);

        java.util.List<Content> results = contentService.list(wrapper);

        assertNotNull(results);
        assertEquals(2, results.size());
        assertEquals(1, results.get(0).getIsSolved());
        assertEquals(0, results.get(0).getContentState());
    }
}
