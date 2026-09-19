package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.RiderStanding;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 骑手资质核验端口（校园归属、服务时段、距离、资质等级、账号可用性、当日配额）。
 *
 * <p>每次接单以及每次补偿重放都要重新核验：V1 只在接单时校验一次，被永久封禁的骑手可以靠历史消息补偿入账。
 * 返回的 {@link RiderEligibility} 是值对象，聚合会复核其订单/租户/校园归属与凭证时间窗。
 */
public interface RiderEligibilityPort {

    RiderEligibility evaluate(Request request);

    /**
     * 与订单无关的"我现在能不能接单"（{@code GET /errand/riders/me/eligibility}）。
     *
     * <p>不复用 {@link #evaluate(Request)} 是因为那份核验必须绑住具体订单：它产出并复核带
     * {@code orderId}/{@code campusId}/距离的凭证，为了读一眼自己的状态去编一个订单号，
     * 等于凭空造出一条不存在的核验事实。这里只判账号、资质、时段、配额四个订单外维度。
     */
    RiderStanding evaluateStanding(StandingRequest request);

    /**
     * @param serviceAt          判定"此刻"用的时刻，由 {@code TimeProvider} 提供
     * @param acceptedCountToday 当日已接单量，来自订单事实统计，不接受客户端自报
     */
    record StandingRequest(
            PublicId riderId,
            long tenantId,
            Instant serviceAt,
            int acceptedCountToday) {

        public StandingRequest {
            riderId = Objects.requireNonNull(riderId, "riderId");
            serviceAt = Objects.requireNonNull(serviceAt, "serviceAt");
            if (tenantId <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("骑手状态核验缺少租户上下文");
            }
            if (acceptedCountToday < 0) {
                throw ErrorCode.VALIDATION_FAILED.of("当日接单量不得为负: " + acceptedCountToday);
            }
        }
    }

    /**
     * @param serviceAt            实际服务发生时间，用于判定是否落在骑手可服务时段
     * @param acceptedCountToday   当日已接单量，用于配额判断
     */
    record Request(
            PublicId riderId,
            PublicId orderId,
            PublicId campusId,
            long tenantId,
            int requiredTier,
            int distanceMeters,
            Instant serviceWindowStart,
            Instant serviceWindowEnd,
            Instant serviceAt,
            int acceptedCountToday) {

        public Request {
            riderId = Objects.requireNonNull(riderId, "riderId");
            orderId = Objects.requireNonNull(orderId, "orderId");
            campusId = Objects.requireNonNull(campusId, "campusId");
            serviceAt = Objects.requireNonNull(serviceAt, "serviceAt");
            if (tenantId <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("骑手资质核验缺少租户上下文");
            }
        }
    }
}
