package com.feige.service.domain.social.service;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * P1-5: 每日任务中心
 *
 * 设计：
 * - 任务定义代码内配置（进度阈值/奖励），无需建表
 * - 进度计数: Redis INCR feige:task:cnt:{userId}:{yyyyMMdd}:{code}，TTL 48h 自然过期
 * - 领取记录: Redis Set feige:task:claimed:{userId}:{yyyyMMdd}，TTL 48h
 * - 发奖: ScoreRecordService.addScore(actionType=10 任务奖励, relatedId=code:日期)，
 *   actionType 10 不在积分规则表/DAILY 幂等集合内，分值由任务配置传入且天然幂等
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaskProgressService {

    private final StringRedisTemplate redisTemplate;
    private final ScoreRecordService scoreRecordService;

    /** 任务代码 */
    public static final String TASK_POST = "POST_DAILY";
    public static final String TASK_COMMENT = "COMMENT_DAILY";
    public static final String TASK_LIKE = "LIKE_DAILY";
    public static final String TASK_SHARE = "SHARE_DAILY";

    /** 任务配置: code → [目标次数, 奖励积分] */
    private static final Map<String, int[]> TASKS = Map.of(
            TASK_POST, new int[]{1, 10},
            TASK_COMMENT, new int[]{3, 8},
            TASK_LIKE, new int[]{5, 5},
            TASK_SHARE, new int[]{1, 5}
    );

    private static final Duration RETENTION = Duration.ofHours(48);
    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** 行为埋点 — 业务动作发生时调用，进度 +1 */
    public void track(String userId, String taskCode) {
        if (userId == null || userId.isEmpty() || !TASKS.containsKey(taskCode)) {
            return;
        }
        try {
            String key = countKey(userId, taskCode);
            Long count = redisTemplate.opsForValue().increment(key);
            if (count != null && count == 1) {
                redisTemplate.expire(key, RETENTION);
            }
        } catch (Exception e) {
            log.warn("任务进度计数失败: userId={}, code={}, error={}", userId, taskCode, e.getMessage());
        }
    }

    /** 每日任务列表（含进度/领取状态） */
    public List<Map<String, Object>> getDailyTasks(String userId) {
        String day = today();
        List<Map<String, Object>> result = new ArrayList<>(TASKS.size());
        Set<String> claimed = claimedSet(userId, day);
        for (Map.Entry<String, int[]> entry : TASKS.entrySet()) {
            String code = entry.getKey();
            int target = entry.getValue()[0];
            int reward = entry.getValue()[1];
            Map<String, Object> row = new java.util.HashMap<>();
            row.put("code", code);
            row.put("target", target);
            row.put("reward", reward);
            row.put("progress", getProgress(userId, code, day));
            row.put("claimed", claimed.contains(code));
            result.add(row);
        }
        return result;
    }

    /** 领取任务奖励 — 达标且未领才发分 */
    public int claim(String userId, String taskCode) {
        int[] conf = TASKS.get(taskCode);
        if (conf == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "未知任务");
        }
        String day = today();
        Set<String> claimed = claimedSet(userId, day);
        if (claimed.contains(taskCode)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "今日已领取该任务奖励");
        }
        if (getProgress(userId, taskCode, day) < conf[0]) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "任务还未完成");
        }
        // 发奖（relatedId 带日期，天然幂等）
        scoreRecordService.addScore(userId, 10, taskCode + ":" + day, conf[1]);
        try {
            redisTemplate.opsForSet().add(claimedKey(userId, day), taskCode);
            redisTemplate.expire(claimedKey(userId, day), RETENTION);
        } catch (Exception e) {
            log.error("任务领取记录失败(积分已发): userId={}, code={}, error={}", userId, taskCode, e.getMessage());
        }
        log.info("任务奖励发放: userId={}, code={}, score={}", userId, taskCode, conf[1]);
        return conf[1];
    }

    private long getProgress(String userId, String taskCode, String day) {
        try {
            String v = redisTemplate.opsForValue().get(countKey(userId, taskCode, day));
            return v != null ? Long.parseLong(v) : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private Set<String> claimedSet(String userId, String day) {
        try {
            Set<String> members = redisTemplate.opsForSet().members(claimedKey(userId, day));
            return members != null ? members : Set.of();
        } catch (Exception e) {
            return Set.of();
        }
    }

    private String today() {
        return LocalDate.now().format(DAY_FMT);
    }

    private String countKey(String userId, String taskCode) {
        return countKey(userId, taskCode, today());
    }

    private String countKey(String userId, String taskCode, String day) {
        return "feige:task:cnt:" + userId + ":" + day + ":" + taskCode;
    }

    private String claimedKey(String userId, String day) {
        return "feige:task:claimed:" + userId + ":" + day;
    }
}
