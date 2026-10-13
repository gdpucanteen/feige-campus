package com.feige.v2.commerce.domain.errand;

import java.time.Instant;
import java.time.LocalTime;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 骑手"当前状态"核验结论（{@code GET /errand/riders/me/eligibility}）。
 *
 * <p>与 {@link RiderEligibility} 的区别是<b>不依赖任何具体订单</b>：那份凭证带订单/校园/距离/服务窗
 * 归属，聚合会复核它属于哪一单，硬凑一个 orderId 去复用它会造出一条不存在的订单事实。
 * 本结论只回答"我这个人现在能不能接单"——账号事实、资质等级、可服务时段、当日配额四类与订单无关的维度。
 *
 * <p>{@link #distanceLimitMeters()} 与 {@link #maxOrderDistanceMeters()} 只做展示：没有目标订单就没有
 * 距离可判，因此 {@link #decision()} 永远不会是 {@code DISTANCE_EXCEEDED}。
 */
public record RiderStanding(
        PublicId riderId,
        long tenantId,
        boolean hasProfile,
        RiderEligibility.Decision decision,
        int riderTier,
        LocalTime serviceFrom,
        LocalTime serviceTo,
        boolean withinServiceWindow,
        int acceptedToday,
        int dailyAcceptedQuota,
        int maxOrderDistanceMeters,
        Instant approvedAt,
        Instant suspendedUntil,
        String deniedReason,
        String detail,
        Instant evaluatedAt) {

    public RiderStanding {
        riderId = Objects.requireNonNull(riderId, "riderId");
        decision = Objects.requireNonNull(decision, "decision");
        evaluatedAt = Objects.requireNonNull(evaluatedAt, "evaluatedAt");
        if (tenantId <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("骑手状态核验缺少租户上下文");
        }
        if (acceptedToday < 0 || dailyAcceptedQuota < 0) {
            throw ErrorCode.VALIDATION_FAILED.of("接单量与配额不得为负: accepted=" + acceptedToday + " quota="
                    + dailyAcceptedQuota);
        }
        if (decision != RiderEligibility.Decision.ELIGIBLE && (detail == null || detail.isBlank())) {
            throw ErrorCode.VALIDATION_FAILED.of("不可接单必须写明原因: " + decision);
        }
        if (decision == RiderEligibility.Decision.DISTANCE_EXCEEDED) {
            throw ErrorCode.VALIDATION_FAILED.of("没有目标订单就不可能判出距离超限，结论里不许出现该判定");
        }
    }

    /** 当前是否可以接单（配额、时段、账号事实全部通过）。 */
    public boolean eligible() {
        return decision == RiderEligibility.Decision.ELIGIBLE;
    }

    /** 当日配额是否已用满（与距离无关，纯粹是"还能不能再接"）。 */
    public boolean quotaExhausted() {
        return acceptedToday >= dailyAcceptedQuota;
    }

    public String describe() {
        return decision + (detail == null ? "" : "：" + detail);
    }
}
