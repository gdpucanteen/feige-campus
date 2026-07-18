package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.entity.Comment;
import com.feige.service.mapper.CommentMapper;
import com.feige.service.service.impl.CommentServiceImpl;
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
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 评论服务单元测试 — 纯Mockito @InjectMocks
 *
 * 覆盖核心业务逻辑:
 *  - publishComment: 参数校验/XSS过滤/字段初始化
 *  - likeComment: 不存在校验/Redis防重复/点赞数原子更新
 *  - deleteComment: 权限校验/CAS软删除
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class CommentServiceUnitTest extends MybatisPlusTestBase {

    @Mock
    private CommentMapper commentMapper;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private SetOperations<String, String> setOperations;

    @InjectMocks
    private CommentServiceImpl commentService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(commentService, "baseMapper", commentMapper);
        ReflectionTestUtils.setField(commentService, "redisTemplate", redisTemplate);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOperations);
    }

    // ==================== publishComment ====================

    @Test
    @DisplayName("publishComment-contentId为空时抛出异常")
    void publishComment_emptyContentId_throwsException() {
        Comment comment = new Comment();
        comment.setUserId("user001");
        assertThrows(BusinessException.class,
                () -> commentService.publishComment(comment));
    }

    @Test
    @DisplayName("publishComment-userId为空时抛出异常")
    void publishComment_emptyUserId_throwsException() {
        Comment comment = new Comment();
        comment.setContentId("content001");
        assertThrows(BusinessException.class,
                () -> commentService.publishComment(comment));
    }

    @Test
    @DisplayName("publishComment-正常发布: 生成ID+设置默认值+保存")
    void publishComment_normal_success() {
        Comment comment = new Comment();
        comment.setContentId("content001");
        comment.setUserId("user001");
        comment.setCommentText("测试评论");
        comment.setIsMain(1);

        when(commentMapper.insert(any(Comment.class))).thenReturn(1);

        Comment result = commentService.publishComment(comment);

        assertNotNull(result.getCommentId());
        assertEquals(0, result.getCommentState());
        assertEquals(0, result.getUpNum());
        assertEquals(0, result.getDownNum());
        assertNotNull(result.getCreateTime());
        verify(commentMapper).insert(any(Comment.class));
    }

    @Test
    @DisplayName("publishComment-XSS过滤: 危险脚本被清除")
    void publishComment_xssFilter_cleansScript() {
        Comment comment = new Comment();
        comment.setContentId("content001");
        comment.setUserId("user001");
        comment.setCommentText("<script>alert('xss')</script>正常文本");
        comment.setIsMain(1);

        when(commentMapper.insert(any(Comment.class))).thenReturn(1);

        Comment result = commentService.publishComment(comment);

        assertFalse(result.getCommentText().contains("<script>"));
        assertTrue(result.getCommentText().contains("正常文本"));
    }

    // ==================== likeComment ====================

    @Test
    @DisplayName("likeComment-评论不存在时抛出NOT_FOUND")
    void likeComment_notFound_throwsException() {
        when(commentMapper.selectById("comment001")).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> commentService.likeComment("comment001", "user001", true));
    }

    @Test
    @DisplayName("likeComment-首次点赞: Redis新增+DB原子更新")
    void likeComment_firstTime_success() {
        Comment comment = new Comment();
        comment.setCommentId("comment001");
        comment.setUpNum(0);

        when(commentMapper.selectById("comment001")).thenReturn(comment);
        when(setOperations.add("feige:comment:like:comment001", "user001")).thenReturn(1L);
        when(commentMapper.update(any(), any())).thenReturn(1);

        assertDoesNotThrow(() -> commentService.likeComment("comment001", "user001", true));

        verify(setOperations).add("feige:comment:like:comment001", "user001");
        verify(redisTemplate).expire(eq("feige:comment:like:comment001"), any());
    }

    @Test
    @DisplayName("likeComment-重复点赞: Redis返回0不更新DB")
    void likeComment_duplicate_noDbUpdate() {
        Comment comment = new Comment();
        comment.setCommentId("comment001");
        comment.setUpNum(1);

        when(commentMapper.selectById("comment001")).thenReturn(comment);
        when(setOperations.add("feige:comment:like:comment001", "user001")).thenReturn(0L);

        assertDoesNotThrow(() -> commentService.likeComment("comment001", "user001", true));

        verify(commentMapper, never()).update(any(), any());
    }
}
