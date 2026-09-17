package com.feige.service.domain.user.util;

import lombok.Data;

/**
 * 用户等级/成长体系工具类
 * 基于积分(scores)计算用户等级、头衔和进度
 *
 * 等级设计参考知乎盐值/B站等级体系:
 * Lv1 新生 0-99
 * Lv2 活跃 100-299
 * Lv3 达人 300-699
 * Lv4 意见领袖 700-1499
 * Lv5 校园红人 1500-2999
 * Lv6 传奇 3000-5999
 * Lv7 肥哥 6000+
 */
public final class UserLevelUtil {

    private UserLevelUtil() {}

    private static final LevelThreshold[] LEVELS = {
        new LevelThreshold(1, "新生", 0, 100, "🌱"),
        new LevelThreshold(2, "活跃", 100, 300, "⭐"),
        new LevelThreshold(3, "达人", 300, 700, "🌟"),
        new LevelThreshold(4, "意见领袖", 700, 1500, "🏅"),
        new LevelThreshold(5, "校园红人", 1500, 3000, "👑"),
        new LevelThreshold(6, "传奇", 3000, 6000, "💎"),
        new LevelThreshold(7, "肥哥", 6000, Integer.MAX_VALUE, "🦅"),
    };

    /**
     * 根据积分计算用户等级信息
     */
    public static LevelInfo getLevelInfo(int scores) {
        for (int i = LEVELS.length - 1; i >= 0; i--) {
            if (scores >= LEVELS[i].minScore) {
                LevelThreshold lt = LEVELS[i];
                int currentLevelScore = scores - lt.minScore;
                int levelRange = lt.maxScore - lt.minScore;
                int progress = levelRange == 0 ? 100 : Math.min(100, (int) ((long) currentLevelScore * 100 / levelRange));
                int nextLevelNeeded = lt.maxScore == Integer.MAX_VALUE ? 0 : (lt.maxScore - scores);
                return new LevelInfo(
                    lt.level,
                    lt.title,
                    lt.icon,
                    scores,
                    lt.minScore,
                    lt.maxScore == Integer.MAX_VALUE ? -1 : lt.maxScore,
                    progress,
                    nextLevelNeeded,
                    lt.level >= 7
                );
            }
        }
        // 兜底
        return new LevelInfo(1, "新生", "🌱", scores, 0, 100, scores, 100 - scores, false);
    }

    @Data
    public static class LevelInfo {
        /** 当前等级 1-7 */
        private final int level;
        /** 等级头衔 */
        private final String title;
        /** 等级图标 */
        private final String icon;
        /** 当前积分 */
        private final int currentScore;
        /** 当前等级最低积分 */
        private final int levelMinScore;
        /** 下一等级最低积分 (-1表示已满级) */
        private final int nextLevelScore;
        /** 升A下一级进度百分比 0-100 */
        private final int progressPercent;
        /** 距离下一等级还需积分 (0表示已满级) */
        private final int nextLevelNeeded;
        /** 是否满级 */
        private final boolean maxLevel;
    }

    private record LevelThreshold(int level, String title, int minScore, int maxScore, String icon) {}
}
