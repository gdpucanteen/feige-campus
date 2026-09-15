package com.feige.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.enums.ContentState;
import com.feige.common.exception.BusinessException;
import com.feige.service.config.BusinessMetrics;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.mapper.CommentMapper;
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
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.SetOperations;

import java.time.Duration;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * CommentServiceImpl：publishComment 全分支(含 @提及/通知/成长值)、likeComment Lua、分页
 */
class CommentServiceCoverage2Test extends MybatisPlusTestBase {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ContentService contentService;
    @Mock private MessageProducer messageProducer;
    @Mock private ContentSecurityService contentSecurityService;
    @Mock private UserLevelService userLevelService;
    @Mock private ScoreRecordService scoreRecordService;
    @Mock private UserService userService;
    @Mock private BusinessMetrics businessMetrics;
    @Mock private ValueOperations<String, String> valueOps;
    @Mock private SetOperations<String, String> setOps;

    private CommentServiceImpl service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = spy(new CommentServiceImpl(redisTemplate, contentService, messageProducer,
                contentSecurityService, userLevelService, scoreRecordService, userService, businessMetrics));
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOps);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOps);
        doReturn(true).when(service).save(any(Comment.class));
    }

    private Content normalPost(String contentId, String ownerId) {
        return new Content().setContentId(contentId).setContentState(ContentState.NORMAL.getCode())
                .setNoComment(0).setUserId(ownerId);
    }

    @Test
    void pageMainComments_populatesViewerLikeState() {
        Comment liked = new Comment().setCommentId("cm1");
        Comment notLiked = new Comment().setCommentId("cm2");
        Page<Comment> page = new Page<>(1, 20);
        page.setRecords(java.util.List.of(liked, notLiked));
        doReturn(page).when(service).page(any(Page.class), any());
        when(setOps.isMember("feige:comment:like:cm1", "u1")).thenReturn(true);
        when(setOps.isMember("feige:comment:like:cm2", "u1")).thenReturn(false);

        Page<Comment> result = service.pageMainComments(1, 20, "post", "new", "u1");

        assertEquals(Boolean.TRUE, result.getRecords().get(0).getLiked());
        assertEquals(Boolean.FALSE, result.getRecords().get(1).getLiked());
    }

    @Test
    void publishComment_validation() {
        assertThrows(BusinessException.class, () -> service.publishComment(new Comment().setContentId("").setUserId("u1")));
        assertThrows(BusinessException.class, () -> service.publishComment(new Comment().setContentId("c1").setUserId("")));
        // 帖子不存在或状态异常
        when(contentService.getById("c1")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.publishComment(new Comment().setContentId("c1").setUserId("u1")));
        Content deleted = normalPost("c1", "owner").setContentState(ContentState.TAKEN_DOWN.getCode());
        when(contentService.getById("c1")).thenReturn(deleted);
        assertThrows(BusinessException.class, () -> service.publishComment(new Comment().setContentId("c1").setUserId("u1")));
        // 关闭评论
        Content closed = normalPost("c1", "owner").setNoComment(1);
        when(contentService.getById("c1")).thenReturn(closed);
        assertThrows(BusinessException.class, () -> service.publishComment(new Comment().setContentId("c1").setUserId("u1")));
        // 内容审核不通过
        when(contentService.getById("c1")).thenReturn(normalPost("c1", "owner"));
        when(contentSecurityService.checkText("bad words", "u1")).thenReturn(false);
        assertThrows(BusinessException.class, () -> service.publishComment(
                new Comment().setContentId("c1").setUserId("u1").setCommentText("bad words")));
    }

    @Test
    void publishComment_success_notifyAndGrowth() {
        when(contentService.getById("c1")).thenReturn(normalPost("c1", "owner"));
        when(contentSecurityService.checkText("hello @小明", "u1")).thenReturn(true);
        Comment comment = new Comment().setContentId("c1").setUserId("u1").setCommentText("hello @小明")
                .setIsMain(1).setReplyCommentId(null);
        service.publishComment(comment);
        verify(service).save(comment);
        verify(businessMetrics).incrementCommentPublished();
        verify(contentService).update(any());
        verify(userLevelService).addGrowth("u1", 2, "comment", 1);
        verify(scoreRecordService).addScore("u1", 2, comment.getCommentId(), 5);
        // @提及用户 → 通知
        when(userService.getOne(any())).thenReturn(new User().setUserId("u2").setNickName("xiaoming"));
        service.publishComment(new Comment().setContentId("c1").setUserId("u1").setCommentText("hello @小明")
                .setIsMain(1));
        verify(messageProducer).sendNotification(argThat((org.mockito.ArgumentMatcher<NotificationMessage>) m ->
                m.getType() == NotificationMessage.NotificationType.MENTION && "u2".equals(m.getToUserId())));
    }

    @Test
    void publishComment_subComment_replyNotify_andMentionSkip() {
        when(contentService.getById("c1")).thenReturn(normalPost("c1", "owner"));
        when(contentSecurityService.checkText(anyString(), anyString())).thenReturn(true);
        // 子评论 → 通知被回复者
        Comment sub = new Comment().setContentId("c1").setUserId("u1").setCommentText("reply")
                .setIsMain(0).setReplyCommentId("rc1").setReplyUserId("u2");
        doNothing().when(service).updateChildrenNum("rc1", 1);
        service.publishComment(sub);
        verify(messageProducer).sendNotification(argThat((org.mockito.ArgumentMatcher<NotificationMessage>) m ->
                m.getType() == NotificationMessage.NotificationType.COMMENT && "u2".equals(m.getToUserId())));
        // 提及自己 → 不通知
        when(userService.getOne(any())).thenReturn(new User().setUserId("u1").setNickName("self"));
        service.publishComment(new Comment().setContentId("c1").setUserId("u1").setCommentText("@自己")
                .setIsMain(1));
        // 重复提及只通知一次
        when(userService.getOne(any())).thenReturn(new User().setUserId("u2").setNickName("xiaoming"));
        service.publishComment(new Comment().setContentId("c1").setUserId("u1").setCommentText("@小明 @小明")
                .setIsMain(1));
        // 提及查询异常被吞
        doThrow(new RuntimeException("db")).when(userService).getOne(any());
        service.publishComment(new Comment().setContentId("c1").setUserId("u1").setCommentText("@小明")
                .setIsMain(1));
        // 成长值/积分异常被吞
        doThrow(new RuntimeException("growth")).when(userLevelService).addGrowth(anyString(), anyInt(), anyString(), anyInt());
        service.publishComment(new Comment().setContentId("c1").setUserId("u1").setCommentText("x")
                .setIsMain(1));
    }

    @Test
    void pageMainComments_andChild() {
        Page<Comment> page = new Page<>(1, 10, 5);
        page.setRecords(Collections.singletonList(new Comment()));
        doReturn(page).when(service).page(any(Page.class), any());
        assertSame(page, service.pageMainComments(1, 10, "c1"));
        assertSame(page, service.pageMainComments(1, 10, "c1", "hot"));
        assertSame(page, service.pageMainComments(2, 10, "c1", "new"));
        verify(valueOps, times(2)).set(eq("comment:count:c1"), anyString(), any(Duration.class));
        doReturn(Collections.singletonList(new Comment())).when(service)
                .list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        // getChildComments reads the parent to apply anonymous-post masking.
        // Keep this pure unit test isolated from MyBatis-Plus' real mapper.
        doReturn(new Comment().setCommentId("rc1").setContentId("c1")).when(service).getById("rc1");
        assertEquals(1, service.getChildComments("rc1").size());
    }

    @Test
    void likeComment_branches() {
        Comment c = new Comment().setCommentId("c1").setUserId("u1").setCommentText("t");
        doReturn(c).when(service).getById("c1");
        when(redisTemplate.execute(any(), anyList(), any(), any())).thenReturn(null);
        service.likeComment("c1", "u2", true);
        // result=1 → 新增点赞
        when(redisTemplate.execute(any(), anyList(), any(), any())).thenReturn(1L);
        doReturn(true).when(service).update(any());
        service.likeComment("c1", "u2", true);
        verify(messageProducer).sendNotification(argThat((org.mockito.ArgumentMatcher<NotificationMessage>) m ->
                m.getType() == NotificationMessage.NotificationType.LIKE));
        // 自己赞自己 → 不通知
        service.likeComment("c1", "u1", true);
        // result=0 → 取消点赞
        when(redisTemplate.execute(any(), anyList(), any(), any())).thenReturn(0L);
        service.likeComment("c1", "u2", false);
        // result=2 → 无变化
        when(redisTemplate.execute(any(), anyList(), any(), any())).thenReturn(2L);
        service.likeComment("c1", "u2", false);
        // 评论不存在
        doReturn(null).when(service).getById("missing");
        assertThrows(BusinessException.class, () -> service.likeComment("missing", "u1", true));
    }
}
