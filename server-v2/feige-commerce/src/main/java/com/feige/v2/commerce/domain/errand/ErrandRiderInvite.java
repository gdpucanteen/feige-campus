package com.feige.v2.commerce.domain.errand;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * 跑腿单定向邀约：后台点名请某位骑手接这一单。
 *
 * <p>它<b>不是</b>指派：订单的 {@code riderId} 与 {@code ACCEPTED} 态只由骑手自己的接单动作写入
 * （持骑手档案行锁 + 并发裁决，见 {@code ErrandOrderRepository#countAcceptedBetween} 的配额口径）。
 * 本对象只回答"我请过他、他还没回我"。
 *
 * <p>时间到点算过期（{@link #expiredAt(Instant)}），不落库：过期不是一次事件，写进状态列就必须
 * 依赖定时任务去修，任务漏跑就会出现"明明过期了还显示待处理"。
 */
public record ErrandRiderInvite(
        PublicId inviteId,
        long tenantId,
        PublicId orderId,
        PublicId riderId,
        State state,
        Instant expiresAt,
        PublicId invitedBy,
        Instant createdAt,
        Instant updatedAt) {

    public static final String AGGREGATE_TYPE = "errand_rider_invite";

    /** 只有两个落库状态；EXPIRED / ACCEPTED / TAKEN 都是读时推导，不进这一列。 */
    public enum State {
        PENDING,
        DECLINED
    }

    public ErrandRiderInvite {
        Objects.requireNonNull(inviteId, "inviteId");
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(riderId, "riderId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (tenantId <= 0) {
            throw new IllegalArgumentException("tenantId 必须为正: " + tenantId);
        }
    }

    public boolean expiredAt(Instant now) {
        Objects.requireNonNull(now, "now");
        return !expiresAt.isAfter(now);
    }

    /** 还在等回应：PENDING 且没过期。 */
    public boolean actionableAt(Instant now) {
        return state == State.PENDING && !expiredAt(now);
    }

    /** 重复邀约：刷新有效期并把他上次的"不接"作废（同一行 UPDATE，不新增行）。 */
    public ErrandRiderInvite reissuedAt(Instant nextExpiry, Instant now) {
        Objects.requireNonNull(nextExpiry, "nextExpiry");
        return new ErrandRiderInvite(inviteId, tenantId, orderId, riderId, State.PENDING, nextExpiry, invitedBy,
                createdAt, now);
    }

    public ErrandRiderInvite declinedAt(Instant now) {
        return new ErrandRiderInvite(inviteId, tenantId, orderId, riderId, State.DECLINED, expiresAt, invitedBy,
                createdAt, now);
    }
}
