package com.feige.v2.identity.domain;

/**
 * 用户等级（Lv1~Lv10），按累计积分划档。
 *
 * <p>分档阈值是产品策略，硬编码在枚举里：要调档改这里即可，不需要运营配置表。
 * {@link #of(long)} 返回 total_points 落入的最高档；0 分也是 Lv1（注册即有）。
 */
public enum GrowthLevel {
    LV1(0, "Lv.1"),
    LV2(100, "Lv.2"),
    LV3(300, "Lv.3"),
    LV4(600, "Lv.4"),
    LV5(1000, "Lv.5"),
    LV6(1500, "Lv.6"),
    LV7(2100, "Lv.7"),
    LV8(2800, "Lv.8"),
    LV9(3600, "Lv.9"),
    LV10(4500, "Lv.10");

    private final long threshold;
    private final String label;

    GrowthLevel(long threshold, String label) {
        this.threshold = threshold;
        this.label = label;
    }

    public long threshold() {
        return threshold;
    }

    public String label() {
        return label;
    }

    /** 按累计积分返回等级；积分越高档越高，封顶 Lv10。 */
    public static GrowthLevel of(long totalPoints) {
        GrowthLevel result = LV1;
        for (GrowthLevel level : values()) {
            if (totalPoints >= level.threshold) {
                result = level;
            }
        }
        return result;
    }

    /** 下一级；已是满级返回 {@code null}。 */
    public GrowthLevel next() {
        return switch (this) {
            case LV1 -> LV2;
            case LV2 -> LV3;
            case LV3 -> LV4;
            case LV4 -> LV5;
            case LV5 -> LV6;
            case LV6 -> LV7;
            case LV7 -> LV8;
            case LV8 -> LV9;
            case LV9 -> LV10;
            case LV10 -> null;
        };
    }

    /** 升档到下一级还差多少积分；已是满级返回 0。 */
    public long pointsToNext(long totalPoints) {
        GrowthLevel next = next();
        return next == null ? 0 : Math.max(0, next.threshold - totalPoints);
    }

    /**
     * 当前等级内的进度百分比（0~100，满级恒 100）。
     *
     * <p>分母是"本级门槛到下一级门槛"的积分跨度，分子是已赚取的级内积分；
     * 与 {@link #pointsToNext} 同源，页面不再硬编码一个假进度。
     */
    public int progressPercent(long totalPoints) {
        GrowthLevel next = next();
        if (next == null) {
            return 100;
        }
        long span = next.threshold - threshold;
        if (span <= 0) {
            return 100;
        }
        long earned = Math.max(0, totalPoints - threshold);
        return (int) Math.min(100, Math.max(0, earned * 100 / span));
    }
}
