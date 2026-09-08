package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.feige.service.domain.content.entity.Topic;
import com.feige.service.domain.content.mapper.TopicMapper;
import com.feige.service.domain.content.mapper.TopicSubscribeMapper;
import com.feige.service.domain.content.service.TopicService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * TopicService.getHotTopics / getOfficialTopics 缓存全分支 + 订阅/发帖更新路径补充
 */
class TopicServiceCoverage2Test extends MybatisPlusTestBase {

    @Mock private TopicSubscribeMapper subscribeMapper;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOps;
    @Mock private TopicMapper mapper;

    private TopicService service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = spy(new TopicService(subscribeMapper, redisTemplate, new ObjectMapper()));
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOps);
    }

    private Topic topic() {
        return new Topic().setId("t1").setName("测试话题").setPostCount(3).setIsOfficial(1).setState(0);
    }

    @Test
    void getHotTopics_cacheHit() throws Exception {
        when(valueOps.get("feige:topic:hot:5")).thenReturn("[{\"id\":1,\"name\":\"x\"}]");
        List<Topic> result = service.getHotTopics(5);
        assertEquals(1, result.size());
        verify(mapper, never()).selectList(any(Wrapper.class));
    }

    @Test
    void getHotTopics_cacheReadFails_fallsBackToDb() {
        when(valueOps.get("feige:topic:hot:5")).thenThrow(new RuntimeException("redis down"));
        when(mapper.selectList(any(Wrapper.class))).thenReturn(List.of(topic()));
        List<Topic> result = service.getHotTopics(5);
        assertEquals(1, result.size());
    }

    @Test
    void getHotTopics_cacheMiss_writesAndWriteFails() {
        when(valueOps.get("feige:topic:hot:5")).thenReturn(null);
        when(mapper.selectList(any(Wrapper.class))).thenReturn(List.of(topic()));
        service.getHotTopics(5);
        verify(valueOps).set(eq("feige:topic:hot:5"), anyString(), any());

        // 写缓存抛异常被吞
        doThrow(new RuntimeException("redis down")).when(valueOps).set(anyString(), anyString(), any());
        service.getHotTopics(5);
    }

    @Test
    void getOfficialTopics_cacheHitAndMiss() {
        when(valueOps.get("feige:topic:official")).thenReturn("[]");
        assertEquals(0, service.getOfficialTopics().size());

        when(valueOps.get("feige:topic:official")).thenReturn(null);
        when(mapper.selectList(any(Wrapper.class))).thenReturn(List.of(topic()));
        assertEquals(1, service.getOfficialTopics().size());
    }

    @Test
    void getOfficialTopics_cacheWriteFailsSwallowed() {
        when(valueOps.get("feige:topic:official")).thenReturn(null);
        when(mapper.selectList(any(Wrapper.class))).thenReturn(List.of(topic()));
        doThrow(new RuntimeException("redis down")).when(valueOps).set(anyString(), anyString(), any());
        assertEquals(1, service.getOfficialTopics().size());
    }

    @Test
    void incrementPostCount_clearsHotCache() {
        doReturn(topic()).when(service).getOne(any(Wrapper.class));
        // BUG-17: 按前缀 SCAN 失效全部热门话题缓存（不再固定清 hot:10）
        org.springframework.data.redis.core.Cursor<String> cursor =
                mock(org.springframework.data.redis.core.Cursor.class);
        when(cursor.hasNext()).thenReturn(true, false);
        when(cursor.next()).thenReturn("feige:topic:hot:10");
        when(redisTemplate.scan(any(org.springframework.data.redis.core.ScanOptions.class))).thenReturn(cursor);
        service.incrementPostCount("话题A");
        verify(mapper).update(isNull(), any(Wrapper.class));
        verify(redisTemplate).delete(java.util.Set.of("feige:topic:hot:10"));

        // 空 topicName 直接返回
        service.incrementPostCount(null);
        service.incrementPostCount("");
    }
}
