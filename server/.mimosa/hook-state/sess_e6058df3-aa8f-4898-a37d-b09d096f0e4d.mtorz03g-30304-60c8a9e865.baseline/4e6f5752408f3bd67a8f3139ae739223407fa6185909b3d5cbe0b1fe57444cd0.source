package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.ai.entity.AIToken;
import com.feige.service.domain.ai.mapper.AITokenMapper;
import com.feige.service.domain.ai.service.impl.AITokenServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AITokenIdempotencyCoverageTest extends MybatisPlusTestBase {
    @Mock AITokenMapper mapper;
    @Mock StringRedisTemplate redis;
    @Mock ValueOperations<String, String> values;
    private AITokenServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new AITokenServiceImpl());
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        ReflectionTestUtils.setField(service, "redisTemplate", redis);
        lenient().when(redis.opsForValue()).thenReturn(values);
    }

    @Test
    void idempotentConsumeReturnsExistingResultWithoutDoubleDebit() {
        when(values.setIfAbsent(eq("ai:token:consume:u1:req-1"), eq("1"), any())).thenReturn(false);
        assertTrue(service.consumeTokenIdempotent("u1", 3, "req-1"));
        verifyNoInteractions(mapper);
    }

    @Test
    void idempotentConsumeDebitsOnceAndDeletesReservationOnFailure() {
        when(values.setIfAbsent(anyString(), eq("1"), any())).thenReturn(true);
        when(mapper.consumeToken("u1", 3)).thenReturn(1);
        assertTrue(service.consumeTokenIdempotent("u1", 3, "req-2"));
        verify(mapper).consumeToken("u1", 3);

        when(mapper.consumeToken("u1", 4)).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.consumeTokenIdempotent("u1", 4, "req-3"));
        verify(redis).delete("ai:token:consume:u1:req-3");
    }

    @Test
    void idempotentConsumeValidatesUserAndKeyBeforeRedis() {
        assertThrows(BusinessException.class, () -> service.consumeTokenIdempotent(" ", 1, "k"));
        assertThrows(BusinessException.class, () -> service.consumeTokenIdempotent("u1", 1, " "));
        verifyNoInteractions(redis);
    }

    @Test
    void statsHandlesNullAggregateRowsAsZero() {
        doReturn(2L).when(service).count();
        doReturn(null).when(service).getMap(any());
        doReturn(1L).when(service).count(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        Map<String, Object> stats = service.getStats();
        assertEquals(2L, stats.get("totalUsers"));
        assertEquals(BigDecimal.ZERO, stats.get("totalRecharge"));
        assertEquals(0L, stats.get("totalTokens"));
    }
}
