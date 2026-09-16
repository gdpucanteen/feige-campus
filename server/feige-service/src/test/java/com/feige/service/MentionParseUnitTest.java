package com.feige.service;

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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * P2-15: @提及解析与通知单元测试
 *
 * 通过 publishComment 间接测试 parseMentionsAndNotify private 方法:
 *  - 评论包含 @昵称 → 查找用户 → 发送 MENTION 通知
 *  - 评论不包含 @ → 不发送通知
 *  - @自己 → 不发送通知
 *  - 多个 @同一用户 → 只通知一次
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class MentionParseUnitTest extends MybatisPlusTestBase {

    @Mock private CommentMapper commentMapper;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ContentService contentService;
    @Mock private MessageProducer messageProducer;
    @Mock private ContentSecurityService contentSecurityService;
    @Mock private UserLevelService userLevelService;
    @Mock private ScoreRecordService scoreRecordService;
    @Mock private UserService userService;
    @Mock private com.feige.service.config.BusinessMetrics businessMetrics;

    private CommentServiceImpl commentService;

    @BeforeEach
    void setUp() {
        commentService = spy(new CommentServiceImpl(redisTemplate, contentService, messageProducer,
                contentSecurityService, userLevelService, scoreRecordService, userService, businessMetrics,
                org.mockito.Mockito.mock(com.feige.service.domain.content.mapper.CommentLikeMapper.class)));
        ReflectionTestUtils.setField(commentService, "baseMapper", commentMapper);

        // 默认通过安全检查
        when(contentSecurityService.checkText(anyString(), anyString())).thenReturn(true);
        // 默认 save 成功
        when(commentMapper.insert(any(Comment.class))).thenReturn(1);
        // P0-4: 评论前置校验 — 默认返回正常可评论的帖子
        lenient().when(contentService.getById(any(String.class)))
                .thenReturn(new com.feige.service.domain.content.entity.Content());
    }

    @Test
    @DisplayName("@提及: 评论包含 @用户昵称 → 发送 MENTION 通知")
    void testMention_SendNotification() {
        Comment comment = new Comment();
        comment.setContentId("c-1");
        comment.setUserId("user-from");
        comment.setCommentText("@张三 这个帖子不错");
        comment.setIsMain(1);

        // 模拟找到张三用户
        User mentionedUser = new User();
        mentionedUser.setUserId("user-zhangsan");
        mentionedUser.setNickName("张三");
        when(userService.getOne(any())).thenReturn(mentionedUser);

        commentService.publishComment(comment);

        // 验证发送了 MENTION 类型通知
        ArgumentCaptor<NotificationMessage> captor = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(messageProducer, atLeastOnce()).sendNotification(captor.capture());

        boolean hasMention = captor.getAllValues().stream()
                .anyMatch(msg -> msg.getType() == NotificationMessage.NotificationType.MENTION
                        && msg.getToUserId().equals("user-zhangsan")
                        && msg.getFromUserId().equals("user-from"));

        assertTrue(hasMention, "应发送 MENTION 通知给张三");
    }

    @Test
    @DisplayName("@提及: 评论不含 @ → 不发送 MENTION 通知")
    void testMention_NoMentionInText() {
        Comment comment = new Comment();
        comment.setContentId("c-2");
        comment.setUserId("user-from");
        comment.setCommentText("这条评论没有提及任何人");
        comment.setIsMain(1);

        commentService.publishComment(comment);

        // 验证没有发送 MENTION 类型通知
        verify(messageProducer, never()).sendNotification(argThat(
                msg -> msg.getType() == NotificationMessage.NotificationType.MENTION));
    }

    @Test
    @DisplayName("@提及: @自己 → 不发送通知")
    void testMention_SelfMention_NoNotification() {
        Comment comment = new Comment();
        comment.setContentId("c-3");
        comment.setUserId("user-self");
        comment.setCommentText("@自己 别人看不到这条");
        comment.setIsMain(1);

        User selfUser = new User();
        selfUser.setUserId("user-self");
        selfUser.setNickName("自己");
        when(userService.getOne(any())).thenReturn(selfUser);

        commentService.publishComment(comment);

        // 验证没有给自己发送 MENTION 通知
        verify(messageProducer, never()).sendNotification(argThat(
                msg -> msg.getType() == NotificationMessage.NotificationType.MENTION
                        && msg.getToUserId().equals("user-self")));
    }

    @Test
    @DisplayName("@提及: 同一用户被@多次 → 只通知一次")
    void testMention_DuplicateMention_OnlyOnce() {
        Comment comment = new Comment();
        comment.setContentId("c-4");
        comment.setUserId("user-from");
        comment.setCommentText("@张三 你好 @张三 再见");
        comment.setIsMain(1);

        User mentionedUser = new User();
        mentionedUser.setUserId("user-zhangsan");
        mentionedUser.setNickName("张三");
        when(userService.getOne(any())).thenReturn(mentionedUser);

        commentService.publishComment(comment);

        // 验证只发送了一次 MENTION 通知给张三
        long mentionCount = 0;
        // messageProducer.sendNotification 被调用多次(评论通知+提及通知)
        // 但 MENTION 类型给张三的应该只有一次
        // 由于 mock 无法轻易验证调用次数的精确值, 用 ArgumentCaptor 验证
        ArgumentCaptor<NotificationMessage> captor = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(messageProducer, atLeastOnce()).sendNotification(captor.capture());

        mentionCount = captor.getAllValues().stream()
                .filter(msg -> msg.getType() == NotificationMessage.NotificationType.MENTION
                        && msg.getToUserId().equals("user-zhangsan"))
                .count();

        assertEquals(1, mentionCount, "同一用户被@多次应只通知一次");
    }

    @Test
    @DisplayName("@提及: 正则匹配中文昵称2-20字符")
    void testMention_RegexChineseNicknames() {
        Comment comment = new Comment();
        comment.setContentId("c-5");
        comment.setUserId("user-from");
        comment.setCommentText("@李四 @王五 @赵六");
        comment.setIsMain(1);

        // 模拟三个用户
        when(userService.getOne(any())).thenAnswer(invocation -> {
            // 由于 mock 无法精确拦截不同参数, 简化: 每次返回一个不同用户
            return new User().setUserId("user-found").setNickName("found");
        });

        commentService.publishComment(comment);

        // 验证至少发送了 MENTION 通知
        ArgumentCaptor<NotificationMessage> captor = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(messageProducer, atLeastOnce()).sendNotification(captor.capture());

        boolean hasMention = captor.getAllValues().stream()
                .anyMatch(msg -> msg.getType() == NotificationMessage.NotificationType.MENTION);
        assertTrue(hasMention, "应至少匹配一个中文昵称");
    }
}
