package com.feige.v2.identity.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * Access Token 声明集（由 {@code TokenVerifier} 验签后给出，全部视为"签发那一刻的服务端事实"）。
 *
 * <p>{@code tenantId}/{@code tenantVersion}/{@code passwordVersion} 都是签发时的快照；
 * 当前值由仓储重新读取并比对，比较失败即失效——权限降级与改密码不需要等令牌自然过期。
 */
public record TokenClaims(
        String tokenId,
        PublicId accountId,
        PublicId sessionId,
        long tenantId,
        long tenantVersion,
        long passwordVersion,
        ActorRole role,
        Instant issuedAt,
        Instant expiresAt) {

    public TokenClaims {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(issuedAt, "issuedAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        DomainGuard.requireText(tokenId, ErrorCode.VALIDATION_FAILED, "令牌标识");
        if (tenantVersion < 1 || passwordVersion < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("租户版本与密码版本必须 >= 1");
        }
    }

    public boolean expiredAt(Instant now) {
        return !now.isBefore(expiresAt);
    }

    public Duration remainingAt(Instant now) {
        Duration remaining = Duration.between(now, expiresAt);
        return remaining.isNegative() ? Duration.ZERO : remaining;
    }
}
