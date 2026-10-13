package com.feige.v2.commerce.domain.errand;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 骑手资质核验结果（由 {@code RiderEligibilityPort} 产出，作为值对象进入聚合）。
 *
 * <p>聚合会复核凭证的订单/租户/校园归属与时间窗，因此"用旧凭证补单""拿别的订单的核验结果接单"
 * 这类 V1 补偿链路里的漏洞在状态机层就被拒绝，而不依赖调用方自觉。
 */
public record RiderEligibility(
        PublicId riderId,
        PublicId orderId,
        long tenantId,
        PublicId campusId,
        int riderTier,
        int requiredTier,
        int distanceMeters,
        int maxDistanceMeters,
        Instant serviceWindowStart,
        Instant serviceWindowEnd,
        Instant serviceTime,
        Instant evaluatedAt,
        Decision decision,
        String detail) {

    public RiderEligibility {
        riderId = Objects.requireNonNull(riderId, "riderId");
        orderId = Objects.requireNonNull(orderId, "orderId");
        campusId = Objects.requireNonNull(campusId, "campusId");
        evaluatedAt = Objects.requireNonNull(evaluatedAt, "evaluatedAt");
        decision = Objects.requireNonNull(decision, "decision");
        if (decision != Decision.ELIGIBLE && (detail == null || detail.isBlank())) {
            throw ErrorCode.VALIDATION_FAILED.of("资质不符必须写明原因: " + decision);
        }
    }

    /** 核验维度：校园归属、时段、距离、资质等级、账号可用性与当日接单配额。 */
    public enum Decision {
        ELIGIBLE,
        RIDER_INACTIVE,
        RIDER_BANNED,
        RIDER_DENIED,
        TIER_TOO_LOW,
        CAMPUS_MISMATCH,
        OUT_OF_SERVICE_WINDOW,
        DISTANCE_EXCEEDED,
        DAILY_QUOTA_EXCEEDED
    }

    public boolean eligible() {
        return decision == Decision.ELIGIBLE;
    }

    /**
     * 结算时重新核验只拦"骑手身份已经不成立"这一类：账号停用、封禁、校园归属变更。
     * 距离/时段/配额是"能不能接"的口径，事后拿来拒绝已完成的劳务会错误扣住骑手应得收入。
     */
    public boolean blocksEarningSettlement() {
        return decision == Decision.RIDER_INACTIVE || decision == Decision.RIDER_BANNED
                || decision == Decision.RIDER_DENIED || decision == Decision.CAMPUS_MISMATCH;
    }

    public String describe() {
        return decision + (detail == null ? "" : "：" + detail);
    }
}
