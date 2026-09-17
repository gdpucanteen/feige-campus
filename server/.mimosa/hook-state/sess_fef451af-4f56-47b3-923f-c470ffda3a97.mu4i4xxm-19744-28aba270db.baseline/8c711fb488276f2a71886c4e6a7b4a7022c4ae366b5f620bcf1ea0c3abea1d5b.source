package com.feige.service;

import com.feige.service.domain.content.entity.Topic;
import com.feige.service.domain.content.entity.TopicSubscribe;
import com.feige.service.domain.content.mapper.TopicMapper;
import com.feige.service.domain.content.mapper.TopicSubscribeMapper;
import com.feige.service.domain.content.service.TopicService;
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

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * P3-21: 话题服务单元测试
 *
 * 覆盖核心业务逻辑:
 *  - getOrCreateByName: 新建/已存在
 *  - toggleSubscribe: 订阅/取消订阅(toggle)
 *  - isSubscribed: 已订阅/未订阅
 *  - getHotTopics: 按帖数排序
 *  - getOfficialTopics: 仅官方话题
 *  - getUserSubscribedTopics: 用户订阅列表/空列表
 *  - incrementPostCount: 帖数递增
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class TopicServiceUnitTest extends MybatisPlusTestBase {

    @Mock private TopicMapper topicMapper;
    @Mock private TopicSubscribeMapper topicSubscribeMapper;
    @Mock private org.springframework.data.redis.core.StringRedisTemplate redisTemplate;
    @Mock private com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    private TopicService topicService;

    @BeforeEach
    void setUp() {
        topicService = spy(new TopicService(topicSubscribeMapper, redisTemplate, objectMapper));
        ReflectionTestUtils.setField(topicService, "baseMapper", topicMapper);
    }

    // ==================== getOrCreateByName ====================

    @Test
    @DisplayName("getOrCreateByName: 话题已存在直接返回")
    void testGetOrCreateByName_Existing() {
        Topic existing = new Topic().setId("t-1").setName("校园生活").setPostCount(10);
        // 直接 mock getOne 方法(spy 策略)
        doReturn(existing).when(topicService).getOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));

        Topic result = topicService.getOrCreateByName("校园生活");

        assertNotNull(result);
        assertEquals("t-1", result.getId());
        assertEquals("校园生活", result.getName());
        assertEquals(10, result.getPostCount());
        verify(topicMapper, never()).insert(any(Topic.class));
    }

    @Test
    @DisplayName("getOrCreateByName: 新话题自动创建")
    void testGetOrCreateByName_NewTopic() {
        // ServiceImpl.getOne 内部调用 baseMapper.selectList, 返回空列表表示不存在
        when(topicMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(topicMapper.insert(any(Topic.class))).thenReturn(1);

        Topic result = topicService.getOrCreateByName("新话题");

        assertNotNull(result);
        assertEquals("新话题", result.getName());
        assertEquals(0, result.getPostCount());
        assertEquals(0, result.getSubscribeCount());
        assertEquals(0, result.getIsOfficial());
        assertEquals(0, result.getState());
    }

    // ==================== toggleSubscribe ====================

    @Test
    @DisplayName("toggleSubscribe: 未订阅 → 订阅成功返回 true")
    void testToggleSubscribe_NewSubscription() {
        // BUG-17: 订阅前需校验话题存在
        when(topicMapper.selectById("t-1")).thenReturn(new Topic().setId("t-1"));
        when(topicSubscribeMapper.selectOne(any())).thenReturn(null);
        when(topicSubscribeMapper.insert(any(TopicSubscribe.class))).thenReturn(1);
        when(topicMapper.update(any(), any())).thenReturn(1);

        boolean result = topicService.toggleSubscribe("t-1", "u-1");

        assertTrue(result);
        verify(topicSubscribeMapper, times(1)).insert(any(TopicSubscribe.class));
    }

    @Test
    @DisplayName("toggleSubscribe: 已订阅 → 取消订阅返回 false")
    void testToggleSubscribe_Unsubscribe() {
        // BUG-17: 订阅前需校验话题存在
        when(topicMapper.selectById("t-1")).thenReturn(new Topic().setId("t-1"));
        TopicSubscribe existing = new TopicSubscribe().setId("sub-1").setUserId("u-1").setTopicId("t-1");
        when(topicSubscribeMapper.selectOne(any())).thenReturn(existing);
        when(topicSubscribeMapper.deleteById("sub-1")).thenReturn(1);
        when(topicMapper.update(any(), any())).thenReturn(1);

        boolean result = topicService.toggleSubscribe("t-1", "u-1");

        assertFalse(result);
        verify(topicSubscribeMapper, times(1)).deleteById("sub-1");
    }

    // ==================== isSubscribed ====================

    @Test
    @DisplayName("isSubscribed: 已订阅返回 true")
    void testIsSubscribed_Yes() {
        when(topicSubscribeMapper.selectCount(any())).thenReturn(1L);

        assertTrue(topicService.isSubscribed("t-1", "u-1"));
    }

    @Test
    @DisplayName("isSubscribed: 未订阅返回 false")
    void testIsSubscribed_No() {
        when(topicSubscribeMapper.selectCount(any())).thenReturn(0L);

        assertFalse(topicService.isSubscribed("t-1", "u-2"));
    }

    // ==================== getHotTopics ====================

    @Test
    @DisplayName("getHotTopics: 按帖数降序返回话题")
    void testGetHotTopics() {
        Topic t1 = new Topic().setId("t1").setName("热门").setPostCount(100).setState(0);
        Topic t2 = new Topic().setId("t2").setName("普通").setPostCount(10).setState(0);
        when(topicMapper.selectList(any())).thenReturn(List.of(t1, t2));

        List<Topic> result = topicService.getHotTopics(10);

        assertEquals(2, result.size());
        assertEquals("t1", result.get(0).getId());
        assertEquals(100, result.get(0).getPostCount());
    }

    // ==================== getOfficialTopics ====================

    @Test
    @DisplayName("getOfficialTopics: 仅返回官方话题")
    void testGetOfficialTopics() {
        Topic official = new Topic().setId("t-official").setName("官方话题").setIsOfficial(1).setState(0);
        when(topicMapper.selectList(any())).thenReturn(List.of(official));

        List<Topic> result = topicService.getOfficialTopics();

        assertEquals(1, result.size());
        assertEquals(1, result.get(0).getIsOfficial());
    }

    // ==================== getUserSubscribedTopics ====================

    @Test
    @DisplayName("getUserSubscribedTopics: 返回用户订阅的话题")
    void testGetUserSubscribedTopics_HasSubs() {
        TopicSubscribe sub = new TopicSubscribe().setUserId("u-1").setTopicId("t-1");
        when(topicSubscribeMapper.selectList(any())).thenReturn(List.of(sub));

        Topic topic = new Topic().setId("t-1").setName("话题1").setState(0);
        when(topicMapper.selectList(any())).thenReturn(List.of(topic));

        List<Topic> result = topicService.getUserSubscribedTopics("u-1");

        assertEquals(1, result.size());
        assertEquals("t-1", result.get(0).getId());
    }

    @Test
    @DisplayName("getUserSubscribedTopics: 无订阅返回空列表")
    void testGetUserSubscribedTopics_NoSubs() {
        when(topicSubscribeMapper.selectList(any())).thenReturn(Collections.emptyList());

        List<Topic> result = topicService.getUserSubscribedTopics("u-empty");

        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    // ==================== incrementPostCount ====================

    @Test
    @DisplayName("incrementPostCount: 空话题名不执行")
    void testIncrementPostCount_NullName() {
        topicService.incrementPostCount(null);
        topicService.incrementPostCount("");

        verify(topicMapper, never()).selectOne(any());
        verify(topicMapper, never()).insert(any(Topic.class));
    }

    @Test
    @DisplayName("incrementPostCount: 正常递增帖数")
    void testIncrementPostCount_Normal() {
        Topic topic = new Topic().setId("t-inc").setName("测试").setPostCount(5);
        when(topicMapper.selectOne(any())).thenReturn(topic);
        when(topicMapper.update(any(), any())).thenReturn(1);

        topicService.incrementPostCount("测试");

        verify(topicMapper, times(1)).update(any(), any());
    }
}
