package com.feige.v2.platform.rating;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code course_rating} 行（V7）：一人对一课的**唯一**评价事实。
 *
 * <p>列对应：{@code id / tenant_id / course_id / account_id / score DECIMAL(3,1) /
 * comment_ciphertext / state(PUBLISHED/HIDDEN/DELETED) / created_at / version}，
 * 且 {@code UNIQUE KEY uk_rating (course_id, account_id)}。
 *
 * <p>评分聚合不落在这张表上 —— 均值/分布由事实派生（见 {@link RatingAggregate}），
 * 所以并发评价不会互相覆盖。
 */
public record CourseRating(
        PublicId id,
        long tenantId,
        PublicId courseId,
        PublicId accountId,
        BigDecimal score,
        String comment,
        String state,
        Instant createdAt,
        long version) {

    public static final String PUBLISHED = "PUBLISHED";
    public static final String HIDDEN = "HIDDEN";
    public static final String DELETED = "DELETED";

    public CourseRating {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(courseId, "courseId");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(score, "score");
        if (score.compareTo(MIN_SCORE) < 0 || score.compareTo(MAX_SCORE) > 0) {
            throw new IllegalArgumentException("评分必须在 0.5~5.0: " + score);
        }
        if (score.scale() > 1) {
            throw new IllegalArgumentException("评分列是 DECIMAL(3,1)，scale 不得大于 1: " + score);
        }
    }

    public static final BigDecimal MIN_SCORE = new BigDecimal("0.5");
    public static final BigDecimal MAX_SCORE = new BigDecimal("5.0");

    public static CourseRating publish(PublicId id, long tenantId, PublicId courseId, PublicId accountId,
                                      BigDecimal score, String comment, Instant createdAt) {
        return new CourseRating(id, tenantId, courseId, accountId, normalize(score), comment, PUBLISHED,
                createdAt, 1L);
    }

    /** 统一到 0.1 步进（DECIMAL(3,1)），避免不同输入精度导致聚合值抖动。 */
    public static BigDecimal normalize(BigDecimal raw) {
        return raw.setScale(1, RoundingMode.HALF_UP);
    }

    /** 举报成立后的隐藏：可逆（复核通过可恢复），但删除不可逆。 */
    public CourseRating hidden() {
        if (DELETED.equals(state)) {
            throw new IllegalStateException("已删除的评价不能恢复为隐藏");
        }
        return new CourseRating(id, tenantId, courseId, accountId, score, comment, HIDDEN, createdAt,
                version + 1);
    }

    public CourseRating restored() {
        if (!HIDDEN.equals(state)) {
            throw new IllegalStateException("只有 HIDDEN 可以恢复展示，当前 " + state);
        }
        return new CourseRating(id, tenantId, courseId, accountId, score, comment, PUBLISHED, createdAt,
                version + 1);
    }

    /**
     * 管理员改写正文（契约 verdict=EDITED）：只允许对 PUBLISHED 的评价改写——
     * 隐藏态先恢复再改写，DELETED 是用户自删的终态，改写等于替用户重新发言。
     * 版本随写递增，与 hide/restore 同一台乐观锁。
     */
    public CourseRating withEditedComment(String newComment) {
        if (!PUBLISHED.equals(state)) {
            throw new IllegalStateException("只有 PUBLISHED 的评价可以改写正文，当前 " + state);
        }
        return new CourseRating(id, tenantId, courseId, accountId, score, newComment, PUBLISHED, createdAt,
                version + 1);
    }

    public CourseRating deleted() {
        return new CourseRating(id, tenantId, courseId, accountId, score, comment, DELETED, createdAt,
                version + 1);
    }

    public boolean countsTowardAggregate() {
        return PUBLISHED.equals(state);
    }
}
