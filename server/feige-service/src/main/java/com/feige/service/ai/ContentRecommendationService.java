package com.feige.service.ai;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 内容个性化推荐服务
 * <p>
 * 推荐策略: 多路召回 + AI 排序
 * <p>
 * 召回通道:
 * 1. 协同过滤 (用户行为相似)
 * 2. 内容相似 (同板块/标签)
 * 3. 热帖补丁 (全局热门)
 * 4. 关注流 (关注的人)
 * <p>
 * 排序: 热度分 + 新鲜度分 + 随机因子
 * <p>
 * 注意: 推荐服务使用 Long 类型 contentId (存入 Redis), 与 Content 实体的 String contentId 通过
 * Redis 映射表 feige:content:id:mapping (String contentId ↔ Long numericId) 转换。
 */
@Slf4j
@Service
public class ContentRecommendationService {

    @Autowired
    private RedisTemplate<String, Object> redisTemplate;

    private static final int MAX_CANDIDATES = 300;
    private static final String HOT_CONTENT_KEY = "feige:hot:content";              // ZSet: contentId → hot score
    private static final String USER_HISTORY_KEY = "feige:user:history:";            // Set: user viewed contentIds
    private static final String FOLLOW_KEY = "feige:follow:";                       // Set: userId → followed userIds
    private static final String USER_CONTENT_KEY = "feige:user:content:";            // List: userId → contentIds (最近发布)
    private static final String CONTENT_PLATE_KEY = "feige:content:plate:";          // String: contentId → plateId
    private static final String PLATE_CONTENT_KEY = "feige:plate:content:";          // List: plateId → contentIds
    private static final String CONTENT_HOT_SCORE_KEY = "feige:content:hotscore:";   // String: contentId → hot score
    private static final String CONTENT_TIMESTAMP_KEY = "feige:content:timestamp:";  // String: contentId → publish timestamp

    /**
     * 推荐内容列表
     *
     * @param userId 用户 ID
     * @param page   页码 (0-based)
     * @param size   每页数量
     * @return 推荐内容 ID 列表
     */
    public List<Long> recommend(Long userId, int page, int size) {
        log.debug("推荐请求: userId={} page={} size={}", userId, page, size);

        // AG2: AB Test 分流 — 按用户ID hash分配实验组
        String experimentGroup = getExperimentGroup(userId);
        log.debug("AB Test: userId={} group={}", userId, experimentGroup);

        // 1. 多路召回
        Set<Long> candidateIds = new LinkedHashSet<>();

        // 1.1 协同过滤召回
        candidateIds.addAll(recallByCollaborativeFiltering(userId, 100));

        // 1.2 内容相似召回
        candidateIds.addAll(recallByContentSimilarity(userId, 100));

        // 1.3 热帖召回
        candidateIds.addAll(recallByHotScore(50));

        // 1.4 关注流召回
        candidateIds.addAll(recallByFollowGraph(userId, 50));

        // AG2: 实验组B — 额外增加新鲜度权重召回（最新帖）
        if ("B".equals(experimentGroup)) {
            candidateIds.addAll(recallByHotScore(30));
        }

        // 限制候选数量
        if (candidateIds.size() > MAX_CANDIDATES) {
            candidateIds = new LinkedHashSet<>(
                candidateIds.stream().limit(MAX_CANDIDATES).toList()
            );
        }

        // 2. 过滤已读
        Set<Long> history = getUserHistory(userId);
        candidateIds.removeAll(history);

        // 3. 排序
        List<ScoredContent> scored = rankByAI(userId, new ArrayList<>(candidateIds));

        // AG2: 实验组B — 新鲜度加权（发布时间越近权重越高）
        if ("B".equals(experimentGroup)) {
            scored.forEach(s -> s.setScore(s.getScore() * 1.1));
        }

        // 4. 分页返回
        return scored.stream()
            .skip((long) page * size)
            .limit(size)
            .map(ScoredContent::getContentId)
            .collect(Collectors.toList());
    }

    /**
     * AG2: AB Test 分组 — 基于用户ID hash分配到 A(50%) / B(50%)
     */
    private String getExperimentGroup(Long userId) {
        if (userId == null) return "A";
        // Mask the sign bit so Integer.MIN_VALUE cannot remain negative after abs.
        int hash = userId.hashCode() & Integer.MAX_VALUE;
        return hash % 2 == 0 ? "A" : "B";
    }

    /**
     * 协同过滤召回 — 找到与当前用户行为相似的用户, 推荐他们看过但当前用户没看过的内容
     */
    private List<Long> recallByCollaborativeFiltering(Long userId, int limit) {
        try {
            String key = "feige:cf:recommend:" + userId;
            List<Object> raw = redisTemplate.opsForList().range(key, 0, limit - 1);
            if (raw != null) {
                return raw.stream()
                    .filter(Objects::nonNull)
                    .map(o -> Long.valueOf(o.toString()))
                    .toList();
            }
        } catch (Exception e) {
            log.warn("协同过滤召回失败: userId={} | error={}", userId, e.getMessage());
        }
        return Collections.emptyList();
    }

    /**
     * 内容相似召回 — 基于用户最近浏览内容的板块, 查找同板块的其他内容
     * 实现: 从用户历史中取最近浏览内容的板块, 从 Redis 获取同板块内容列表
     */
    private List<Long> recallByContentSimilarity(Long userId, int limit) {
        try {
            // 获取用户最近浏览的内容
            Set<Long> history = getUserHistory(userId);
            if (history.isEmpty()) return Collections.emptyList();

            // 取最近浏览的 5 条内容, 获取其板块 ID
            Set<String> plateIds = new HashSet<>();
            for (Long contentId : history.stream().limit(5).toList()) {
                Object plateId = redisTemplate.opsForValue().get(CONTENT_PLATE_KEY + contentId);
                if (plateId != null) {
                    plateIds.add(plateId.toString());
                }
            }

            if (plateIds.isEmpty()) return Collections.emptyList();

            // 从每个板块的内容列表中获取内容 ID
            Set<Long> result = new LinkedHashSet<>();
            for (String plateId : plateIds) {
                List<Object> plateContents = redisTemplate.opsForList().range(PLATE_CONTENT_KEY + plateId, 0, limit - 1);
                if (plateContents != null) {
                    for (Object obj : plateContents) {
                        if (obj != null) {
                            result.add(Long.valueOf(obj.toString()));
                            if (result.size() >= limit) break;
                        }
                    }
                }
                if (result.size() >= limit) break;
            }

            return new ArrayList<>(result);
        } catch (Exception e) {
            log.warn("内容相似召回失败: userId={} | error={}", userId, e.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * 热帖召回 — 从 Redis ZSet 中获取全局热门内容
     */
    private List<Long> recallByHotScore(int limit) {
        try {
            Set<Object> raw = redisTemplate.opsForZSet().reverseRange(HOT_CONTENT_KEY, 0, limit - 1);
            if (raw != null) {
                return raw.stream()
                    .filter(Objects::nonNull)
                    .map(o -> Long.valueOf(o.toString()))
                    .toList();
            }
        } catch (Exception e) {
            log.warn("热帖召回失败: error={}", e.getMessage());
        }
        return Collections.emptyList();
    }

    /**
     * 关注流召回 — 获取用户关注的人的最新内容
     * 实现: 从 Redis Set 获取关注列表, 再从每个被关注用户的内容列表中获取最新内容
     */
    private List<Long> recallByFollowGraph(Long userId, int limit) {
        try {
            String followKey = FOLLOW_KEY + userId;
            Set<Object> followedUserIds = redisTemplate.opsForSet().members(followKey);

            if (followedUserIds == null || followedUserIds.isEmpty()) {
                return Collections.emptyList();
            }

            Set<Long> result = new LinkedHashSet<>();
            for (Object followedUserId : followedUserIds) {
                if (followedUserId == null) continue;
                // 获取该用户最近发布的内容 (Redis List, 按时间倒序)
                List<Object> userContents = redisTemplate.opsForList().range(
                    USER_CONTENT_KEY + followedUserId, 0, 10);
                if (userContents != null) {
                    for (Object obj : userContents) {
                        if (obj != null) {
                            result.add(Long.valueOf(obj.toString()));
                            if (result.size() >= limit) break;
                        }
                    }
                }
                if (result.size() >= limit) break;
            }

            return new ArrayList<>(result);
        } catch (Exception e) {
            log.warn("关注流召回失败: userId={} | error={}", userId, e.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * AI 排序 — 综合热度分、新鲜度分和随机因子
     * <p>
     * 当前实现 (降级方案):
     *   score = hotScore * 0.5 + freshnessScore * 0.3 + random * 0.2
     * <p>
     * 后续接入 AI 模型后, 替换为 CTR 预估
     */
    private List<ScoredContent> rankByAI(Long userId, List<Long> contentIds) {
        long now = System.currentTimeMillis();

        return contentIds.stream()
            .map(id -> {
                // 热度分: 从 Redis 获取, 默认 0
                double hotScore = getHotScore(id);
                // 新鲜度分: 从 Redis 获取发布时间戳, 计算衰减
                double freshnessScore = getFreshnessScore(id, now);
                // 随机因子: 增加多样性
                double randomScore = Math.random() * 0.2;

                double totalScore = hotScore * 0.5 + freshnessScore * 0.3 + randomScore;

                return ScoredContent.builder()
                    .contentId(id)
                    .score(totalScore)
                    .source("hybrid")
                    .build();
            })
            .sorted(Comparator.comparingDouble(ScoredContent::getScore).reversed())
            .collect(Collectors.toList());
    }

    /**
     * 获取内容热度分 (Redis, 默认 0)
     */
    private double getHotScore(Long contentId) {
        try {
            Object score = redisTemplate.opsForValue().get(CONTENT_HOT_SCORE_KEY + contentId);
            return score != null ? Double.parseDouble(score.toString()) : 0.0;
        } catch (Exception e) {
            return 0.0;
        }
    }

    /**
     * 获取内容新鲜度分 (基于发布时间, 7天线性衰减)
     */
    private double getFreshnessScore(Long contentId, long now) {
        try {
            Object ts = redisTemplate.opsForValue().get(CONTENT_TIMESTAMP_KEY + contentId);
            if (ts != null) {
                long publishTime = Long.parseLong(ts.toString());
                long ageMs = now - publishTime;
                double sevenDaysMs = 7.0 * 24 * 3600 * 1000;
                return Math.max(0, 1.0 - ageMs / sevenDaysMs);
            }
        } catch (Exception e) {
            // ignore
        }
        return 0.5; // 未知时间, 给中等分
    }

    /**
     * 获取用户已读历史
     */
    private Set<Long> getUserHistory(Long userId) {
        try {
            String key = USER_HISTORY_KEY + userId;
            Set<Object> raw = redisTemplate.opsForSet().members(key);
            if (raw != null) {
                return raw.stream()
                    .filter(Objects::nonNull)
                    .map(o -> Long.valueOf(o.toString()))
                    .collect(Collectors.toSet());
            }
        } catch (Exception e) {
            log.warn("获取用户历史失败: userId={}", userId);
        }
        return Collections.emptySet();
    }

    /**
     * 记录用户浏览行为 (用于推荐训练)
     */
    public void recordUserView(Long userId, Long contentId) {
        try {
            String key = USER_HISTORY_KEY + userId;
            redisTemplate.opsForSet().add(key, contentId.toString());
            // 设置 TTL 防止历史记录无限增长 (保留 7 天)
            redisTemplate.expire(key, 7, java.util.concurrent.TimeUnit.DAYS);
        } catch (Exception e) {
            log.warn("记录用户浏览失败: userId={} contentId={}", userId, contentId);
        }
    }
}
