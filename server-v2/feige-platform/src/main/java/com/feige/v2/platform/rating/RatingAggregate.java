package com.feige.v2.platform.rating;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;

/**
 * 评分聚合：完全由事实派生的不可变值对象。
 *
 * <p>V1 的做法是"读一行统计、加一下、写回去"，并发评价必然丢失更新。
 * 这里不存在那条路径：{@link #deriveFrom} 是唯一的构造方式，输入是一批评价事实，
 * 输出是确定值，所以重算任意多次结果一致（幂等），可以安全地作为对账/投影任务的产物，
 * 通过 {@link com.feige.v2.platform.port.StatsCounterGateway#recompute} 覆盖读模型。
 *
 * @param count        计入聚合的评价条数
 * @param average      两位小数算术均值
 * @param distribution 1~5 星计数（0.5 步进向下归档）
 * @param scoreSum     分值合计（保留原精度，供跨页合并时不丢信息）
 */
public record RatingAggregate(long count, BigDecimal average, List<Long> distribution, BigDecimal scoreSum) {

    private static final int SCALE = 2;
    private static final int STAR_BUCKETS = 5;

    public RatingAggregate {
        distribution = List.copyOf(Objects.requireNonNull(distribution, "distribution"));
        average = Objects.requireNonNull(average, "average");
        scoreSum = Objects.requireNonNull(scoreSum, "scoreSum");
        if (distribution.size() != STAR_BUCKETS) {
            throw new IllegalArgumentException("分布必须是 5 档");
        }
        if (count < 0) {
            throw new IllegalArgumentException("评价数不能为负");
        }
        long distributed = distribution.stream().mapToLong(Long::longValue).sum();
        if (distributed != count) {
            throw new IllegalArgumentException("分布合计 " + distributed + " 与评价数 " + count + " 不一致");
        }
    }

    public static RatingAggregate empty() {
        return new RatingAggregate(0L, BigDecimal.ZERO.setScale(SCALE),
                List.of(0L, 0L, 0L, 0L, 0L), BigDecimal.ZERO.setScale(1));
    }

    /** 唯一构造入口：只计入 state=PUBLISHED 的事实。 */
    public static RatingAggregate deriveFrom(List<CourseRating> ratings) {
        if (ratings == null || ratings.isEmpty()) {
            return empty();
        }
        long[] buckets = new long[STAR_BUCKETS];
        BigDecimal sum = BigDecimal.ZERO;
        long count = 0L;
        for (CourseRating rating : ratings) {
            if (!rating.countsTowardAggregate()) {
                // HIDDEN / DELETED 不参与聚合：举报成立即从聚合中消失
                continue;
            }
            count++;
            sum = sum.add(rating.score());
            buckets[starBucket(rating.score()) - 1]++;
        }
        if (count == 0L) {
            return empty();
        }
        BigDecimal average = sum.divide(BigDecimal.valueOf(count), SCALE, RoundingMode.HALF_UP);
        return new RatingAggregate(count, average,
                List.of(buckets[0], buckets[1], buckets[2], buckets[3], buckets[4]), sum);
    }

    /** 0.5 步进的评价向下归星档（保守，避免"看起来更好评"）。 */
    static int starBucket(BigDecimal score) {
        int star = score.setScale(0, RoundingMode.FLOOR).intValue();
        return Math.max(1, Math.min(5, star));
    }

    /** 均值放大 100 倍存 {@code stats_counter}（BIGINT），避免浮点入读模型。 */
    public long averageBasisPoints() {
        return average.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    public boolean sameValueAs(RatingAggregate other) {
        return other != null && count == other.count
                && average.compareTo(other.average) == 0
                && scoreSum.compareTo(other.scoreSum) == 0
                && distribution.equals(other.distribution);
    }
}
