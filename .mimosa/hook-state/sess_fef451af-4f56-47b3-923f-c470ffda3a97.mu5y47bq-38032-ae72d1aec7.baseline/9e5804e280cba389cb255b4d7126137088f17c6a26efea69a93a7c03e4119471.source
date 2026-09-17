package com.feige.service;

import com.feige.service.mq.MqIdempotentService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * MqIdempotentService.generateMessageId 异常降级链：SHA-256 不可用 → MD5 → UUID fallback
 * checkAndMark/clearMark 的 Redis 故障降级分支
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MqIdempotentCoverage2Test {

    @Test
    void generateMessageId_normalSha() {
        String id = MqIdempotentService.generateMessageId("payload-1");
        assertTrue(id.startsWith("msg-"));
        assertEquals(36, id.length());
        assertNotEquals(id, MqIdempotentService.generateMessageId("payload-2"));
    }

    @Test
    void generateMessageId_nullAndEmpty() {
        assertNotNull(MqIdempotentService.generateMessageId(null));
        assertNotNull(MqIdempotentService.generateMessageId(""));
        // UUID 分支两条都应产生 36 位 UUID
        assertEquals(36, MqIdempotentService.generateMessageId(null).length());
    }

    @Test
    void generateMessageId_shaUnavailableFallsBackToMd5() throws Exception {
        try (MockedStatic<MessageDigest> md = mockStatic(MessageDigest.class,
                org.mockito.Mockito.withSettings().defaultAnswer(org.mockito.Answers.CALLS_REAL_METHODS))) {
            // 仅 SHA-256 不可用 → 走 MD5 分支（其余调用放行真实实现，避免破坏 UUID/SecureRandom）
            md.when(() -> MessageDigest.getInstance("SHA-256"))
                    .thenThrow(new NoSuchAlgorithmException("no sha"));
            String id = MqIdempotentService.generateMessageId("payload-1");
            assertTrue(id.startsWith("msg-"));
            assertEquals(36, id.length());
        }
    }

    @Test
    void generateMessageId_md5AlsoUnavailableFallsBackToUuid() throws Exception {
        try (MockedStatic<MessageDigest> md = mockStatic(MessageDigest.class,
                org.mockito.Mockito.withSettings().defaultAnswer(org.mockito.Answers.CALLS_REAL_METHODS))) {
            md.when(() -> MessageDigest.getInstance("SHA-256"))
                    .thenThrow(new NoSuchAlgorithmException("no digest at all"));
            md.when(() -> MessageDigest.getInstance("MD5"))
                    .thenThrow(new NoSuchAlgorithmException("no digest at all"));
            String id = MqIdempotentService.generateMessageId("payload-1");
            assertTrue(id.startsWith("msg-fallback-"));
            assertNotEquals(id, MqIdempotentService.generateMessageId("payload-1"));
        }
    }

    @Test
    void checkAndMark_criticalFailClosedOnRedisError() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(anyString(), anyString(), any()))
                .thenThrow(new org.springframework.data.redis.RedisConnectionFailureException("down"));
        MqIdempotentService svc = new MqIdempotentService(redis);
        assertFalse(svc.checkAndMark("m1", true));
        assertTrue(svc.checkAndMark("m1", false));
    }

    @Test
    void checkAndMark_branches() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        MqIdempotentService svc = new MqIdempotentService(redis);
        // 空 id → 放行
        assertTrue(svc.checkAndMark(null));
        assertTrue(svc.checkAndMark(""));
        // 首次 → true
        when(values.setIfAbsent(anyString(), anyString(), any())).thenReturn(Boolean.TRUE);
        assertTrue(svc.checkAndMark("m2"));
        // 重复 → false
        when(values.setIfAbsent(anyString(), anyString(), any())).thenReturn(Boolean.FALSE);
        assertFalse(svc.checkAndMark("m3", true));
        // 通用异常非关键 → fail-open
        when(values.setIfAbsent(anyString(), anyString(), any()))
                .thenThrow(new IllegalStateException("boom"));
        assertTrue(svc.checkAndMark("m4", false));
    }

    @Test
    void clearMark_branches() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.delete(anyString())).thenReturn(Boolean.TRUE);
        MqIdempotentService svc = new MqIdempotentService(redis);
        svc.clearMark(null);
        svc.clearMark("");
        svc.clearMark("m5");
        verify(redis, times(1)).delete("feige:mq:idempotent:m5");
        when(redis.delete(anyString())).thenThrow(new IllegalStateException("boom"));
        svc.clearMark("m6");
    }
}
