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

    // ==================== V12-3: 运营端点定责日志 + SCAN 版热点缓存清理 ====================

    private ch.qos.logback.classic.Level oldLogLevel;

    /**
     * 挂载 ListAppender 捕获 TopicService 日志（V12-3 operator 定责断言用）
     */
    private ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> attachLogAppender() {
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger)
                org.slf4j.LoggerFactory.getLogger(com.feige.service.domain.content.service.TopicService.class);
        oldLogLevel = logger.getLevel();
        logger.setLevel(ch.qos.logback.classic.Level.INFO);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        return appender;
    }

    private String detachLogAppender(ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender) {
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger)
                org.slf4j.LoggerFactory.getLogger(com.feige.service.domain.content.service.TopicService.class);
        logger.detachAppender(appender);
        logger.setLevel(oldLogLevel);
        return appender.list.stream()
                .map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
                .reduce("", (a, b) -> a + "\n" + b);
    }

    private void loginAs(String userId) {
        org.springframework.mock.web.MockHttpServletRequest request =
                new org.springframework.mock.web.MockHttpServletRequest();
        request.setAttribute("userId", userId);
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(request));
    }

    @org.junit.jupiter.api.AfterEach
    void resetRequestContext() {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
    }

    @Test
    @org.junit.jupiter.api.DisplayName("setOfficial: 清 official + SCAN 全量热点缓存，日志含 operator/topicId")
    void setOfficial_evictsOfficialAndAllHotCache_andLogsOperator() {
        when(mapper.selectById("t1")).thenReturn(topic());
        when(mapper.updateById(any(Topic.class))).thenReturn(1);
        loginAs("admin-1");
        var appender = attachLogAppender();
        try {
            org.springframework.data.redis.core.Cursor<String> cursor =
                    mock(org.springframework.data.redis.core.Cursor.class);
            when(cursor.hasNext()).thenReturn(true, true, false);
            when(cursor.next()).thenReturn("feige:topic:hot:10", "feige:topic:hot:50");
            when(redisTemplate.scan(any(org.springframework.data.redis.core.ScanOptions.class))).thenReturn(cursor);

            service.setOfficial("t1", false);
        } finally {
            String logs = detachLogAppender(appender);
            // V12-3: official 缓存必清；热点缓存为 SCAN 前缀全清（含 hot:50），而非只删 hot:10
            verify(redisTemplate).delete("feige:topic:official");
            verify(redisTemplate).delete(java.util.Set.of("feige:topic:hot:10", "feige:topic:hot:50"));
            verify(redisTemplate, never()).delete("feige:topic:hot:10");
            // 定责日志: operator + 目标话题 ID + 前后值
            assertTrue(logs.contains("topicId=t1"), "日志应含目标话题ID: " + logs);
            assertTrue(logs.contains("isOfficial 1 → 0"), "日志应含前后值: " + logs);
            assertTrue(logs.contains("operator=admin-1"), "日志应含操作者: " + logs);
        }
    }

    @Test
    @org.junit.jupiter.api.DisplayName("setState 停用: 清 official + SCAN 全量热点缓存，日志含 operator/topicId/前后值")
    void setState_evictsOfficialAndAllHotCache_andLogsOperator() {
        when(mapper.selectById("t1")).thenReturn(topic().setState(0));
        when(mapper.updateById(any(Topic.class))).thenReturn(1);
        loginAs("admin-2");
        var appender = attachLogAppender();
        try {
            org.springframework.data.redis.core.Cursor<String> cursor =
                    mock(org.springframework.data.redis.core.Cursor.class);
            when(cursor.hasNext()).thenReturn(true, true, false);
            when(cursor.next()).thenReturn("feige:topic:hot:20", "feige:topic:hot:30");
            when(redisTemplate.scan(any(org.springframework.data.redis.core.ScanOptions.class))).thenReturn(cursor);

            service.setState("t1", 1);
        } finally {
            String logs = detachLogAppender(appender);
            // V12-3: 停用话题后 hot:20/30 等键必须即刻失效（SCAN 全清），而非只删 hot:10
            verify(redisTemplate).delete("feige:topic:official");
            verify(redisTemplate).delete(java.util.Set.of("feige:topic:hot:20", "feige:topic:hot:30"));
            verify(redisTemplate, never()).delete("feige:topic:hot:10");
            assertTrue(logs.contains("topicId=t1"), "日志应含目标话题ID: " + logs);
            assertTrue(logs.contains("state 0 → 1"), "日志应含前后值: " + logs);
            assertTrue(logs.contains("operator=admin-2"), "日志应含操作者: " + logs);
        }
    }

    @Test
    @org.junit.jupiter.api.DisplayName("setState: SCAN 异常时降级清理默认 hot:10（复用 BUG-17 降级路径）")
    void setState_scanFails_fallsBackToHot10() {
        when(mapper.selectById("t1")).thenReturn(topic());
        when(mapper.updateById(any(Topic.class))).thenReturn(1);
        when(redisTemplate.scan(any(org.springframework.data.redis.core.ScanOptions.class)))
                .thenThrow(new RuntimeException("redis down"));
        loginAs("admin-3");
        var appender = attachLogAppender();
        try {
            service.setState("t1", 1);
        } finally {
            String logs = detachLogAppender(appender);
            verify(redisTemplate).delete("feige:topic:official");
            verify(redisTemplate).delete("feige:topic:hot:10");
            assertTrue(logs.contains("operator=admin-3"), "降级路径仍应记录操作者: " + logs);
        }
    }

    @Test
    @org.junit.jupiter.api.DisplayName("setOfficial/setState: 话题不存在抛 NOT_FOUND，不触碰缓存")
    void adminMutators_topicNotFound() {
        when(mapper.selectById("missing")).thenReturn(null);
        assertThrows(com.feige.common.exception.BusinessException.class, () -> service.setOfficial("missing", true));
        assertThrows(com.feige.common.exception.BusinessException.class, () -> service.setState("missing", 1));
        verify(redisTemplate, never()).delete(any(String.class));
        verify(redisTemplate, never()).scan(any(org.springframework.data.redis.core.ScanOptions.class));
    }
}
