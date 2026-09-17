package com.feige.service;

import com.feige.service.domain.content.entity.Admire;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.mapper.AdmireMapper;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.impl.AdmireServiceImpl;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.domain.user.service.UserLevelService;
import com.feige.service.mq.MessageProducer;
import com.feige.service.mq.NotificationMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
 * AdmireServiceImpl 剩余缺口：点赞帖子给作者加成长值/积分/通知（含标题截断、作者自赞跳过、异常吞掉）
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AdmireServiceCoverage2Test extends MybatisPlusTestBase {
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private SetOperations<String, String> setOperations;
    @Mock private AdmireMapper admireMapper;
    @Mock private ContentService contentService;
    @Mock private UserLevelService userLevelService;
    @Mock private ScoreRecordService scoreRecordService;
    @Mock private MessageProducer messageProducer;

    private AdmireServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new AdmireServiceImpl(redisTemplate, contentService, userLevelService,
                scoreRecordService, messageProducer));
        ReflectionTestUtils.setField(service, "baseMapper", admireMapper);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOperations);
    }

    private Content content(String id, String userId, String title) {
        Content c = new Content();
        c.setContentId(id);
        c.setUserId(userId);
        c.setTitle(title);
        return c;
    }

    @Test
    void toggleLike_postAuthorGetsGrowthScoreAndNotification() {
        String targetId = "c1";
        String author = "author1";
        when(setOperations.isMember("feige:admire:like:content:" + targetId, "liker1")).thenReturn(false);
        when(admireMapper.insert(any(Admire.class))).thenReturn(1);
        when(admireMapper.delete(any())).thenReturn(0);
        when(contentService.getById(targetId)).thenReturn(content(targetId, author, "我的帖子标题"));

        service.toggleLike(targetId, "liker1", 1);

        verify(userLevelService).addGrowth(author, 1, "liked", 1);
        verify(scoreRecordService).addScore(author, 3, targetId, 2);
        verify(messageProducer).sendNotification(any(NotificationMessage.class));
        verify(setOperations).add("feige:admire:like:content:" + targetId, "liker1");
    }

    @Test
    void toggleLike_longTitleTruncatedTo100() {
        String targetId = "c2";
        String title = "长".repeat(150);
        when(setOperations.isMember("feige:admire:like:content:" + targetId, "liker1")).thenReturn(false);
        when(admireMapper.insert(any(Admire.class))).thenReturn(1);
        when(admireMapper.delete(any())).thenReturn(0);
        when(contentService.getById(targetId)).thenReturn(content(targetId, "author1", title));

        service.toggleLike(targetId, "liker1", 1);

        verify(messageProducer).sendNotification(argThat(n ->
                n.getContent() != null && n.getContent().length() == 100));
    }

    @Test
    void toggleLike_selfLikeSkipsGrowth() {
        String targetId = "c3";
        when(setOperations.isMember("feige:admire:like:content:" + targetId, "author1")).thenReturn(false);
        when(admireMapper.insert(any(Admire.class))).thenReturn(1);
        when(admireMapper.delete(any())).thenReturn(0);
        when(contentService.getById(targetId)).thenReturn(content(targetId, "author1", "自赞"));

        service.toggleLike(targetId, "author1", 1);

        verify(userLevelService, never()).addGrowth(anyString(), anyInt(), anyString(), anyInt());
        verify(messageProducer, never()).sendNotification(any(NotificationMessage.class));
    }

    @Test
    void toggleLike_contentMissingSkipsGrowth() {
        String targetId = "c4";
        when(setOperations.isMember("feige:admire:like:content:" + targetId, "liker1")).thenReturn(false);
        when(admireMapper.insert(any(Admire.class))).thenReturn(1);
        when(admireMapper.delete(any())).thenReturn(0);
        when(contentService.getById(targetId)).thenReturn(null);

        service.toggleLike(targetId, "liker1", 1);

        verify(userLevelService, never()).addGrowth(anyString(), anyInt(), anyString(), anyInt());
    }

    @Test
    void toggleLike_growthFailureIsSwallowed() {
        String targetId = "c5";
        when(setOperations.isMember("feige:admire:like:content:" + targetId, "liker1")).thenReturn(false);
        when(admireMapper.insert(any(Admire.class))).thenReturn(1);
        when(admireMapper.delete(any())).thenReturn(0);
        when(contentService.getById(targetId)).thenReturn(content(targetId, "author1", "t"));
        doThrow(new IllegalStateException("growth down")).when(userLevelService).addGrowth(anyString(), anyInt(), anyString(), anyInt());

        assertDoesNotThrow(() -> service.toggleLike(targetId, "liker1", 1));
    }

    @Test
    void toggleDislike_fullBranches() {
        String targetId = "c6";
        String dislikeKey = "feige:admire:dislike:content:" + targetId;
        String likeKey = "feige:admire:like:content:" + targetId;

        // 首次点踩：新增 + TTL + 互斥清赞
        when(setOperations.isMember(dislikeKey, "u2")).thenReturn(false);
        when(admireMapper.insert(any(Admire.class))).thenReturn(1);
        when(admireMapper.delete(any())).thenReturn(0);
        service.toggleDislike(targetId, "u2", 1);
        verify(setOperations).add(dislikeKey, "u2");
        verify(redisTemplate).expire(eq(dislikeKey), any());
        verify(setOperations).remove(likeKey, "u2");
        verify(admireMapper, times(1)).delete(any());

        // 取消点踩
        when(setOperations.isMember(dislikeKey, "u2")).thenReturn(true);
        service.toggleDislike(targetId, "u2", 1);
        verify(setOperations, atLeastOnce()).remove(dislikeKey, "u2");
    }

    @Test
    void toggleLike_dbFallbackWhenRedisMiss() {
        String targetId = "c7";
        when(setOperations.isMember("feige:admire:like:content:" + targetId, "u3")).thenReturn(false);
        // DB 中存在 → 视为已点赞 → 走取消
        when(admireMapper.selectCount(any())).thenReturn(1L);
        when(admireMapper.delete(any())).thenReturn(1);
        service.toggleLike(targetId, "u3", 1);
        verify(admireMapper).delete(any());
        verify(admireMapper, never()).insert(any(Admire.class));
    }

    @Test
    void isLiked_dbFallbackAndCollectPrefix() {
        when(setOperations.isMember("feige:admire:like:collect:c8", "u4")).thenReturn(false);
        when(admireMapper.selectCount(any())).thenReturn(1L);
        assertTrue(service.isLiked("c8", "u4", 2));

        when(setOperations.isMember("feige:admire:like:comment:c9", "u5")).thenThrow(new RuntimeException("redis down"));
        when(admireMapper.selectCount(any())).thenReturn(0L);
        assertFalse(service.isLiked("c9", "u5", 3));
    }
}
