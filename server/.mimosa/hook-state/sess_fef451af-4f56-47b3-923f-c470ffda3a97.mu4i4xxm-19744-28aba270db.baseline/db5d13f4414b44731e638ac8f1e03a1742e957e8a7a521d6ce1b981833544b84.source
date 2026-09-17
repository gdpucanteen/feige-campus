package com.feige.service.domain.content.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * P1-10: 帖子表情回应（Discourse 式多 emoji 回应）
 *
 * 存储（Redis Hash，TTL 30 天）:
 * - feige:reaction:user:{contentId}: field=userId → value=emoji（我的回应）
 * - feige:reaction:cnt:{contentId}:  field=emoji  → value=count（各表情计数）
 *
 * toggle 语义: 同表情再点=取消；换表情=迁移计数。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReactionService {

    private final StringRedisTemplate redisTemplate;

    /** 支持的表情集合 */
    public static final String[] ALLOWED = {"👍", "❤️", "😂", "😮", "😢", "🔥"};

    private static final Duration RETENTION = Duration.ofDays(30);

    /**
     * 切换表情回应。返回 null 表示已取消，否则返回当前生效的表情。
     */
    public String toggle(String contentId, String userId, String emoji) {
        if (!isAllowed(emoji)) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "不支持的表情");
        }
        String userKey = userKey(contentId);
        String cntKey = cntKey(contentId);
        Object previous = redisTemplate.opsForHash().get(userKey, userId);

        if (emoji.equals(previous)) {
            // 同表情再点 = 取消
            redisTemplate.opsForHash().delete(userKey, userId);
            decrement(cntKey, emoji);
            return null;
        }
        if (previous != null) {
            // 换表情 = 旧表情计数-1
            decrement(cntKey, String.valueOf(previous));
        }
        redisTemplate.opsForHash().put(userKey, userId, emoji);
        increment(cntKey, emoji);
        return emoji;
    }

    /** 回应汇总：各表情计数 + 当前用户的选择 */
    public Map<String, Object> summary(String contentId, String userId) {
        Map<String, Object> result = new HashMap<>();
        Map<Object, Object> counts = redisTemplate.opsForHash().entries(cntKey(contentId));
        Map<String, Long> counters = new HashMap<>();
        long total = 0;
        for (String emoji : ALLOWED) {
            long c = counts.get(emoji) != null ? Long.parseLong(String.valueOf(counts.get(emoji))) : 0;
            counters.put(emoji, c);
            total += c;
        }
        result.put("counts", counters);
        result.put("total", total);
        if (userId != null && !userId.isEmpty()) {
            Object mine = redisTemplate.opsForHash().get(userKey(contentId), userId);
            result.put("mine", mine != null ? String.valueOf(mine) : null);
        } else {
            result.put("mine", null);
        }
        return result;
    }

    private boolean isAllowed(String emoji) {
        if (emoji == null) return false;
        for (String a : ALLOWED) {
            if (a.equals(emoji)) return true;
        }
        return false;
    }

    private void increment(String cntKey, String emoji) {
        redisTemplate.opsForHash().increment(cntKey, emoji, 1);
        redisTemplate.expire(cntKey, RETENTION);
        redisTemplate.expire(userKeyOf(cntKey), RETENTION);
    }

    private void decrement(String cntKey, String emoji) {
        Long v = redisTemplate.opsForHash().increment(cntKey, emoji, -1);
        if (v != null && v <= 0) {
            redisTemplate.opsForHash().delete(cntKey, emoji);
        }
    }

    private String userKey(String contentId) {
        return "feige:reaction:user:" + contentId;
    }

    private String cntKey(String contentId) {
        return "feige:reaction:cnt:" + contentId;
    }

    private String userKeyOf(String cntKey) {
        return cntKey.replace("feige:reaction:cnt:", "feige:reaction:user:");
    }
}
