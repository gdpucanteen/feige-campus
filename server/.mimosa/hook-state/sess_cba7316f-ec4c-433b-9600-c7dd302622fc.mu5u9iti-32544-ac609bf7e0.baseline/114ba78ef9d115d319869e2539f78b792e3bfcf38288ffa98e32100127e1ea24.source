package com.feige.service;

import com.feige.service.domain.user.service.impl.CheckInService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.mockito.Answers;
import org.mockito.MockedStatic;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * CheckInService.getCheckInStreak 剩余分支：今日未签跳过、跨月续签
 */
class CheckInCoverage2Test {

    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> values;
    private CheckInService service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = new CheckInService(redis);
        lenient().when(redis.opsForValue()).thenReturn(values);
    }

    @Test
    void streak_todayUnchecked_skipsTodayThenCounts() {
        // 今天没签 → 跳过 i=D-1；前一天签了 → streak=1；再前一天没签 → break
        when(values.getBit(anyString(), anyLong())).thenAnswer(inv -> {
            long bit = inv.getArgument(1);
            return bit == LocalDate.now().getDayOfMonth() - 2; // 仅前一天为 true
        });
        assertEquals(1, service.getCheckInStreak("u1"));
    }

    @Test
    void streak_continuousSameMonth() {
        when(values.getBit(anyString(), anyLong())).thenAnswer(inv -> {
            long bit = inv.getArgument(1);
            return bit >= LocalDate.now().getDayOfMonth() - 4; // 含今天在内的连续 4 天
        });
        assertEquals(4, service.getCheckInStreak("u1"));
    }

    @Test
    void streak_crossMonth_extendsFromLastMonth() {
        LocalDate sep1 = LocalDate.of(2026, 9, 1); // 在 static mock 之外求值
        // 本月 1 日未签 → streak=0 → 查上月：8/31、8/30 签了，8/29 没签 → streak=2
        when(values.getBit(anyString(), anyLong())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            long bit = inv.getArgument(1);
            if (key.contains("202608")) return bit >= 29; // 8/30、8/31 (bit 29、30)
            return false;
        });
        try (MockedStatic<LocalDate> ls = mockStatic(LocalDate.class,
                withSettings().defaultAnswer(Answers.CALLS_REAL_METHODS))) {
            ls.when(LocalDate::now).thenReturn(sep1);
            // BUG-11修复: CheckInService 统一使用 Asia/Shanghai 时区，需一并打桩带 ZoneId 的重载
            ls.when(() -> LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))).thenReturn(sep1);
            assertEquals(2, service.getCheckInStreak("u1"));
        }
    }
}
