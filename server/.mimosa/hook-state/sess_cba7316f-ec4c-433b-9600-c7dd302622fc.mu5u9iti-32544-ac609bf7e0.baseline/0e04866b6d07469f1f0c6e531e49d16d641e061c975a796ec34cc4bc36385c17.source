package com.feige.service;

import com.feige.service.domain.user.service.impl.CheckInService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.DefaultTypedTuple;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.ZSetOperations;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CheckInServiceTest {
    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> values;
    @Mock private ZSetOperations<String, String> zsets;
    private CheckInService service;

    @BeforeEach
    void setUp() {
        service = new CheckInService(redis);
        lenient().when(redis.opsForValue()).thenReturn(values);
        lenient().when(redis.opsForZSet()).thenReturn(zsets);
    }

    @Test
    void checkInReturnsZeroForDuplicateAndAwardsPointsForNewDay() {
        // BUG-11修复: SETBIT 原子返回旧位值 — 旧位为 true 表示今天已签过，直接返回 0
        when(values.setBit(anyString(), anyLong(), eq(true))).thenReturn(true);
        assertEquals(0, service.checkIn("u1"));
        verify(zsets, org.mockito.Mockito.never()).incrementScore(anyString(), anyString(), anyDouble());

        // 旧位为 false 表示今日首次签到 → 计算连续天数并发分
        when(values.setBit(anyString(), anyLong(), eq(true))).thenReturn(false);
        when(values.getBit(anyString(), anyLong())).thenReturn(true);
        when(zsets.incrementScore(anyString(), eq("u1"), anyDouble())).thenReturn(1D);
        assertTrue(service.checkIn("u1") > 0);
        verify(values, org.mockito.Mockito.times(2)).setBit(anyString(), anyLong(), eq(true));
        verify(redis, org.mockito.Mockito.times(2)).expire(anyString(), any());
        verify(zsets).add(anyString(), eq("u1"), anyDouble());
    }

    @Test
    void streakAndMonthlyCountStopAtFirstGapAndExposeTodayState() {
        when(values.getBit(anyString(), anyLong())).thenReturn(false, true, true, false);
        assertEquals(2, service.getCheckInStreak("u1"));

        when(values.getBit(anyString(), anyLong())).thenReturn(true);
        assertTrue(service.hasCheckedInToday("u1"));

        when(values.getBit(anyString(), anyLong())).thenReturn(true, false, true, false);
        int count = service.getMonthCheckInCount("u1");
        assertTrue(count >= 1);

        when(values.getBit(anyString(), anyLong())).thenReturn(false);
        assertFalse(service.hasCheckedInToday("u1"));
    }

    @Test
    void leaderboardReturnsEmptyForNoScoresAndRanksTypedTuples() {
        when(zsets.reverseRangeWithScores("leaderboard:scores", 0, 2)).thenReturn(null);
        assertTrue(service.getScoreLeaderboard(3).isEmpty());

        Set<ZSetOperations.TypedTuple<String>> tuples = new LinkedHashSet<>();
        tuples.add(new DefaultTypedTuple<>("u1", 10D));
        tuples.add(new DefaultTypedTuple<>("u2", 8D));
        when(zsets.reverseRangeWithScores("leaderboard:scores", 0, 1)).thenReturn(tuples);
        List<java.util.Map<String, Object>> result = service.getScoreLeaderboard(2);
        assertEquals(2, result.size());
        assertEquals("u1", result.get(0).get("userId"));
        assertEquals(1, result.get(0).get("rank"));
        assertEquals(2, result.get(1).get("rank"));
    }
}
