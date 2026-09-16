package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.enums.ContentState;
import com.feige.common.exception.BusinessException;
import com.feige.service.config.BusinessMetrics;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.mapper.CommentMapper;
import com.feige.service.domain.content.service.CommentService;
import com.feige.service.domain.content.service.ContentSecurityService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.impl.CommentServiceImpl;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserLevelService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.mq.MessageProducer;
import com.feige.service.mq.NotificationMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * CommentService 覆盖补齐：评论发布校验/机审/通知/成长值、分页缓存、
 * 点赞 Lua 各结果、删除评论、@提及解析、updateChildrenNum
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class CommentServiceCoverageTest extends MybatisPlusTestBase {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ContentService contentService;
    @Mock private MessageProducer messageProducer;
    @Mock private ContentSecurityService contentSecurityService;
    @Mock private UserLevelService userLevelService;
    @Mock private ScoreRecordService scoreRecordService;
    @Mock private UserService userService;
    @Mock private BusinessMetrics businessMetrics;
    @Mock private CommentMapper commentMapper;
    @Mock private com.feige.service.domain.content.mapper.CommentLikeMapper commentLikeMapper;
    @Mock private org.springframework.data.redis.core.SetOperations<String, String> setOperations;

    private CommentServiceImpl service;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.reset(redisTemplate, contentService, messageProducer,
                contentSecurityService, userLevelService, scoreRecordService, userService, businessMetrics,
                commentLikeMapper);
        service = spy(new CommentServiceImpl(redisTemplate, contentService, messageProducer,
                contentSecurityService, userLevelService, scoreRecordService, userService, businessMetrics,
                commentLikeMapper));
        ReflectionTestUtils.setField(service, "baseMapper", commentMapper);
        doReturn(true).when(service).save(any(Comment.class));
        doReturn(true).when(service).update(any(Wrapper.class));
        // DIMC-02: 帖子可见性校验走一次 IN 查询(listByIds) — 默认帖子为 NORMAL 可见
        lenient().when(contentService.listByIds(any())).thenReturn(List.of(new Content()));
        lenient().when(contentSecurityService.checkText(anyString(), anyString())).thenReturn(true);
        // DIMC-01: Redis 加速层镜像与回源
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOperations);
        lenient().when(commentLikeMapper.selectList(any())).thenReturn(java.util.Collections.emptyList());
    }

    private Content post(String contentId, String authorId) {
        Content c = new Content();
        c.setContentId(contentId);
        c.setUserId(authorId);
        c.setContentState(ContentState.NORMAL.getCode());
        c.setNoComment(0);
        return c;
    }

    private Comment mainComment(String contentId, String userId, String text) {
        Comment c = new Comment();
        c.setContentId(contentId);
        c.setUserId(userId);
        c.setCommentText(text);
        c.setIsMain(1);
        return c;
    }

    @Test
    @DisplayName("publishComment 主评论发布成功并触发通知/成长值/积分")
    void publishComment_mainSuccess() {
        when(contentService.getById("c1")).thenReturn(post("c1", "author1"));
        when(contentService.getContentDetail("c1")).thenReturn(post("c1", "author1"));

        Comment result = service.publishComment(mainComment("c1", "u1", "不错"));
        assertNotNull(result.getCommentId());
        assertEquals(0, result.getCommentState());
        verify(businessMetrics).incrementCommentPublished();
        verify(messageProducer).sendNotification(argThat(m ->
                m.getToUserId().equals("author1") && m.getType() == NotificationMessage.NotificationType.COMMENT));
        verify(userLevelService).addGrowth("u1", 2, "comment", 1);
        verify(scoreRecordService).addScore(eq("u1"), eq(2), anyString(), eq(5));
    }

    @Test
    @DisplayName("publishComment 校验分支：帖子ID/用户ID/帖子不存在/关闭评论")
    void publishComment_validationBranches() {
        assertThrows(BusinessException.class, () -> service.publishComment(mainComment("", "u1", "x")));
        assertThrows(BusinessException.class, () -> service.publishComment(mainComment("c1", "", "x")));
        when(contentService.getById("c1")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.publishComment(mainComment("c1", "u1", "x")));
        Content closed = post("c2", "a");
        closed.setNoComment(1);
        when(contentService.getById("c2")).thenReturn(closed);
        assertThrows(BusinessException.class, () -> service.publishComment(mainComment("c2", "u1", "x")));
    }

    @Test
    @DisplayName("publishComment 机审不通过应拒绝")
    void publishComment_securityRejects() {
        when(contentService.getById("c1")).thenReturn(post("c1", "a"));
        when(contentSecurityService.checkText(anyString(), anyString())).thenReturn(false);
        assertThrows(BusinessException.class, () -> service.publishComment(mainComment("c1", "u1", "违规内容")));
    }

    @Test
    @DisplayName("publishComment 子评论应通知被回复者并递增主评论")
    void publishComment_childNotifiesReplied() {
        when(contentService.getById("c1")).thenReturn(post("c1", "author1"));
        Comment child = mainComment("c1", "u2", "回复");
        child.setIsMain(0);
        child.setReplyCommentId("main1");
        child.setReplyUserId("u1");

        service.publishComment(child);
        verify(messageProducer).sendNotification(argThat(m -> m.getToUserId().equals("u1")));
        verify(service).updateChildrenNum("main1", 1);
    }

    @Test
    @DisplayName("publishComment 通知异常应隔离")
    void publishComment_notificationFailureIsolated() {
        when(contentService.getById("c1")).thenReturn(post("c1", "author1"));
        doThrow(new RuntimeException("mq down")).when(messageProducer).sendNotification(any(NotificationMessage.class));

        assertDoesNotThrow(() -> service.publishComment(mainComment("c1", "u1", "内容")));
    }

    @Test
    @DisplayName("publishComment @提及应通知被提及用户")
    void publishComment_mentionNotified() {
        when(contentService.getById("c1")).thenReturn(post("c1", "author1"));
        when(contentService.getContentDetail("c1")).thenReturn(null);
        User mentioned = new User();
        mentioned.setUserId("u99");
        when(userService.getOne(any(Wrapper.class))).thenReturn(mentioned);

        service.publishComment(mainComment("c1", "u1", "看看 @小明 的作业"));
        verify(messageProducer).sendNotification(argThat(m ->
                m.getToUserId().equals("u99") && m.getType() == NotificationMessage.NotificationType.MENTION));
    }

    @Test
    @DisplayName("publishComment 提及自己不应通知")
    void publishComment_selfMentionSkipped() {
        when(contentService.getById("c1")).thenReturn(post("c1", "author1"));
        when(contentService.getContentDetail("c1")).thenReturn(null);
        User self = new User();
        self.setUserId("u1");
        when(userService.getOne(any(Wrapper.class))).thenReturn(self);

        service.publishComment(mainComment("c1", "u1", "看 @自己 就行"));
        verify(messageProducer, never()).sendNotification(argThat(m ->
                m.getType() == NotificationMessage.NotificationType.MENTION));
    }

    @Test
    @DisplayName("pageMainComments 热评排序与首页计数缓存")
    void pageMainComments_hotSortAndCache() {
        Page<Comment> page = new Page<>(1, 10);
        page.setTotal(5);
        doReturn(page).when(service).page(any(Page.class), any(Wrapper.class));
        assertEquals(5, service.pageMainComments(1, 10, "c1", "hot").getTotal());
        verify(redisTemplate).opsForValue();
        doReturn(new Page<Comment>(2, 10)).when(service).page(any(Page.class), any(Wrapper.class));
        assertEquals(0, service.pageMainComments(2, 10, "c1", "new").getTotal());
    }

    @Test
    @DisplayName("getChildComments 应查询子评论")
    void getChildComments_success() {
        doReturn(List.of(new Comment())).when(service).list(any(Wrapper.class));
        assertEquals(1, service.getChildComments("main1").size());
    }

    @Test
    @DisplayName("likeComment 点赞成功应更新计数并通知作者")
    void likeComment_likeSuccess() {
        Comment c = new Comment();
        c.setCommentId("cm1");
        c.setContentId("c1");
        c.setUserId("authorX");
        doReturn(c).when(service).getById("cm1");
        when(commentLikeMapper.insert(any(com.feige.service.domain.content.entity.CommentLike.class))).thenReturn(1);

        service.likeComment("cm1", "u1", true);
        verify(businessMetrics).incrementCommentLiked();
        verify(commentLikeMapper).insert(any(com.feige.service.domain.content.entity.CommentLike.class));
        verify(redisTemplate).expire(anyString(), any());
        verify(service).update(any(Wrapper.class));
        verify(messageProducer).sendNotification(argThat(m ->
                m.getToUserId().equals("authorX") && m.getType() == NotificationMessage.NotificationType.LIKE));
    }

    @Test
    @DisplayName("likeComment 取消点赞走 GREATEST 防负")
    void likeComment_unlikeSuccess() {
        doReturn(new Comment().setContentId("c1")).when(service).getById("cm1");
        when(commentLikeMapper.delete(any(Wrapper.class))).thenReturn(1);
        service.likeComment("cm1", "u1", false);
        verify(service).update(any(Wrapper.class));
    }

    @Test
    @DisplayName("likeComment 幂等分支: 重复点赞撞唯一约束/取消未点赞均不改计数")
    void likeComment_noopBranches() {
        doReturn(new Comment().setContentId("c1")).when(service).getById("cm1");
        when(commentLikeMapper.insert(any(com.feige.service.domain.content.entity.CommentLike.class)))
                .thenThrow(new org.springframework.dao.DuplicateKeyException("dup"));
        assertDoesNotThrow(() -> service.likeComment("cm1", "u1", true));
        verify(service, never()).update(any(Wrapper.class));

        when(commentLikeMapper.delete(any(Wrapper.class))).thenReturn(0);
        assertDoesNotThrow(() -> service.likeComment("cm1", "u1", false));
        verify(service, never()).update(any(Wrapper.class));
    }

    @Test
    @DisplayName("likeComment 自己点赞不通知")
    void likeComment_selfLikeNoNotify() {
        Comment c = new Comment();
        c.setContentId("c1");
        c.setUserId("u1");
        doReturn(c).when(service).getById("cm1");
        when(commentLikeMapper.insert(any(com.feige.service.domain.content.entity.CommentLike.class))).thenReturn(1);
        service.likeComment("cm1", "u1", true);
        verify(messageProducer, never()).sendNotification(any(NotificationMessage.class));
    }

    @Test
    @DisplayName("likeComment 评论不存在应抛异常")
    void likeComment_notFound() {
        doReturn(null).when(service).getById("cm1");
        assertThrows(BusinessException.class, () -> service.likeComment("cm1", "u1", true));
    }

    @Test
    @DisplayName("deleteComment 权限校验与计数递减")
    void deleteComment_permissionsAndDecrement() {
        Comment c = new Comment();
        c.setCommentId("cm1");
        c.setContentId("c1");
        c.setUserId("u1");
        c.setIsMain(1);
        doReturn(c).when(service).getById("cm1");

        assertDoesNotThrow(() -> service.deleteComment("cm1", "u1"));
        verify(service).update(any(Wrapper.class));
        verify(contentService).update(any(Wrapper.class));

        doReturn(c).when(service).getById("cm1");
        assertThrows(BusinessException.class, () -> service.deleteComment("cm1", "other"));
        doReturn(null).when(service).getById("cm1");
        assertThrows(BusinessException.class, () -> service.deleteComment("cm1", "u1"));
    }

    @Test
    @DisplayName("updateChildrenNum 正负 delta 分支")
    void updateChildrenNum_bothDeltas() {
        service.updateChildrenNum("cm1", 2);
        service.updateChildrenNum("cm1", -1);
        verify(service, times(2)).update(any(Wrapper.class));
    }
}
