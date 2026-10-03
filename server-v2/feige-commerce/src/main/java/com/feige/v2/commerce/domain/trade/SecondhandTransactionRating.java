package com.feige.v2.commerce.domain.trade;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/** Append-only评价事实，与二手信用分及其加减分事件严格分离。 */
public record SecondhandTransactionRating(
        PublicId ratingId,
        long tenantId,
        PublicId orderId,
        PublicId raterId,
        PublicId rateeId,
        RatedSide side,
        int score,
        Dimensions dimensions,
        String comment,
        Instant createdAt) {

    public static final int COMMENT_MAX_LENGTH = 500;

    public SecondhandTransactionRating {
        Objects.requireNonNull(ratingId, "ratingId");
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(raterId, "raterId");
        Objects.requireNonNull(rateeId, "rateeId");
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(dimensions, "dimensions");
        Objects.requireNonNull(createdAt, "createdAt");
        Invariant.check(tenantId > 0, ErrorCode.TENANT_CONTEXT_MISSING, "评价缺少学校租户");
        Invariant.check(!raterId.equals(rateeId), ErrorCode.VALIDATION_FAILED, "不能评价自己");
        requireScore(score, "综合评分");
        if (comment != null) {
            comment = comment.strip();
            if (comment.isEmpty()) {
                comment = null;
            }
            Invariant.check(comment == null || comment.length() <= COMMENT_MAX_LENGTH,
                    ErrorCode.VALIDATION_FAILED, "评价内容最多 500 个字符");
        }
    }

    private static void requireScore(int value, String label) {
        Invariant.check(value >= 0 && value <= 100, ErrorCode.VALIDATION_FAILED,
                label + "必须落在 0~100: " + value);
    }

    public record Dimensions(int communication, int itemAccuracy, int handoff) {
        public Dimensions {
            requireScore(communication, "沟通维度评分");
            requireScore(itemAccuracy, "描述相符维度评分");
            requireScore(handoff, "交接履约维度评分");
        }
    }

    /** BUYER 表示买家给卖家评价；SELLER 表示卖家给买家评价。 */
    public enum RatedSide {
        BUYER, SELLER
    }
}