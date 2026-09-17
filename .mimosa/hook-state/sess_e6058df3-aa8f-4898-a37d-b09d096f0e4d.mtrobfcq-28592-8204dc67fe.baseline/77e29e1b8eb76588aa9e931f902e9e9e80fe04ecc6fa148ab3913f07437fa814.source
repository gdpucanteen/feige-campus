package com.feige.service;

import com.feige.service.mq.MqIdempotentService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * MqIdempotentService 覆盖补齐：消息幂等检查各分支、关键/非关键消息
 * Redis 故障降级、generateMessageId 确定性、clearMark
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MqIdempotentServiceTest {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOps;

    private MqIdempotentService service() {
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        return new MqIdempotentService(redisTemplate);
    }

    @Test
    @DisplayName("空 messageId 应跳过幂等检查")
    void checkAndMark_emptyIdPasses() {
        MqIdempotentService svc = service();
        assertTrue(svc.checkAndMark(null));
        assertTrue(svc.checkAndMark(""));
    }

    @Test
    @DisplayName("SETNX 首次成功应返回 true")
    void checkAndMark_firstTimeTrue() {
        MqIdempotentService svc = service();
        when(valueOps.setIfAbsent(startsWith("feige:mq:idempotent:"), eq("1"), any(Duration.class)))
                .thenReturn(true);
        assertTrue(svc.checkAndMark("m1"));
    }

    @Test
    @DisplayName("SETNX 已存在应返回 false（重复消费拦截）")
    void checkAndMark_duplicateFalse() {
        MqIdempotentService svc = service();
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);
        assertFalse(svc.checkAndMark("m1", false));
        assertFalse(svc.checkAndMark("m1", true));
    }

    @Test
    @DisplayName("Redis 故障时关键消息 fail-close 拒绝消费")
    void checkAndMark_criticalFailClose() {
        MqIdempotentService svc = service();
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenThrow(new RedisConnectionFailureException("conn lost"));
        assertFalse(svc.checkAndMark("m1", true));
    }

    @Test
    @DisplayName("Redis 故障时非关键消息 fail-open 允许消费")
    void checkAndMark_nonCriticalFailOpen() {
        MqIdempotentService svc = service();
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenThrow(new RedisSystemException("internal error", new RuntimeException("x")));
        assertTrue(svc.checkAndMark("m1", false));
    }

    @Test
    @DisplayName("连接类异常归类为连接错误（关键消息拒绝）")
    void checkAndMark_connectionClassified() {
        MqIdempotentService svc = service();
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenThrow(new RedisConnectionFailureException("conn refused"));
        assertFalse(svc.checkAndMark("m1", true));
        assertTrue(svc.checkAndMark("m1", false));
    }

    @Test
    @DisplayName("generateMessageId 相同内容应生成相同 ID")
    void generateMessageId_deterministic() {
        String id1 = MqIdempotentService.generateMessageId("hello world");
        String id2 = MqIdempotentService.generateMessageId("hello world");
        assertEquals(id1, id2);
        assertTrue(id1.startsWith("msg-"));
        assertEquals(36, id1.length()); // msg- + 32 hex
    }

    @Test
    @DisplayName("generateMessageId 空内容应返回随机 UUID")
    void generateMessageId_emptyReturnsRandom() {
        assertNotNull(MqIdempotentService.generateMessageId(null));
        assertNotNull(MqIdempotentService.generateMessageId(""));
    }

    @Test
    @DisplayName("clearMark 正常清除")
    void clearMark_success() {
        MqIdempotentService svc = service();
        when(redisTemplate.delete(startsWith("feige:mq:idempotent:"))).thenReturn(true);
        assertDoesNotThrow(() -> svc.clearMark("m1"));
    }

    @Test
    @DisplayName("clearMark 空 ID 直接返回")
    void clearMark_blankIdNoop() {
        MqIdempotentService svc = service();
        assertDoesNotThrow(() -> svc.clearMark(null));
        assertDoesNotThrow(() -> svc.clearMark(""));
        verify(redisTemplate, never()).delete(anyString());
    }

    @Test
    @DisplayName("clearMark Redis 异常应被吞掉")
    void clearMark_exceptionSwallowed() {
        MqIdempotentService svc = service();
        when(redisTemplate.delete(anyString())).thenThrow(new RuntimeException("down"));
        assertDoesNotThrow(() -> svc.clearMark("m1"));
    }
}
