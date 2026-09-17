package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.ai.entity.AIToken;
import com.feige.service.domain.ai.mapper.AITokenMapper;
import com.feige.service.domain.ai.service.impl.AITokenServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AITokenServiceImpl 剩余缺口：getAITokenByUserId 创建/并发重查、consumeToken 校验与余额不足、
 * rechargeToken 全流程、getStats 有值/异常分支
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AITokenCoverage2Test extends MybatisPlusTestBase {
    @Mock private AITokenMapper mapper;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> values;

    private AITokenServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new AITokenServiceImpl());
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        ReflectionTestUtils.setField(service, "redisTemplate", redisTemplate);
        lenient().when(redisTemplate.opsForValue()).thenReturn(values);
    }

    private AIToken token(String userId) {
        AIToken t = new AIToken();
        t.setUserId(userId);
        t.setTokenNum(10);
        t.setTotalRecharge(BigDecimal.ZERO);
        t.setTotalConsume(BigDecimal.ZERO);
        return t;
    }

    @Test
    void getAITokenByUserId_nullAndCreate() {
        assertNull(service.getAITokenByUserId(null));
        doReturn(null).when(service).getOne(any(Wrapper.class));
        when(mapper.insert(any(AIToken.class))).thenReturn(1);
        AIToken created = service.getAITokenByUserId("u-new");
        assertNotNull(created);
        assertEquals(10, created.getTokenNum());
        verify(mapper).insert(any(AIToken.class));
    }

    @Test
    void getAITokenByUserId_duplicateKeyRefetch() {
        doReturn(null, token("u-dup")).when(service).getOne(any(Wrapper.class));
        doThrow(new DuplicateKeyException("dup")).when(mapper).insert(any(AIToken.class));
        AIToken got = service.getAITokenByUserId("u-dup");
        assertNotNull(got);
        assertEquals("u-dup", got.getUserId());
        verify(mapper, times(1)).insert(any(AIToken.class));
    }

    @Test
    void consumeToken_validationAndInsufficientAndSuccess() {
        assertThrows(BusinessException.class, () -> service.consumeToken(null, 1));
        assertThrows(BusinessException.class, () -> service.consumeToken("  ", 1));

        when(mapper.consumeToken("u1", 5)).thenReturn(0);
        BusinessException ex = assertThrows(BusinessException.class, () -> service.consumeToken("u1", 5));
        assertNotNull(ex.getMessage());

        when(mapper.consumeToken("u1", 5)).thenReturn(1);
        assertTrue(service.consumeToken("u1", 5));
    }

    @Test
    void consumeTokenIdempotent_validationAndDuplicateKeyRemoval() {
        assertThrows(BusinessException.class, () -> service.consumeTokenIdempotent("u1", 1, null));

        when(values.setIfAbsent(anyString(), anyString(), any())).thenReturn(Boolean.FALSE);
        assertTrue(service.consumeTokenIdempotent("u1", 1, "k1"));

        when(values.setIfAbsent(anyString(), anyString(), any())).thenReturn(Boolean.TRUE);
        when(mapper.consumeToken("u1", 1)).thenThrow(new IllegalStateException("deduct fail"));
        assertThrows(IllegalStateException.class, () -> service.consumeTokenIdempotent("u1", 1, "k2"));
        verify(redisTemplate).delete("ai:token:consume:u1:k2");
    }

    @Test
    void rechargeToken_existingAndCreated() {
        // BUG-12修复: rechargeToken 以 orderNum 为幂等键（SET NX EX），占位需桩化为成功
        // （Mockito 对 Boolean 返回值默认给出 false，会被判为重复订单直接返回当前余额）
        when(values.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        // 已有记录：加积分后返回最新
        AIToken existing = token("u1");
        doReturn(existing).when(service).getAITokenByUserId("u1");
        when(mapper.rechargeToken("u1", 3)).thenReturn(1);
        AIToken r1 = service.rechargeToken("u1", 3, "order-1");
        assertEquals(10, r1.getTokenNum());
        verify(mapper).rechargeToken("u1", 3);

        // 无记录：先建 0 余额记录再加
        doReturn(null, token("u2")).when(service).getAITokenByUserId("u2");
        when(mapper.insert(any(AIToken.class))).thenReturn(1);
        AIToken r2 = service.rechargeToken("u2", 2, "order-2");
        assertNotNull(r2);
        verify(mapper, times(1)).insert(any(AIToken.class));
    }

    @Test
    void getStats_withValuesAndFallbacks() {
        when(service.count()).thenReturn(5L);
        // BUG-1 修复后 getStats 查询真实驼峰列，聚合结果键为 totalRecharge/totalConsume/tokenNum
        Map<String, Object> recharge = new HashMap<>();
        recharge.put("totalRecharge", "12.5");
        Map<String, Object> consume = new HashMap<>();
        consume.put("totalConsume", "7.25");
        Map<String, Object> tokens = new HashMap<>();
        tokens.put("tokenNum", "42");
        when(service.getMap(any(Wrapper.class))).thenReturn(recharge, consume, tokens);
        when(service.count(any(Wrapper.class))).thenReturn(3L);

        Map<String, Object> stats = service.getStats();
        assertEquals(5L, stats.get("totalUsers"));
        assertEquals(new BigDecimal("12.5"), stats.get("totalRecharge"));
        assertEquals(new BigDecimal("7.25"), stats.get("totalConsume"));
        assertEquals(3L, stats.get("activeUsers"));
        assertEquals(42L, stats.get("totalTokens"));

        // 空 map → 默认零值
        when(service.count()).thenReturn(0L);
        when(service.getMap(any(Wrapper.class))).thenReturn(null);
        Map<String, Object> zero = service.getStats();
        assertEquals(BigDecimal.ZERO, zero.get("totalRecharge"));
        assertEquals(0L, zero.get("totalTokens"));

        // 异常 → error 键
        when(service.count()).thenThrow(new IllegalStateException("db down"));
        Map<String, Object> err = service.getStats();
        assertNotNull(err.get("error"));
    }
}
