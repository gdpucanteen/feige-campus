package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.commerce.domain.errand.RiderEligibility;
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
