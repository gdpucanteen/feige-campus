package com.feige.v2.identity.application;

import java.util.List;
import java.util.Locale;

/**
 * 每日任务定义（V134）：任务是**固定策略**，不建运营配置表。
 *
 * <p>进度不另存：直接数当天 {@code user_points_log} 里来源 reason 的行数——
 * "积分发放"就是"动作已发生"，两处口径同源。任务奖励用 {@code TASK_REWARD} 发放，
 * 不再计入任何任务进度，避免自我循环。
 *
 * <p>每个任务每天目标为 1 次动作，奖励 2~10 积分；TRADE 同时认二手成交与跑腿完成。
 */
public enum GrowthTask {

    POST("POST", 1, 5, List.of(GrowthApplicationService.PointReason.POST)),
    COMMENT("COMMENT", 1, 3, List.of(GrowthApplicationService.PointReason.COMMENT)),
    LIKE("LIKE", 1, 2, List.of(GrowthApplicationService.PointReason.LIKE_GIVEN)),
    SIGN_IN("SIGN_IN", 1, 2, List.of(GrowthApplicationService.PointReason.SIGN_IN)),
    INVITE("INVITE", 1, 10, List.of(GrowthApplicationService.PointReason.INVITE_INVITER)),
    TRADE("TRADE", 1, 6, List.of(GrowthApplicationService.PointReason.SECONDHAND_DEAL,
            GrowthApplicationService.PointReason.ERRAND_COMPLETE));

    private final String code;
    private final int target;
    private final int rewardPoints;
    private final List<GrowthApplicationService.PointReason> sources;

    GrowthTask(String code, int target, int rewardPoints,
               List<GrowthApplicationService.PointReason> sources) {
        this.code = code;
        this.target = target;
        this.rewardPoints = rewardPoints;
        this.sources = List.copyOf(sources);
    }

    public String code() {
        return code;
    }

    public int target() {
        return target;
    }

    public int rewardPoints() {
        return rewardPoints;
    }

    public List<GrowthApplicationService.PointReason> sources() {
        return sources;
    }

    /** 任务码解析：大小写不敏感；未登记的任务码返回 empty（服务层按 404 处理）。 */
    public static java.util.Optional<GrowthTask> parse(String rawCode) {
        if (rawCode == null) {
            return java.util.Optional.empty();
        }
        String normalized = rawCode.trim().toUpperCase(Locale.ROOT);
        for (GrowthTask task : values()) {
            if (task.code.equals(normalized)) {
                return java.util.Optional.of(task);
            }
        }
        return java.util.Optional.empty();
    }
}
