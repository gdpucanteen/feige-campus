package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.mapper.CommentMapper;
import com.feige.service.domain.content.service.impl.CommentServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 评论服务单元测试
 *
 * 覆盖核心业务逻辑:
 *  - publishComment: 参数校验/XSS过滤/字段初始化
 *  - pageMainComments: 分页查询主评论
 *  - getChildComments: 查询子评论
 *  - likeComment: 不存在校验/Redis防重复/点赞数原子更新/取消点赞
 *  - deleteComment: 不存在/权限校验/软删除
 *  - updateChildrenNum: 正数delta/负数delta
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class CommentServiceUnitTest extends MybatisPlusTestBase {

    @Mock private CommentMapper commentMapper;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private SetOperations<String, String> setOperations;

    private CommentServiceImpl commentService;

    @BeforeEach
    void setUp() {
        commentService = spy(new CommentServiceImpl(redisTemplate));
        ReflectionTestUtils.setField(commentService, "baseMapper", commentMapper);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOperations);
        lenient().when(commentMapper.selectList(any())).thenReturn(java.util.Collections.emptyList());
    }

    // ==================== publishComment ====================

    @Nested
    @DisplayName("publishComment 发布评论")
    class PublishCommentTests {

        @Test
        @DisplayName("contentId为空时抛出异常")
        void emptyContentId_throwsException() {
            Comment comment = new Comment();
            comment.setUserId("user001");
            assertThrows(BusinessException.class,
                    () -> commentService.publishComment(comment));
        }

        @Test
        @DisplayName("userId为空时抛出异常")
        void emptyUserId_throwsException() {
            Comment comment = new Comment();
            comment.setContentId("content001");
            assertThrows(BusinessException.class,
                    () -> commentService.publishComment(comment));
        }

        @Test
        @DisplayName("正常发布: 生成ID+设置默认值+保存")
        void normalPublish_success() {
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
            assertEquals(0, result.getInformNum());
            assertEquals(0, result.getChildrenNum());
            assertNotNull(result.getCreateTime());
            verify(commentMapper).insert(any(Comment.class));
        }

        @Test
        @DisplayName("XSS过滤: 危险脚本被清除")
        void xssFilter_cleansScript() {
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

        @Test
        @DisplayName("评论文本为空时不做XSS过滤(不报错)")
        void nullText_noXssFilter() {
            Comment comment = new Comment();
            comment.setContentId("content001");
            comment.setUserId("user001");
            comment.setCommentText(null);

            when(commentMapper.insert(any(Comment.class))).thenReturn(1);

            Comment result = commentService.publishComment(comment);
            assertNotNull(result.getCommentId());
        }
    }

    // ==================== pageMainComments ====================

    @Test
    @DisplayName("pageMainComments: 分页查询主评论")
    void pageMainComments_success() {
        Page<Comment> mockPage = new Page<>(1, 10);
        mockPage.setRecords(java.util.Collections.emptyList());
        when(commentMapper.selectPage(any(), any(Wrapper.class))).thenReturn(mockPage);

        Page<Comment> result = commentService.pageMainComments(1, 10, "content001");

        assertNotNull(result);
        verify(commentMapper).selectPage(any(), any(Wrapper.class));
    }

    // ==================== getChildComments ====================

    @Test
    @DisplayName("getChildComments: 查询子评论列表")
    void getChildComments_success() {
        Comment c1 = new Comment();
        c1.setCommentId("c1");
        c1.setCommentText("回复1");

        when(commentMapper.selectList(any(Wrapper.class))).thenReturn(List.of(c1));

        List<Comment> result = commentService.getChildComments("parent001");

        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals("c1", result.get(0).getCommentId());
    }

    @Test
    @DisplayName("getChildComments: 无子评论时返回空列表")
    void getChildComments_empty() {
        when(commentMapper.selectList(any(Wrapper.class))).thenReturn(java.util.Collections.emptyList());

        List<Comment> result = commentService.getChildComments("parent001");
        assertTrue(result.isEmpty());
    }

    // ==================== likeComment ====================

    @Nested
    @DisplayName("likeComment 点赞/取消点赞")
    class LikeCommentTests {

        @Test
        @DisplayName("评论不存在时抛出NOT_FOUND")
        void commentNotFound_throwsException() {
            when(commentMapper.selectById("comment001")).thenReturn(null);
            assertThrows(BusinessException.class,
                    () -> commentService.likeComment("comment001", "user001", true));
        }

        @Test
        @DisplayName("首次点赞: Redis新增+设置TTL+DB原子更新")
        void firstLike_success() {
            Comment comment = new Comment();
            comment.setCommentId("comment001");
            comment.setUpNum(0);

            when(commentMapper.selectById("comment001")).thenReturn(comment);
            when(setOperations.add("feige:comment:like:comment001", "user001")).thenReturn(1L);
            doReturn(true).when(commentService).update(any(Wrapper.class));

            assertDoesNotThrow(() -> commentService.likeComment("comment001", "user001", true));

            verify(setOperations).add("feige:comment:like:comment001", "user001");
            verify(redisTemplate).expire(eq("feige:comment:like:comment001"), any());
        }

        @Test
        @DisplayName("重复点赞: Redis返回0不更新DB")
        void duplicateLike_noDbUpdate() {
            Comment comment = new Comment();
            comment.setCommentId("comment001");
            comment.setUpNum(1);

            when(commentMapper.selectById("comment001")).thenReturn(comment);
            when(setOperations.add("feige:comment:like:comment001", "user001")).thenReturn(0L);

            commentService.likeComment("comment001", "user001", true);

            verify(commentService, never()).update(any(Wrapper.class));
        }

        @Test
        @DisplayName("取消点赞: Redis移除+DB原子减1(GREATEST防负数)")
        void unlike_success() {
            Comment comment = new Comment();
            comment.setCommentId("comment001");
            comment.setUpNum(2);

            when(commentMapper.selectById("comment001")).thenReturn(comment);
            when(setOperations.remove("feige:comment:like:comment001", "user001")).thenReturn(1L);
            doReturn(true).when(commentService).update(any(Wrapper.class));

            commentService.likeComment("comment001", "user001", false);

            verify(setOperations).remove("feige:comment:like:comment001", "user001");
            verify(commentService).update(any(Wrapper.class));
        }

        @Test
        @DisplayName("取消点赞但未点过赞: Redis返回0不更新DB")
        void unlikeNotLiked_noDbUpdate() {
            Comment comment = new Comment();
            comment.setCommentId("comment001");
            comment.setUpNum(0);

            when(commentMapper.selectById("comment001")).thenReturn(comment);
            when(setOperations.remove("feige:comment:like:comment001", "user001")).thenReturn(0L);

            commentService.likeComment("comment001", "user001", false);

            verify(commentService, never()).update(any(Wrapper.class));
        }

        @Test
        @DisplayName("Redis add返回null时不更新DB(防NPE)")
        void redisAddNull_noDbUpdate() {
            Comment comment = new Comment();
            comment.setCommentId("comment001");
            comment.setUpNum(0);

            when(commentMapper.selectById("comment001")).thenReturn(comment);
            when(setOperations.add("feige:comment:like:comment001", "user001")).thenReturn(null);

            commentService.likeComment("comment001", "user001", true);

            verify(commentService, never()).update(any(Wrapper.class));
        }
    }

    // ==================== deleteComment ====================

    @Nested
    @DisplayName("deleteComment 删除评论")
    class DeleteCommentTests {

        @Test
        @DisplayName("评论不存在时抛出NOT_FOUND")
        void notFound_throwsException() {
            when(commentMapper.selectById("comment001")).thenReturn(null);

            assertThrows(BusinessException.class,
                    () -> commentService.deleteComment("comment001", "user001"));
        }

        @Test
        @DisplayName("非本人评论时抛出FORBIDDEN")
        void notOwner_throwsException() {
            Comment comment = new Comment();
            comment.setCommentId("comment001");
            comment.setUserId("user002"); // 他人评论

            when(commentMapper.selectById("comment001")).thenReturn(comment);

            assertThrows(BusinessException.class,
                    () -> commentService.deleteComment("comment001", "user001"));
        }

        @Test
        @DisplayName("本人删除: 状态改为3(已删除)+更新时间")
        void ownerDelete_success() {
            Comment comment = new Comment();
            comment.setCommentId("comment001");
            comment.setUserId("user001");

            when(commentMapper.selectById("comment001")).thenReturn(comment);
            when(commentMapper.updateById(any(Comment.class))).thenReturn(1);

            commentService.deleteComment("comment001", "user001");

            assertEquals(3, comment.getCommentState());
            assertNotNull(comment.getUpdateTime());
            verify(commentMapper).updateById(any(Comment.class));
        }
    }

    // ==================== updateChildrenNum ====================

    @Nested
    @DisplayName("updateChildrenNum 更新子评论数")
    class UpdateChildrenNumTests {

        @Test
        @DisplayName("正数delta: 使用原子SQL加法")
        void positiveDelta_success() {
            doReturn(true).when(commentService).update(any(Wrapper.class));

            commentService.updateChildrenNum("comment001", 2);

            verify(commentService).update(any(Wrapper.class));
        }

        @Test
        @DisplayName("负数delta: 使用GREATEST(0, ...)防负数")
        void negativeDelta_success() {
            doReturn(true).when(commentService).update(any(Wrapper.class));

            commentService.updateChildrenNum("comment001", -1);

            verify(commentService).update(any(Wrapper.class));
        }

        @Test
        @DisplayName("delta为0: 走正数分支")
        void zeroDelta_success() {
            doReturn(true).when(commentService).update(any(Wrapper.class));

            commentService.updateChildrenNum("comment001", 0);

            verify(commentService).update(any(Wrapper.class));
        }
    }
}
