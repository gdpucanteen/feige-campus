package com.feige.service.domain.user.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * Z2: 用户签到服务 — Redis Bitmap + Sorted Set 排行榜
 *
 * 设计:
 * 1. 签到记录: Redis Bitmap (key=user:checkin:yyyyMM:userId, bit=day-1)
 * 2. 连续签到: 从当天往前查连续为1的bit数
 * 3. 积分排行榜: Redis Sorted Set (key=leaderboard:scores, member=userId, score=积分)
 * 4. 今日签到排行榜: Redis Sorted Set (key=leaderboard:today, member=userId, score=签到时间戳)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CheckInService {

    private final StringRedisTemplate redisTemplate;

    // BUG-11修复: 与 SignServiceImpl 统一使用 Asia/Shanghai 时区，
    // 避免容器为 UTC 时两套签到系统的"当天"边界不一致
    private static final java.time.ZoneId ZONE_SHANGHAI = java.time.ZoneId.of("Asia/Shanghai");

    private static final DateTimeFormatter MONTH_FMT = DateTimeFormatter.ofPattern("yyyyMM");
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");

    // 签到奖励: 连续天数 -> 积分
    private static final int[] BONUS = {1, 2, 3, 5, 5, 5, 10}; // 第1天1分, 第7天10分

    /**
     * 用户签到
     * @return 签到获得的积分 (0表示今天已签过)
     */
    public int checkIn(String userId) {
        String today = LocalDate.now(ZONE_SHANGHAI).format(DATE_FMT);
        String monthKey = "user:checkin:" + LocalDate.now(ZONE_SHANGHAI).format(MONTH_FMT) + ":" + userId;
        int dayOfMonth = LocalDate.now(ZONE_SHANGHAI).getDayOfMonth();
        int bitIndex = dayOfMonth - 1;

        // BUG-11修复: SETBIT 原子返回旧位值，天然判重。
        // 原实现 getBit→setBit 两步非原子，并发双击两次都通过检查、都加分。
        Boolean alreadyChecked = redisTemplate.opsForValue().setBit(monthKey, bitIndex, true);
        if (Boolean.TRUE.equals(alreadyChecked)) {
            return 0;
        }

        // 设置过期时间（下月初过期）
        redisTemplate.expire(monthKey, Duration.ofDays(35));

        // 计算连续签到天数
        int streak = getCheckInStreak(userId);

        // 计算获得积分
        int points = BONUS[Math.min(streak - 1, BONUS.length - 1)];

        // 更新积分排行榜
        redisTemplate.opsForZSet().incrementScore("leaderboard:scores", userId, points);

        // 记录今日签到（用于今日排行榜）
        long now = System.currentTimeMillis();
        redisTemplate.opsForZSet().add("leaderboard:today:" + today, userId, now);
        redisTemplate.expire("leaderboard:today:" + today, Duration.ofDays(3));

        log.info("用户签到成功: userId={}, streak={}, points={}", userId, streak, points);
        return points;
    }

    /**
     * 获取连续签到天数
     */
    public int getCheckInStreak(String userId) {
        String monthKey = "user:checkin:" + LocalDate.now(ZONE_SHANGHAI).format(MONTH_FMT) + ":" + userId;
        int dayOfMonth = LocalDate.now(ZONE_SHANGHAI).getDayOfMonth();
        int streak = 0;

        // 从今天往前查
        for (int i = dayOfMonth - 1; i >= 0; i--) {
            Boolean checked = redisTemplate.opsForValue().getBit(monthKey, i);
            if (Boolean.TRUE.equals(checked)) {
                streak++;
            } else {
                // 如果今天还没签，跳过今天继续往前查
                if (i == dayOfMonth - 1) continue;
                break;
            }
        }

        // 如果跨月，查上个月最后几天
        if (dayOfMonth <= 1 && streak <= 1) {
            LocalDate lastMonth = LocalDate.now(ZONE_SHANGHAI).minusMonths(1);
            String lastMonthKey = "user:checkin:" + lastMonth.format(MONTH_FMT) + ":" + userId;
            int lastDay = lastMonth.lengthOfMonth();
            for (int i = lastDay - 1; i >= 0; i--) {
                Boolean checked = redisTemplate.opsForValue().getBit(lastMonthKey, i);
                if (Boolean.TRUE.equals(checked)) {
                    streak++;
                } else {
                    break;
                }
            }
        }

        return streak;
    }

    /**
     * 今天是否已签到
     */
    public boolean hasCheckedInToday(String userId) {
        String monthKey = "user:checkin:" + LocalDate.now(ZONE_SHANGHAI).format(MONTH_FMT) + ":" + userId;
        int bitIndex = LocalDate.now(ZONE_SHANGHAI).getDayOfMonth() - 1;
        return Boolean.TRUE.equals(redisTemplate.opsForValue().getBit(monthKey, bitIndex));
    }

    /**
     * 获取本月签到天数
     */
    public int getMonthCheckInCount(String userId) {
        String monthKey = "user:checkin:" + LocalDate.now(ZONE_SHANGHAI).format(MONTH_FMT) + ":" + userId;
        int dayOfMonth = LocalDate.now(ZONE_SHANGHAI).getDayOfMonth();
        int count = 0;
        for (int i = 0; i < dayOfMonth; i++) {
            if (Boolean.TRUE.equals(redisTemplate.opsForValue().getBit(monthKey, i))) {
                count++;
            }
        }
        return count;
    }

    /**
     * 获取积分排行榜 Top N
     */
    public java.util.List<java.util.Map<String, Object>> getScoreLeaderboard(int topN) {
        var scores = redisTemplate.opsForZSet().reverseRangeWithScores("leaderboard:scores", 0, topN - 1);
        if (scores == null || scores.isEmpty()) return java.util.Collections.emptyList();

        java.util.List<java.util.Map<String, Object>> result = new java.util.ArrayList<>();
        int rank = 1;
        java.util.Iterator<org.springframework.data.redis.core.ZSetOperations.TypedTuple<String>> iter = scores.iterator();
        while (iter.hasNext()) {
            org.springframework.data.redis.core.ZSetOperations.TypedTuple<String> tuple = iter.next();
            java.util.Map<String, Object> entry = new java.util.HashMap<>();
            entry.put("userId", tuple.getValue());
            entry.put("score", tuple.getScore());
            entry.put("rank", rank++);
            result.add(entry);
        }
        return result;
    }
}
