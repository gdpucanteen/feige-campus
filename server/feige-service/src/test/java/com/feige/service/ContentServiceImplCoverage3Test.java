package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.feige.service.config.BusinessMetrics;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.mapper.LikeRecordMapper;
import com.feige.service.domain.content.service.AdmireService;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.content.service.ContentSecurityService;
import com.feige.service.domain.content.service.TopicService;
import com.feige.service.domain.content.service.impl.ContentServiceImpl;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.FocusService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.mq.MessageProducer;
import com.feige.service.mq.NotificationMessage;
import com.feige.common.event.DomainEventPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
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

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * ContentServiceImpl 覆盖补充测试(第三批)
 *
 * 与既有 ContentService 系列测试互补, 不重复:
 * 覆盖: 正文@提及解析与去重通知(P0-4)/@提及异常容忍/搜索结果可见性过滤(P0-4/BUG-P2-4)
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class ContentServiceImplCoverage3Test extends MybatisPlusTestBase {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private BlockRecordService blockRecordService;
    @Mock private DomainEventPublisher eventPublisher;
    @Mock private EsSearchService esSearchService;
    @Mock private LikeRecordMapper likeRecordMapper;
    @Mock private MessageProducer messageProducer;
    @Mock private ContentSecurityService contentSecurityService;
    @Mock private FocusService focusService;
    @Mock private AdmireService admireService;
    @Mock private TopicService topicService;
    @Mock private UserService userService;
    @Mock private BusinessMetrics businessMetrics;

    private ContentServiceImpl svc;
    private ContentServiceImpl spySvc;

    @BeforeEach
    void setUp() {
        svc = new ContentServiceImpl(redisTemplate, blockRecordService, eventPublisher,
                esSearchService, likeRecordMapper, new ObjectMapper(), messageProducer,
                contentSecurityService, focusService, admireService, topicService,
                userService, businessMetrics);
        spySvc = spy(svc);
        ReflectionTestUtils.setField(svc, "baseMapper", mock(com.feige.service.domain.content.mapper.ContentMapper.class));
        ReflectionTestUtils.setField(spySvc, "baseMapper", mock(com.feige.service.domain.content.mapper.ContentMapper.class));
    }

    private User user(String userId, String nickName) {
        User u = new User();
        u.setUserId(userId);
        u.setNickName(nickName);
        return u;
    }

    // ==================== parseMentionsAndNotify (P0-4) ====================

    @Test
    @DisplayName("@提及-空文本直接返回, 不触发任何查询")
    void parseMentions_blankText_noop() {
        ReflectionTestUtils.invokeMethod(svc, "parseMentionsAndNotify", "", "u1", "c1");
        verifyNoInteractions(userService, messageProducer);
    }

    @Test
    @DisplayName("@提及-昵称命中用户: 发送MENTION通知并携带内容与帖子ID")
    void parseMentions_hit_sendsNotification() {
        when(userService.getOne(any(Wrapper.class))).thenReturn(user("u2", "小明"));

        ReflectionTestUtils.invokeMethod(svc, "parseMentionsAndNotify", "@小明 看看这个", "u1", "c1");

        ArgumentCaptor<NotificationMessage> captor = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(messageProducer).sendNotification(captor.capture());
        assertEquals("u2", captor.getValue().getToUserId());
        assertEquals("u1", captor.getValue().getFromUserId());
        assertEquals("c1", captor.getValue().getBizId());
        assertEquals(NotificationMessage.NotificationType.MENTION, captor.getValue().getType());
    }

    @Test
    @DisplayName("@提及-同一用户多次被提及只通知一次(去重)")
    void parseMentions_deduplicates() {
        when(userService.getOne(any(Wrapper.class))).thenReturn(user("u2", "小明"));

        ReflectionTestUtils.invokeMethod(svc, "parseMentionsAndNotify", "@小明 @小明 都看看", "u1", "c1");

        verify(messageProducer, times(1)).sendNotification(any());
    }

    @Test
    @DisplayName("@提及-提及自己不通知")
    void parseMentions_selfMention_skipped() {
        when(userService.getOne(any(Wrapper.class))).thenReturn(user("u1", "我自己"));

        ReflectionTestUtils.invokeMethod(svc, "parseMentionsAndNotify", "@我自己 试试", "u1", "c1");

        verify(messageProducer, never()).sendNotification(any());
    }

    @Test
    @DisplayName("@提及-昵称无对应用户: 不通知")
    void parseMentions_unknownNick_noop() {
        when(userService.getOne(any(Wrapper.class))).thenReturn(null);

        ReflectionTestUtils.invokeMethod(svc, "parseMentionsAndNotify", "@路人甲 在吗", "u1", "c1");

        verify(messageProducer, never()).sendNotification(any());
    }

    @Test
    @DisplayName("@提及-用户查询异常被吞掉不影响后续提及")
    void parseMentions_queryException_tolerated() {
        when(userService.getOne(any(Wrapper.class)))
                .thenThrow(new RuntimeException("db down"))
                .thenReturn(user("u2", "小明"));

        ReflectionTestUtils.invokeMethod(svc, "parseMentionsAndNotify", "@坏昵称 @小明", "u1", "c1");

        // 第一个提及查询失败被吞, 第二个正常通知
        verify(messageProducer, times(1)).sendNotification(any());
    }

    // ==================== filterVisible (搜索结果可见性) ====================

    private Content content(String id, int state, int visibleRange, String owner) {
        Content c = new Content();
        c.setContentId(id);
        c.setContentState(state);
        c.setVisibleRange(visibleRange);
        c.setUserId(owner);
        return c;
    }

    @Test
    @DisplayName("可见性过滤-null或空候选列表返回空")
    void filterVisible_nullOrEmpty() {
        assertTrue(svc.filterVisible(null, "u1").isEmpty());
        assertTrue(svc.filterVisible(List.of(), "u1").isEmpty());
    }

    @Test
    @DisplayName("可见性过滤-已删除帖子(DB查无)被剔除")
    void filterVisible_deleted_removed() {
        Content visible = content("c1", 0, 0, "u1");
        Content ghost = content("c2", 0, 0, "u1");
        doReturn(List.of(visible)).when(spySvc).listByIds(any());

        List<Content> result = spySvc.filterVisible(List.of(visible, ghost), "u1");

        assertEquals(1, result.size());
        assertEquals("c1", result.get(0).getContentId());
    }

    @Test
    @DisplayName("可见性过滤-非正常状态(下架/折叠/待审)不入搜索结果")
    void filterVisible_abnormalState_removed() {
        Content normal = content("c1", 0, 0, "u1");
        Content folded = content("c2", 3, 0, "u1");
        doReturn(List.of(normal, folded)).when(spySvc).listByIds(any());

        List<Content> result = spySvc.filterVisible(List.of(normal, folded), "u1");

        assertEquals(1, result.size());
        assertEquals("c1", result.get(0).getContentId());
    }

    @Test
    @DisplayName("可见性过滤-仅自己可见: 非作者不可见, 作者可见")
    void filterVisible_private_visibleOnlyToOwner() {
        Content privateOther = content("c1", 0, 1, "owner1"); // 仅自己可见, 他人观看
        Content privateOwn = content("c2", 0, 1, "u1");       // 仅自己可见, 作者本人
        Content pub = content("c3", 0, 0, "u2");              // 公开
        doReturn(List.of(privateOther, privateOwn, pub)).when(spySvc).listByIds(any());

        List<Content> result = spySvc.filterVisible(List.of(privateOther, privateOwn, pub), "u1");

        // 私密他帖被剔除, 私密己帖+公开帖保留
        assertEquals(2, result.size());
        assertTrue(result.stream().allMatch(c -> !"c1".equals(c.getContentId())));
    }

    @Test
    @DisplayName("可见性过滤-未登录只看公开帖")
    void filterVisible_anonymous_publicOnly() {
        Content privatePost = content("c1", 0, 1, "owner1");
        Content pub = content("c2", 0, 0, "u2");
        doReturn(List.of(privatePost, pub)).when(spySvc).listByIds(any());

        List<Content> result = spySvc.filterVisible(List.of(privatePost, pub), null);

        assertEquals(1, result.size());
        assertEquals("c2", result.get(0).getContentId());
    }
}
