package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 一次签发产生的完整结果（登录、刷新、切校共用）。
 *
 * <p>{@code refreshToken} 的明文只在本对象里出现一次；{@code refreshTokenHash} 才是落库的内容，
 * 因此本记录一旦写进仓储就会被 {@code DeviceSessionRepository} 拒绝（哈希字段与明文字段不可混用）。
 */
public record IssuedTokens(
        PublicId accountId,
        PublicId sessionId,
        PublicId sessionFamilyId,
        int sessionGeneration,
        long tenantId,
        long tenantVersion,
        AccessTokenDraft accessTokenDraft,
        String accessTokenId,
        TokenMaterial accessToken,
        String refreshTokenHash,
        TokenMaterial refreshToken,
        Instant issuedAt) {

    public IssuedTokens {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(sessionFamilyId, "sessionFamilyId");
        Objects.requireNonNull(accessToken, "accessToken");
        Objects.requireNonNull(refreshToken, "refreshToken");
        Objects.requireNonNull(accessTokenDraft, "accessTokenDraft");
        DomainGuard.requireText(accessTokenId, ErrorCode.INTERNAL_ERROR, "access 令牌标识");
        DomainGuard.requireText(refreshTokenHash, ErrorCode.INTERNAL_ERROR, "refresh 令牌哈希");
        if (Objects.equals(accessToken.value(), refreshToken.value())) {
            throw ErrorCode.INTERNAL_ERROR.of("access 与 refresh 令牌明文不得相同");
        }
        if (refreshTokenHash.equals(refreshToken.value())) {
            throw ErrorCode.INTERNAL_ERROR.of("refresh 令牌哈希不得等于明文，否则哈希可被反查");
        }
    }

    public boolean accessTokenExpiredAt(Instant now) {
        return accessToken.expiredAt(now);
    }
}
