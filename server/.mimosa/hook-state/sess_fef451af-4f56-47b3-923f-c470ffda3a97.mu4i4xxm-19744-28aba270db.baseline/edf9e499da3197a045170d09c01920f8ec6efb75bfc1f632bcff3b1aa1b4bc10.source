package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.enums.ContentState;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.config.BusinessMetrics;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.entity.CommentLike;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.mapper.CommentLikeMapper;
import com.feige.service.domain.content.mapper.CommentMapper;
import com.feige.service.domain.content.service.ContentSecurityService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.impl.CommentServiceImpl;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.domain.user.service.UserLevelService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.mq.MessageProducer;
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
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * DIMC-02 修复（dim-consistency B-1 孤儿评论可见性）单元测试：
 * 帖子删除/下架后评论区整体不可见 —
 *  - pageMainComments: 非正常帖返回空页，不查评论表/不写计数缓存
 *  - getChildComments: 非正常帖返回空列表，不查子评论
 *  - likeComment:      非正常帖抛 FORBIDDEN("帖子已删除或已下架")，不执行 Lua/不更新计数/不进指标
 *
 * 帖子状态经一次 IN 批量查询（listByIds）校验，无联表无 N+1；
 * 三场景覆盖：正常(contentState=0) / 删帖(帖子查无) / 下架(contentState=3)。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class CommentContentStateVisibilityTest extends MybatisPlusTestBase {

    private static final String CONTENT_ID = "c1";
    private static final String MAIN_COMMENT_ID = "main1";

    @Mock private CommentMapper commentMapper;
    @Mock private CommentLikeMapper commentLikeMapper;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ContentService contentService;
    @Mock private MessageProducer messageProducer;
    @Mock private ContentSecurityService contentSecurityService;
    @Mock private UserLevelService userLevelService;
    @Mock private ScoreRecordService scoreRecordService;
    @Mock private UserService userService;
    @Mock private BusinessMetrics businessMetrics;

    private CommentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new CommentServiceImpl(redisTemplate, contentService, messageProducer,
                contentSecurityService, userLevelService, scoreRecordService, userService,
                businessMetrics, commentLikeMapper));
        ReflectionTestUtils.setField(service, "baseMapper", commentMapper);
        doReturn(true).when(service).update(any(Wrapper.class));
    }

    private Content postWithState(int contentState) {
        Content post = new Content();
        post.setContentId(CONTENT_ID);
        post.setContentState(contentState);
        return post;
    }

    /** 主评论定位到 c1 帖子（getChildComments/likeComment 的前置数据） */
    private void stubMainComment(String contentId) {
        Comment parent = new Comment();
        parent.setCommentId(MAIN_COMMENT_ID);
        parent.setContentId(contentId);
        doReturn(parent).when(service).getById(MAIN_COMMENT_ID);
    }

    // ==================== 场景一: 正常帖子(contentState=NORMAL) ====================

    @Nested
    @DisplayName("正常帖子: 评论区行为不受影响")
    class NormalPostTests {

        @Test
        @DisplayName("pageMainComments: 正常分页返回")
        void pageMainComments_visible() {
            when(contentService.listByIds(any())).thenReturn(List.of(postWithState(ContentState.NORMAL.getCode())));
            Page<Comment> page = new Page<>(1, 10, 1);
            page.setRecords(List.of(new Comment()));
            doReturn(page).when(service).page(any(Page.class), any(Wrapper.class));

            assertSame(page, service.pageMainComments(1, 10, CONTENT_ID));
            // 帖子可见 → 评论分页查询确实发生（page 已在 spy 上打桩，验证 spy 交互）
            verify(service).page(any(Page.class), any(Wrapper.class));
        }

        @Test
        @DisplayName("getChildComments: 正常返回子评论")
        void childComments_visible() {
            stubMainComment(CONTENT_ID);
            when(contentService.listByIds(any())).thenReturn(List.of(postWithState(ContentState.NORMAL.getCode())));
            doReturn(List.of(new Comment())).when(service).list(any(Wrapper.class));

            assertEquals(1, service.getChildComments(MAIN_COMMENT_ID).size());
            verify(service).list(any(Wrapper.class));
        }

        @Test
        @DisplayName("likeComment: 点赞成功（DB 事实行 + 计数更新 + 指标）")
        void likeComment_visible() {
            stubMainComment(CONTENT_ID);
            when(contentService.listByIds(any())).thenReturn(List.of(postWithState(ContentState.NORMAL.getCode())));
            // DIMC-01 后点赞事实源为 bbs_comment_like，insert 成功即计数
            when(commentLikeMapper.insert(any(CommentLike.class))).thenReturn(1);

            assertDoesNotThrow(() -> service.likeComment(MAIN_COMMENT_ID, "u1", true));

            verify(commentLikeMapper).insert(any(CommentLike.class));
            verify(service).update(any(Wrapper.class));
            verify(businessMetrics).incrementCommentLiked();
        }
    }

    // ==================== 场景二: 删帖（帖子查无） ====================

    @Nested
    @DisplayName("删帖(帖子查无): 评论区整体不可见")
    class DeletedPostTests {

        @Test
        @DisplayName("pageMainComments: 返回空页且不查评论表、不写计数缓存")
        void pageMainComments_empty() {
            when(contentService.listByIds(any())).thenReturn(Collections.emptyList());

            Page<Comment> result = service.pageMainComments(1, 10, CONTENT_ID);

            assertEquals(0, result.getTotal());
            assertTrue(result.getRecords().isEmpty());
            verify(commentMapper, never()).selectPage(any(), any());
            verify(redisTemplate, never()).opsForValue();
        }

        @Test
        @DisplayName("getChildComments: 返回空列表且不查子评论")
        void childComments_empty() {
            stubMainComment(CONTENT_ID);
            when(contentService.listByIds(any())).thenReturn(Collections.emptyList());

            List<Comment> result = service.getChildComments(MAIN_COMMENT_ID);

            assertTrue(result.isEmpty());
            verify(commentMapper, never()).selectList(any(Wrapper.class));
        }

        @Test
        @DisplayName("likeComment: 抛 FORBIDDEN('帖子已删除或已下架')，不执行 Lua/不更新计数/不进指标")
        void likeComment_forbidden() {
            stubMainComment(CONTENT_ID);
            when(contentService.listByIds(any())).thenReturn(Collections.emptyList());

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.likeComment(MAIN_COMMENT_ID, "u1", true));

            assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
            assertEquals("帖子已删除或已下架", ex.getMessage());
            verify(commentLikeMapper, never()).insert(any(CommentLike.class));
            verify(service, never()).update(any(Wrapper.class));
            verify(businessMetrics, never()).incrementCommentLiked();
        }
    }

    // ==================== 场景三: 下架(contentState=TAKEN_DOWN=3) ====================

    @Nested
    @DisplayName("下架帖(contentState=3): 评论区整体不可见")
    class TakenDownPostTests {

        @Test
        @DisplayName("pageMainComments: 返回空页且不查评论表")
        void pageMainComments_empty() {
            when(contentService.listByIds(any())).thenReturn(List.of(postWithState(ContentState.TAKEN_DOWN.getCode())));

            Page<Comment> result = service.pageMainComments(1, 10, CONTENT_ID, "hot");

            assertEquals(0, result.getTotal());
            assertTrue(result.getRecords().isEmpty());
            verify(commentMapper, never()).selectPage(any(), any());
        }

        @Test
        @DisplayName("getChildComments: 返回空列表且不查子评论")
        void childComments_empty() {
            stubMainComment(CONTENT_ID);
            when(contentService.listByIds(any())).thenReturn(List.of(postWithState(ContentState.TAKEN_DOWN.getCode())));

            List<Comment> result = service.getChildComments(MAIN_COMMENT_ID);

            assertTrue(result.isEmpty());
            verify(commentMapper, never()).selectList(any(Wrapper.class));
        }

        @Test
        @DisplayName("likeComment: 抛 FORBIDDEN")
        void likeComment_forbidden() {
            stubMainComment(CONTENT_ID);
            when(contentService.listByIds(any())).thenReturn(List.of(postWithState(ContentState.TAKEN_DOWN.getCode())));

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.likeComment(MAIN_COMMENT_ID, "u1", true));

            assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
            verify(commentLikeMapper, never()).insert(any(CommentLike.class));
            verify(service, never()).update(any(Wrapper.class));
        }
    }

    @Test
    @DisplayName("fail-closed: 评论 contentId 为空(脏数据)同样不可点赞")
    void blankContentId_failClosed() {
        doReturn(new Comment().setCommentId("dirty")).when(service).getById("dirty");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.likeComment("dirty", "u1", true));

        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
        verify(contentService, never()).listByIds(any());
    }
}
