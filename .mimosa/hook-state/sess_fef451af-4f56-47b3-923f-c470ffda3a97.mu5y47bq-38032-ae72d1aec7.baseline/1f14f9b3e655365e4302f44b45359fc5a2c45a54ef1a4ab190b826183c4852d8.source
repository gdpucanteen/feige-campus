package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.entity.CommentLike;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.content.mapper.CommentLikeMapper;
import com.feige.service.domain.content.mapper.CommentMapper;
import com.feige.service.domain.content.service.ContentService;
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
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 评论服务单元测试
 *
 * 覆盖核心业务逻辑:
 *  - publishComment: 参数校验/XSS过滤/字段初始化/评论数同步
 *  - pageMainComments: 分页查询主评论
 *  - getChildComments: 查询子评论
 *  - likeComment: 不存在校验/DB事实源插入幂等(DIMC-01)/取消点赞/Redis镜像/回源
 *  - deleteComment: 不存在/权限校验/软删除/评论数递减
 *  - updateChildrenNum: 正数delta/负数delta
 *
 * 更新: 适配 BUG-P1-1~3 (评论数同步) + DIMC-01 (点赞事实源落库 bbs_comment_like，
 *       Lua toggle 脚本移除，幂等性由 DB 唯一键保证)
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
@SuppressWarnings("unchecked")
class CommentServiceUnitTest extends MybatisPlusTestBase {

    @Mock private CommentMapper commentMapper;
    @Mock private CommentLikeMapper commentLikeMapper;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;
    @Mock private SetOperations<String, String> setOperations;
    @Mock private ContentService contentService;
    @Mock private com.feige.service.mq.MessageProducer messageProducer;
    @Mock private com.feige.service.domain.content.service.ContentSecurityService contentSecurityService;
    @Mock private com.feige.service.domain.user.service.UserLevelService userLevelService;
    @Mock private com.feige.service.domain.social.service.ScoreRecordService scoreRecordService;
    @Mock private com.feige.service.domain.user.service.UserService userService;
    @Mock private com.feige.service.config.BusinessMetrics businessMetrics;

    private CommentServiceImpl commentService;

    @BeforeEach
    void setUp() {
        commentService = spy(new CommentServiceImpl(redisTemplate, contentService, messageProducer, contentSecurityService, userLevelService, scoreRecordService, userService, businessMetrics, commentLikeMapper));
        ReflectionTestUtils.setField(commentService, "baseMapper", commentMapper);
        // Mock contentService.update 返回 true（评论数同步操作）
        lenient().when(contentService.update(any(Wrapper.class))).thenReturn(true);
        // P0-4: 评论前置校验 — 默认返回正常可评论的帖子（state=0, noComment=0）
        lenient().when(contentService.getById(any(String.class))).thenReturn(new com.feige.service.domain.content.entity.Content());
        // DIMC-02: 帖子可见性校验走一次 IN 查询(listByIds) — 默认帖子为 NORMAL 可见
        lenient().when(contentService.listByIds(any())).thenReturn(java.util.List.of(new com.feige.service.domain.content.entity.Content()));
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOperations);
        lenient().when(commentMapper.selectList(any())).thenReturn(java.util.Collections.emptyList());
        // DIMC-01: 点赞展示态回源批量查询默认返回空（未点赞）
        lenient().when(commentLikeMapper.selectList(any())).thenReturn(java.util.Collections.emptyList());
        // P3: 内容安全检查默认通过 (使用 any() 匹配 null 参数)
        lenient().when(contentSecurityService.checkText(any(), any())).thenReturn(true);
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
        @DisplayName("正常发布: 生成ID+设置默认值+保存+评论数同步")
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
            // BUG-P1-1: 验证评论数同步 — contentService.update 被调用
            verify(contentService).update(any(Wrapper.class));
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

        @Test
        @DisplayName("BUG-P1-2: 子评论发布时同步更新主评论childrenNum")
        void subComment_updatesChildrenNum() {
            Comment comment = new Comment();
            comment.setContentId("content001");
            comment.setUserId("user001");
            comment.setCommentText("子评论");
            comment.setIsMain(0);
            comment.setReplyCommentId("parent_comment_001");

            when(commentMapper.insert(any(Comment.class))).thenReturn(1);

            commentService.publishComment(comment);

            // 验证 contentService.update 被调用（评论数+1）
            verify(contentService).update(any(Wrapper.class));
            // 验证 commentService.update 被调用（childrenNum+1）
            verify(commentService).update(any(Wrapper.class));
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

    // ==================== likeComment (DIMC-01: DB 事实源 bbs_comment_like) ====================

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
        @DisplayName("DIMC-01: 首次点赞 — 事实行INSERT成功 + upNum+1 + Redis镜像")
        void firstLike_success() {
            Comment comment = new Comment();
            comment.setCommentId("comment001");
            comment.setContentId("content001");
            comment.setUpNum(0);

            when(commentMapper.selectById("comment001")).thenReturn(comment);
            when(commentLikeMapper.insert(any(CommentLike.class))).thenReturn(1);
            doReturn(true).when(commentService).update(any(Wrapper.class));

            assertDoesNotThrow(() -> commentService.likeComment("comment001", "user001", true));

            verify(commentLikeMapper).insert(any(CommentLike.class));
            verify(commentService).update(any(Wrapper.class));
            verify(setOperations).add("feige:comment:like:comment001", "user001");
            verify(redisTemplate).expire(eq("feige:comment:like:comment001"), any(Duration.class));
        }

        @Test
        @DisplayName("DIMC-01: 重复点赞命中唯一约束 — 幂等返回, upNum 不虚增")
        void duplicateLike_idempotent_noCounterUpdate() {
            Comment comment = new Comment();
            comment.setCommentId("comment001");
            comment.setContentId("content001");
            comment.setUpNum(1);

            when(commentMapper.selectById("comment001")).thenReturn(comment);
            when(commentLikeMapper.insert(any(CommentLike.class)))
                    .thenThrow(new DuplicateKeyException("uk_comment_like_comment_user"));

            assertDoesNotThrow(() -> commentService.likeComment("comment001", "user001", true));

            verify(commentService, never()).update(any(Wrapper.class));
            // 镜像仍回填，纠正展示态
            verify(setOperations).add("feige:comment:like:comment001", "user001");
        }

        @Test
        @DisplayName("DIMC-01: 取消点赞 — 事实行DELETE成功 + upNum-1(GREATEST防负) + Redis移除")
        void unlike_success() {
            Comment comment = new Comment();
            comment.setCommentId("comment001");
            comment.setContentId("content001");
            comment.setUpNum(2);

            when(commentMapper.selectById("comment001")).thenReturn(comment);
            when(commentLikeMapper.delete(any(Wrapper.class))).thenReturn(1);
            doReturn(true).when(commentService).update(any(Wrapper.class));

            commentService.likeComment("comment001", "user001", false);

            verify(commentLikeMapper).delete(any(Wrapper.class));
            verify(commentService).update(any(Wrapper.class));
            verify(setOperations).remove("feige:comment:like:comment001", "user001");
        }

        @Test
        @DisplayName("DIMC-01: 取消未点赞 — DELETE影响0行, 不更新计数")
        void unlikeNotLiked_noDbUpdate() {
            Comment comment = new Comment();
            comment.setCommentId("comment001");
            comment.setContentId("content001");
            comment.setUpNum(0);

            when(commentMapper.selectById("comment001")).thenReturn(comment);
            when(commentLikeMapper.delete(any(Wrapper.class))).thenReturn(0);

            commentService.likeComment("comment001", "user001", false);

            verify(commentService, never()).update(any(Wrapper.class));
            verify(setOperations).remove("feige:comment:like:comment001", "user001");
        }

        @Test
        @DisplayName("DIMC-01: Redis不可用时点赞不受阻（加速层可丢失）")
        void likeWhenRedisDown_stillSucceeds() {
            Comment comment = new Comment();
            comment.setCommentId("comment001");
            comment.setContentId("content001");
            comment.setUpNum(0);

            when(commentMapper.selectById("comment001")).thenReturn(comment);
            when(commentLikeMapper.insert(any(CommentLike.class))).thenReturn(1);
            when(setOperations.add(anyString(), anyString())).thenThrow(new IllegalStateException("redis down"));
            doReturn(true).when(commentService).update(any(Wrapper.class));

            assertDoesNotThrow(() -> commentService.likeComment("comment001", "user001", true));
            verify(commentService).update(any(Wrapper.class));
        }

        @Test
        @DisplayName("DIMC-01: 事务回滚补偿 — 点赞镜像被撤销(SREM)")
        void likeRollback_compensatesRedis() {
            Comment comment = new Comment();
            comment.setCommentId("comment001");
            comment.setContentId("content001");
            comment.setUpNum(0);

            when(commentMapper.selectById("comment001")).thenReturn(comment);
            when(commentLikeMapper.insert(any(CommentLike.class))).thenReturn(1);
            doReturn(true).when(commentService).update(any(Wrapper.class));
            TransactionSynchronizationManager.initSynchronization();
            try {
                commentService.likeComment("comment001", "user001", true);

                List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
                assertFalse(syncs.isEmpty());
                syncs.get(0).afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
                verify(setOperations).remove("feige:comment:like:comment001", "user001");
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
            }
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
            comment.setContentId("content001");
            comment.setUserId("user002"); // 他人评论

            when(commentMapper.selectById("comment001")).thenReturn(comment);

            assertThrows(BusinessException.class,
                    () -> commentService.deleteComment("comment001", "user001"));
        }

        @Test
        @DisplayName("本人删除: 状态改为3(已删除) + BUG-P1-3 评论数递减")
        void ownerDelete_success() {
            Comment comment = new Comment();
            comment.setCommentId("comment001");
            comment.setContentId("content001");
            comment.setUserId("user001");
            comment.setContentId("content001");
            comment.setIsMain(1);

            when(commentMapper.selectById("comment001")).thenReturn(comment);
            doReturn(true).when(commentService).update(any(Wrapper.class));

            commentService.deleteComment("comment001", "user001");

            // 验证评论状态更新
            verify(commentService).update(any(Wrapper.class));
            // BUG-P1-3: 验证评论数递减 — contentService.update 被调用
            verify(contentService).update(any(Wrapper.class));
        }

        @Test
        @DisplayName("BUG-P1-2: 删除子评论时递减主评论childrenNum")
        void deleteSubComment_decrementsChildrenNum() {
            Comment comment = new Comment();
            comment.setCommentId("comment001");
            comment.setContentId("content001");
            comment.setUserId("user001");
            comment.setContentId("content001");
            comment.setIsMain(0);
            comment.setReplyCommentId("parent_comment_001");

            when(commentMapper.selectById("comment001")).thenReturn(comment);
            doReturn(true).when(commentService).update(any(Wrapper.class));

            commentService.deleteComment("comment001", "user001");

            // 验证 contentService.update 被调用（评论数-1）
            verify(contentService).update(any(Wrapper.class));
            // 验证 commentService.update 被调用至少2次（状态更新 + childrenNum递减）
            verify(commentService, atLeast(2)).update(any(Wrapper.class));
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

    @Test
    void publishCommentNotifiesPostOwnerAndMentionsUsers() {
        Comment comment = new Comment().setContentId("content-1").setUserId("author")
                .setCommentText("hello @TargetUser").setIsMain(1);
        when(commentMapper.insert(any(Comment.class))).thenReturn(1);
        when(contentService.getContentDetail("content-1"))
                .thenReturn(new Content().setContentId("content-1").setUserId("owner"));
        when(userService.getOne(any(Wrapper.class))).thenReturn(new User().setUserId("target").setNickName("TargetUser"));

        Comment result = commentService.publishComment(comment);

        assertNotNull(result.getCommentId());
        verify(messageProducer, atLeast(2)).sendNotification(any());
        verify(userService).getOne(any(Wrapper.class));
    }

    @Test
    void publishCommentReplyNotifiesReplyOwnerAndSecurityFailureRejects() {
        Comment reply = new Comment().setContentId("content-1").setUserId("author")
                .setCommentText("reply").setIsMain(0).setReplyCommentId("parent").setReplyUserId("parent-user");
        when(commentMapper.insert(any(Comment.class))).thenReturn(1);
        commentService.publishComment(reply);
        verify(messageProducer).sendNotification(argThat(msg -> "parent-user".equals(msg.getToUserId())));

        when(contentSecurityService.checkText(any(), eq("author"))).thenReturn(false);
        Comment blocked = new Comment().setContentId("content-2").setUserId("author").setCommentText("blocked");
        assertThrows(BusinessException.class, () -> commentService.publishComment(blocked));
        verify(commentMapper, times(1)).insert(any(Comment.class));
    }

    @Test
    void pageMainCommentsHotSortCachesCountAndToleratesCacheFailure() {
        Page<Comment> page = new Page<>(1, 10, 4);
        when(commentMapper.selectPage(any(), any(Wrapper.class))).thenReturn(page);
        assertSame(page, commentService.pageMainComments(1, 10, "content-1", "hot"));
        verify(redisTemplate.opsForValue()).set(eq("comment:count:content-1"), eq("4"), any(Duration.class));

        doThrow(new IllegalStateException("redis down")).when(redisTemplate).opsForValue();
        when(commentMapper.selectPage(any(), any(Wrapper.class))).thenReturn(new Page<>(2, 10, 4));
        assertNotNull(commentService.pageMainComments(2, 10, "content-1", "new"));
    }

    @Test
    void likeCommentNotifiesDifferentAuthorAndIgnoresNotificationFailure() {
        Comment comment = new Comment().setCommentId("comment-1").setContentId("content-1").setUserId("owner").setCommentText("text");
        when(commentMapper.selectById("comment-1")).thenReturn(comment);
        when(commentLikeMapper.insert(any(CommentLike.class))).thenReturn(1);
        doThrow(new IllegalStateException("mq down")).when(messageProducer).sendNotification(any());
        doReturn(true).when(commentService).update(any(Wrapper.class));

        assertDoesNotThrow(() -> commentService.likeComment("comment-1", "liker", true));
        verify(messageProducer).sendNotification(any());
        verify(commentService).update(any(Wrapper.class));
    }

    @Test
    void pageMainCommentsRedisMissFallsBackToDbAndBackfills() {
        // DIMC-01: Redis 加速层 miss（键过期/丢失）→ 批量回源 bbs_comment_like 并回填缓存
        Comment likedInDb = new Comment().setCommentId("cm1");
        Comment notLiked = new Comment().setCommentId("cm2");
        Page<Comment> page = new Page<>(1, 10);
        page.setRecords(java.util.List.of(likedInDb, notLiked));
        when(commentMapper.selectPage(any(), any(Wrapper.class))).thenReturn(page);
        when(setOperations.isMember("feige:comment:like:cm1", "u1")).thenReturn(false);
        when(setOperations.isMember("feige:comment:like:cm2", "u1")).thenReturn(false);
        CommentLike row = new CommentLike().setCommentId("cm1").setUserId("u1");
        when(commentLikeMapper.selectList(any(Wrapper.class))).thenReturn(List.of(row));

        Page<Comment> result = commentService.pageMainComments(1, 10, "content001", "new", "u1");

        assertEquals(Boolean.TRUE, result.getRecords().get(0).getLiked());
        assertEquals(Boolean.FALSE, result.getRecords().get(1).getLiked());
        // 回填加速层（键格式不变）
        verify(setOperations).add("feige:comment:like:cm1", "u1");
        verify(redisTemplate).expire(eq("feige:comment:like:cm1"), any(Duration.class));
    }

    @Test
    void pageMainCommentsRedisErrorStillFallsBackToDb() {
        // DIMC-01: Redis 完全不可用 — isMember 抛异常也应回源 DB，展示态不永久失真
        Comment likedInDb = new Comment().setCommentId("cm1");
        Page<Comment> page = new Page<>(1, 10);
        page.setRecords(java.util.List.of(likedInDb));
        when(commentMapper.selectPage(any(), any(Wrapper.class))).thenReturn(page);
        when(redisTemplate.opsForSet()).thenThrow(new IllegalStateException("redis down"));
        CommentLike row = new CommentLike().setCommentId("cm1").setUserId("u1");
        when(commentLikeMapper.selectList(any(Wrapper.class))).thenReturn(List.of(row));

        Page<Comment> result = commentService.pageMainComments(1, 10, "content001", "new", "u1");

        assertEquals(Boolean.TRUE, result.getRecords().get(0).getLiked());
    }
}
