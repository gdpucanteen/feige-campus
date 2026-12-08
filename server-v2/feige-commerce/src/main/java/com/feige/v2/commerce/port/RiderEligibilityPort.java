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

    /** 收益强操作必须使用同事务的当前持锁档案，不能以 RR 一致读视图替代。 */
    default RiderEligibility evaluateForSettlement(Request request) {
        throw new UnsupportedOperationException("Settlement eligibility requires current locking reads");
    }

    /**
     * 接单前锁住该骑手的档案行（{@code SELECT ... FOR UPDATE}），把"读当日计数 → 判配额 →
     * 条件更新接单"这一串在并发下变成<b>按骑手串行</b>。必须在接单事务的<b>第一条语句</b>调用：
     * InnoDB 的一致读视图在第一条非锁定读时建立，先取锁才能保证随后的普通读看到竞争者已提交的接单事实。
     *
     * <p>存在理由（P2-37）：当日配额是"读时校验"而非"写时约束"——判定输入是 {@code errand_order}
     * 的当日既有事实。不取锁时，同一骑手对两张不同订单并发接单会双双读到同一旧计数、双双通过、
     * 双双 CAS 成功（两笔落在不同订单行，谁都不冲突），"每日 N 单"的服务端硬上限被整段绕过。
     * 内存台架无并发，实现可为空操作，但<b>生产实现必须真的取锁</b>。
     */
    void lockForAccept(PublicId riderId);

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
    interface Candidates {
        java.util.List<Candidate> find(com.feige.v2.commerce.domain.errand.ErrandOrder order, Instant now,
                                       String query, PublicId exact, PublicId after, int limit);
    }

    record Candidate(String riderId, String displayName, String qualification, boolean invitable, String reason) {}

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
