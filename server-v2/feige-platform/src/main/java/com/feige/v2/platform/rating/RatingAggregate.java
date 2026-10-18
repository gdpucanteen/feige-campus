package com.feige.v2.platform.rating;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;

/**
 * 评分聚合：完全由事实派生的不可变值对象。
 *
 * <p>V1 的做法是"读一行统计、加一下、写回去"，并发评价必然丢失更新。
 * 这里不存在那条路径：{@link #deriveFrom} / {@link #deriveFromHistogram} 是仅有的构造方式，
 * 输入是一批评价事实（逐行或 SQL 侧按分值聚合后的直方图），输出是确定值，所以重算任意多次
 * 结果一致（幂等），可以安全地作为对账/投影任务的产物，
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

    /**
     * 从 SQL 侧直方图派生聚合：与 {@link #deriveFrom} <b>同一口径</b>（只计 PUBLISHED、
     * 0.5 步进向下归星档），但输入是按分值聚合后的计数，而不是逐行事实。
     *
     * <p>存在的理由是可扩展性：{@code score} 列是 {@code DECIMAL(3,1)}，取值至多 10 格，
     * 所以聚合代价与评价总数无关——一门课有 5 条评价还是 50 万条，读进来的都只是 ≤10 行计数。
     * 逐行 {@link #deriveFrom} 需要把全部评价行（连同密文正文）读进内存，热门课程会因此
     * 触到扫描上限而整单失败；聚合下推到 SQL 之后这条悬崖不再存在。
     */
    public static RatingAggregate deriveFromHistogram(List<ScoreCount> histogram) {
        if (histogram == null || histogram.isEmpty()) {
            return empty();
        }
        long[] buckets = new long[STAR_BUCKETS];
        BigDecimal sum = BigDecimal.ZERO;
        long count = 0L;
        for (ScoreCount bucket : histogram) {
            if (bucket.count() == 0L) {
                continue;
            }
            count += bucket.count();
            // 与逐行相加等价：score 已归一为 0.1 步进（scale=1），乘计数不引入新精度
            sum = sum.add(bucket.score().multiply(BigDecimal.valueOf(bucket.count())));
            buckets[starBucket(bucket.score()) - 1] += bucket.count();
        }
        if (count == 0L) {
            return empty();
        }
        BigDecimal average = sum.divide(BigDecimal.valueOf(count), SCALE, RoundingMode.HALF_UP);
        return new RatingAggregate(count, average,
                List.of(buckets[0], buckets[1], buckets[2], buckets[3], buckets[4]), sum);
    }

    /**
     * 直方图的一格：某个分值（{@code DECIMAL(3,1)}）下的 PUBLISHED 评价条数。
     * 由仓储在 SQL 侧 {@code GROUP BY score} 产出，是"事实"而不是派生值——
     * 聚合口径（星档归档、均值）仍只在本类里定义。
     */
    public record ScoreCount(BigDecimal score, long count) {

        public ScoreCount {
            Objects.requireNonNull(score, "score");
            if (count < 0L) {
                throw new IllegalArgumentException("分值计数不能为负: " + count);
            }
        }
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
