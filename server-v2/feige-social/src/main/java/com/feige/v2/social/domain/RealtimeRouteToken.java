package com.feige.v2.social.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 跨实例实时路由令牌。
 *
 * <p>私信/通知要投递到"用户当前连着的那台实例"，令牌由网关注册会话时签发并覆盖写，
 * 实例重启后会话代次变化，旧令牌立即失效——否则消息会被路由到已经不存在的连接上，
 * 表现为"离线消息永远收不到"。
 */
public record RealtimeRouteToken(PublicId recipientId, PublicId instanceId, long sessionGeneration,
                                 Instant issuedAt, Instant expiresAt) {

    public RealtimeRouteToken {
        Objects.requireNonNull(recipientId, "recipientId");
        Objects.requireNonNull(instanceId, "instanceId");
        Objects.requireNonNull(issuedAt, "issuedAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (!expiresAt.isAfter(issuedAt)) {
            throw ErrorCode.VALIDATION_FAILED.of("路由令牌有效期必须晚于签发时间");
        }
        if (sessionGeneration < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("会话代次非法");
        }
    }

    public boolean activeAt(Instant now) {
        return now.isBefore(expiresAt);
    }

    /** 同一会话的判定只看代次：实例 ID 变化但代次不变（迁移）也算换了连接。 */
    public boolean sameSessionAs(RealtimeRouteToken other) {
        return other != null && other.recipientId().equals(recipientId)
                && other.sessionGeneration() == sessionGeneration;
    }
}
