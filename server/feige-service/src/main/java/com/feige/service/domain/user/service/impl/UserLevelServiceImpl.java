package com.feige.service.domain.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.service.domain.user.entity.Badge;
import com.feige.service.domain.user.entity.UserBadge;
import com.feige.service.domain.user.entity.UserLevel;
import com.feige.service.domain.user.mapper.BadgeMapper;
import com.feige.service.domain.user.mapper.UserBadgeMapper;
import com.feige.service.domain.user.mapper.UserLevelMapper;
import com.feige.service.domain.user.service.UserLevelService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

/**
 * P2-11: 用户等级服务实现
 *
 * 等级体系说明:
 * - 成长值独立于积分(scores)，由发帖/评论/被赞/签到等加权累计
 * - 等级共10级，对应贴吧式头衔
 * - 每级所需成长值递增
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserLevelServiceImpl extends ServiceImpl<UserLevelMapper, UserLevel> implements UserLevelService {

    private final BadgeMapper badgeMapper;
    private final UserBadgeMapper userBadgeMapper;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    /**
     * 等级配置: level -> [所需成长值, 头衔]
     */
    private static final int[][] LEVEL_CONFIG = {
        // {minGrowth, level}
        {0,     1},   // Lv1  萌新
        {100,   2},   // Lv2  水客
        {300,   3},   // Lv3  常客
        {600,   4},   // Lv4  活跃
        {1000,  5},   // Lv5  铁杆
        {1800,  6},   // Lv6  资深
        {3000,  7},   // Lv7  元老
        {5000,  8},   // Lv8  传奇
        {8000,  9},   // Lv9  大佬
        {12000, 10}   // Lv10 校园之星
    };

    private static final String[] LEVEL_TITLES = {
        "萌新", "水客", "常客", "活跃", "铁杆",
        "资深", "元老", "传奇", "大佬", "校园之星"
    };

    /**
     * 成长值获取规则
     */
    private static final Map<String, Integer> GROWTH_RULES = Map.of(
        "post",     5,   // 发帖 +5成长值
        "comment",  2,   // 评论 +2成长值
        "liked",    1,   // 被赞 +1成长值
        "signin",   3    // 签到 +3成长值
    );

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void initUserLevel(String userId) {
        UserLevel existing = getById(userId);
        if (existing != null) {
            return;
        }
        UserLevel level = new UserLevel();
        level.setUserId(userId);
        level.setGrowthValue(0);
        level.setLevel(1);
        level.setTotalPosts(0);
        level.setTotalComments(0);
        level.setTotalLiked(0);
        level.setTotalSigninDays(0);
        level.setCreateTime(LocalDateTime.now());
        level.setUpdateTime(LocalDateTime.now());
        save(level);
        log.info("初始化用户等级: userId={}", userId);
    }

    @Override
    public UserLevel getOrCreate(String userId) {
        UserLevel level = getById(userId);
        if (level == null) {
            initUserLevel(userId);
            level = getById(userId);
        }
        return level;
    }

    /**
     * 成长值/统计变更统一入口（DIMC-08修复 A-6: 已放开负号白名单）。
     * <p>
     * 正向: growthDelta>0 / statDelta>0（发帖+5/"post"+1、评论+2/"comment"+1、被赞+1/"liked"+1、签到+3/"signin"+1）。
     * 负向: 删除/撤销路径传负值同步递减，与正向严格对称 —
     * <ul>
     *   <li>删帖: addGrowth(userId, -5, "post", -1)（content 域删帖路径接线）</li>
     *   <li>删评: addGrowth(userId, -2, "comment", -1)（content 域删评路径接线）</li>
     *   <li>取消被赞: addGrowth(authorId, -1, "liked", -1)（点赞取消路径接线）</li>
     * </ul>
     * 全部列以 GREATEST(0, ...) 为地板，重复撤销/并发撤销不会把计数打成负数；
     * 等级列本身保持"CAS 只升不降"的显式设计（负向只回退 growth_value 与 total_* 统计，
     * 不降级头衔）。growth_value/total_signin_days 同时兼具"累计台账"语义，
     * 长期漂移由 reconcileUserTotalsFromFactSource 周期对账兜底。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addGrowth(String userId, int growthDelta, String statType, int statDelta) {
        // DIMC-08修复(A-6): 原守卫 growthDelta<=0 && statDelta<=0 直接 return 阻断了
        // 全负向调用（删帖/删评/取消点赞的递减通道），现仅拦截零增量
        if (growthDelta == 0 && statDelta == 0) {
            return;
        }

        // 确保等级记录存在（不存在则初始化）
        // BUG-13修复: 不再用该快照计算等级，等级以更新后的 DB 成长值为准
        getOrCreate(userId);

        // 原子更新成长值和统计字段
        LambdaUpdateWrapper<UserLevel> wrapper = new LambdaUpdateWrapper<>();
        wrapper.eq(UserLevel::getUserId, userId);

        if (growthDelta != 0) {
            // DIMC-08修复: GREATEST(0,...) 地板 — 正向对齐既有 CAS 口径，负向递减保底不为负
            wrapper.setSql("growth_value = GREATEST(0, growth_value + " + growthDelta + ")");
        }

        if (statDelta != 0 && statType != null) {
            switch (statType) {
                case "post" -> wrapper.setSql("total_posts = GREATEST(0, total_posts + " + statDelta + ")");
                case "comment" -> wrapper.setSql("total_comments = GREATEST(0, total_comments + " + statDelta + ")");
                case "liked" -> wrapper.setSql("total_liked = GREATEST(0, total_liked + " + statDelta + ")");
                case "signin" -> wrapper.setSql("total_signin_days = GREATEST(0, total_signin_days + " + statDelta + ")");
                default -> { /* ignore unknown stat */ }
            }
        }

        wrapper.set(UserLevel::getUpdateTime, LocalDateTime.now());
        boolean updated = update(wrapper);
        if (!updated) {
            log.warn("成长值更新失败: userId={}", userId);
            return;
        }

        // BUG-13修复: 等级计算改为两步原子化 ——
        // 1) 从 DB 重新读取累加后的最新成长值（原实现基于更新前快照，并发下等级滞留/错算）；
        // 2) CAS 只升不降（level < newLevel 才写入，防止并发慢事务把高等级覆盖回低等级）。
        UserLevel fresh = getById(userId);
        if (fresh != null) {
            int currentLevel = fresh.getLevel() != null ? fresh.getLevel() : 1;
            int newGrowth = fresh.getGrowthValue() != null ? fresh.getGrowthValue() : 0;
            int newLevel = calculateLevel(newGrowth);
            if (newLevel > currentLevel) {
                boolean promoted = update(new LambdaUpdateWrapper<UserLevel>()
                        .eq(UserLevel::getUserId, userId)
                        .lt(UserLevel::getLevel, newLevel)
                        .set(UserLevel::getLevel, newLevel)
                        .set(UserLevel::getUpdateTime, LocalDateTime.now()));
                if (promoted) {
                    log.info("用户升级: userId={}, {} -> Lv{} ({})", userId, currentLevel, newLevel, getLevelTitle(newLevel));
                }
            }
        }

        // 性能优化: 成长值变化时清除等级信息缓存
        redisTemplate.delete("feige:level:info:" + userId);

        // 检查勋章
        try {
            checkAndAwardBadges(userId);
        } catch (Exception e) {
            log.warn("勋章检查失败: userId={}, error={}", userId, e.getMessage());
        }
    }

    @Override
    public String getLevelTitle(int level) {
        if (level < 1 || level > 10) {
            return "萌新";
        }
        return LEVEL_TITLES[level - 1];
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, Object> getUserLevelInfo(String userId) {
        // 性能优化: Redis 缓存用户等级信息, TTL 5分钟
        String cacheKey = "feige:level:info:" + userId;
        try {
            String cached = redisTemplate.opsForValue().get(cacheKey);
            if (cached != null) {
                return objectMapper.readValue(cached, Map.class);
            }
        } catch (Exception e) {
            log.warn("读取等级缓存失败: {}", e.getMessage());
        }
        UserLevel level = getOrCreate(userId);
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("userId", userId);
        info.put("level", level.getLevel());
        info.put("levelTitle", getLevelTitle(level.getLevel()));
        info.put("growthValue", level.getGrowthValue());
        info.put("totalPosts", level.getTotalPosts());
        info.put("totalComments", level.getTotalComments());
        info.put("totalLiked", level.getTotalLiked());
        info.put("totalSigninDays", level.getTotalSigninDays());

        // 计算下一等级信息
        int currentLevel = level.getLevel();
        if (currentLevel < 10) {
            int nextLevelGrowth = LEVEL_CONFIG[currentLevel][0]; // 下一等级所需成长值
            int currentLevelGrowth = LEVEL_CONFIG[currentLevel - 1][0];
            int progress = level.getGrowthValue() - currentLevelGrowth;
            int range = nextLevelGrowth - currentLevelGrowth;
            info.put("nextLevel", currentLevel + 1);
            info.put("nextLevelTitle", getLevelTitle(currentLevel + 1));
            info.put("nextLevelGrowth", nextLevelGrowth);
            info.put("progressPercent", range > 0 ? Math.min(100, (progress * 100) / range) : 100);
        } else {
            info.put("nextLevel", null);
            info.put("progressPercent", 100);
        }

        // 写入缓存
        try {
            redisTemplate.opsForValue().set(cacheKey,
                    objectMapper.writeValueAsString(info), Duration.ofMinutes(5));
        } catch (Exception e) {
            log.warn("写入等级缓存失败: {}", e.getMessage());
        }
        return info;
    }

    @Override
    public void checkAndAwardBadges(String userId) {
        UserLevel level = getOrCreate(userId);
        if (level == null) return;

        // 检查发帖勋章
        autoAwardByCondition(userId, "post_count", level.getTotalPosts());
        // 检查评论勋章
        autoAwardByCondition(userId, "comment_count", level.getTotalComments());
        // 检查被赞勋章
        autoAwardByCondition(userId, "liked_count", level.getTotalLiked());
        // 检查签到勋章
        autoAwardByCondition(userId, "signin_days", level.getTotalSigninDays());
    }

    private void autoAwardByCondition(String userId, String conditionType, int currentValue) {
        // 查找该条件类型的启用勋章
        List<Badge> badges = badgeMapper.selectList(
                new LambdaQueryWrapper<Badge>()
                        .eq(Badge::getConditionType, conditionType)
                        .eq(Badge::getState, 0)
                        .le(Badge::getConditionValue, currentValue)
        );

        for (Badge badge : badges) {
            // 检查用户是否已获得
            Long count = userBadgeMapper.selectCount(
                    new LambdaQueryWrapper<UserBadge>()
                            .eq(UserBadge::getUserId, userId)
                            .eq(UserBadge::getBadgeId, badge.getId()));
            if (count == 0) {
                // 颁发勋章
                UserBadge userBadge = new UserBadge();
                userBadge.setUserId(userId);
                userBadge.setBadgeId(badge.getId());
                userBadge.setAwardedTime(LocalDateTime.now());
                userBadge.setCreateTime(LocalDateTime.now());
                userBadgeMapper.insert(userBadge);
                log.info("自动颁发勋章: userId={}, badge={}, condition={}/{})",
                        userId, badge.getName(), conditionType, currentValue);
            }
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> getLevelConfigs() {
        // 性能优化: 等级配置是静态数据, 缓存 1 小时
        String cacheKey = "feige:level:configs";
        try {
            String cached = redisTemplate.opsForValue().get(cacheKey);
            if (cached != null) {
                return objectMapper.readValue(cached, List.class);
            }
        } catch (Exception e) {
            log.warn("读取等级配置缓存失败: {}", e.getMessage());
        }
        List<Map<String, Object>> configs = new ArrayList<>();
        for (int i = 0; i < LEVEL_CONFIG.length; i++) {
            Map<String, Object> config = new LinkedHashMap<>();
            config.put("level", LEVEL_CONFIG[i][1]);
            config.put("minGrowth", LEVEL_CONFIG[i][0]);
            config.put("title", LEVEL_TITLES[i]);
            configs.add(config);
        }
        // 写入缓存
        try {
            redisTemplate.opsForValue().set(cacheKey,
                    objectMapper.writeValueAsString(configs), Duration.ofHours(1));
        } catch (Exception e) {
            log.warn("写入等级配置缓存失败: {}", e.getMessage());
        }
        return configs;
    }

    /**
     * 根据成长值计算等级
     */
    private int calculateLevel(int growth) {
        int level = 1;
        for (int i = LEVEL_CONFIG.length - 1; i >= 0; i--) {
            if (growth >= LEVEL_CONFIG[i][0]) {
                level = LEVEL_CONFIG[i][1];
                break;
            }
        }
        return level;
    }

    // ==================== DIMC-08: 成长档案统计对账 ====================

    /**
     * DIMC-08修复(dim-consistency A-6): total_posts/total_comments/total_liked 只增不减 —
     * 删帖/删评/取消被赞不回退，成长档案统计列与事实源单向偏离。
     * <p>
     * 本方法按事实源一次性对账回填（bbs_content / bbs_comment 均有 idx_userId 支撑）：
     * <ul>
     *   <li>total_posts = 该用户未下架(contentState&lt;&gt;3)且未删除(deleted=0)的帖子数</li>
     *   <li>total_comments = 该用户未删除(commentState&lt;&gt;3，删评置 3)且未删除(deleted=0)的评论数</li>
     *   <li>total_liked = 该用户有效帖子与评论的 standing 点赞(upNum)合计</li>
     * </ul>
     * growth_value/total_signin_days 属"累计台账"语义（签到/成长值发放无撤销事实源），不对账；
     * 等级列 CAS 只升不降的设计不变。单条原子 UPDATE，天然幂等；仅统计列变化时 DB 才真正写行
     * （update_time 由 ON UPDATE CURRENT_TIMESTAMP 随实际变更自动刷新）。
     * <p>
     * 与 addGrowth 负向通道（删帖/删评/取消被赞实时递减）互补：实时接线保证即时对称，
     * 本对账兜底任意遗漏与历史存量漂移。
     *
     * @return 实际发生变化的用户行数
     */
    @Override
    public int reconcileUserTotalsFromFactSource() {
        return baseMapper.update(null,
                new LambdaUpdateWrapper<UserLevel>()
                        .setSql("total_posts = (SELECT COUNT(*) FROM bbs_content c " +
                                "WHERE c.userId = bbs_user_level.user_id AND c.contentState <> 3 AND c.deleted = 0)")
                        .setSql("total_comments = (SELECT COUNT(*) FROM bbs_comment cm " +
                                "WHERE cm.userId = bbs_user_level.user_id AND cm.commentState <> 3 AND cm.deleted = 0)")
                        .setSql("total_liked = (SELECT COALESCE(SUM(c.upNum), 0) FROM bbs_content c " +
                                "WHERE c.userId = bbs_user_level.user_id AND c.contentState <> 3 AND c.deleted = 0) " +
                                "+ (SELECT COALESCE(SUM(cm.upNum), 0) FROM bbs_comment cm " +
                                "WHERE cm.userId = bbs_user_level.user_id AND cm.commentState <> 3 AND cm.deleted = 0)"));
    }

    /**
     * DIMC-08修复: 成长档案统计周期对账任务（每小时，ShedLock 多实例互斥）。
     * 幂等可重入；失败仅记日志，不影响下次调度。
     */
    @Scheduled(fixedDelay = 3_600_000, initialDelay = 600_000)
    @SchedulerLock(name = "reconcileUserLevelTotals", lockAtMostFor = "PT55M", lockAtLeastFor = "PT5M")
    public void reconcileUserTotalsScheduled() {
        try {
            int changed = reconcileUserTotalsFromFactSource();
            if (changed > 0) {
                log.info("成长档案统计对账任务: 共回填 {} 个用户的 total_posts/total_comments/total_liked", changed);
            }
        } catch (Exception e) {
            log.error("成长档案统计对账任务执行失败", e);
        }
    }
}
