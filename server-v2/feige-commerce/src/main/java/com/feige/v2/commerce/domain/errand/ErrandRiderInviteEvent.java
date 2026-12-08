package com.feige.v2.commerce.domain.errand;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/** 定向邀约 append-only 历史：每轮发起、骑手回应与提醒发布结果各写独立事实。 */
public record ErrandRiderInviteEvent(
        PublicId eventId,
        PublicId attemptId,
        long tenantId,
        PublicId inviteId,
        PublicId orderId,
        PublicId riderId,
        PublicId actorId,
        Type type,
        Instant occurredAt,
        Instant expiresAt) {

    public ErrandRiderInviteEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(attemptId, "attemptId");
        Objects.requireNonNull(inviteId, "inviteId");
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(riderId, "riderId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(occurredAt, "occurredAt");
        if (tenantId <= 0) throw new IllegalArgumentException("tenantId 必须为正: " + tenantId);
    }

    public enum Type {
        LEGACY_SNAPSHOT,
        INVITED,
        REINVITED,
        ACCEPTED,
        DECLINED,
        EXPIRED,
        TAKEN,
        ORDER_CLOSED,
        NOTIFICATION_QUEUED,
        NOTIFICATION_PUBLISH_FAILED
    }
}
