package com.feige.v2.web.rest;

import java.time.Instant;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.IssuedTokens;

/**
 * 令牌响应体：客户端唯一能看到的签发结果。
 *
 * <p>{@code refreshTokenHash} 与 {@code sessionFamilyId} 都不出现——前者是服务端事实，
 * 后者一旦泄漏给客户端，攻击者就能用它定位"整族撤销"的目标范围。
 */
public record TokenView(String accessToken,
                        String refreshToken,
                        String accessTokenId,
                        String sessionId,
                        String tenantId,
                        long tenantVersion,
                        int sessionGeneration,
                        Instant accessExpiresAt,
                        Instant refreshExpiresAt,
                        String role) {

    public static TokenView of(IssuedTokens tokens) {
        return new TokenView(tokens.accessToken().value(),
                tokens.refreshToken().value(),
                tokens.accessTokenId(),
                tokens.sessionId().value(),
                V2Wire.tenant(tokens.tenantId()),
                tokens.tenantVersion(),
                tokens.sessionGeneration(),
                tokens.accessToken().expiresAt(),
                tokens.refreshToken().expiresAt(),
                tokens.accessTokenDraft().role().name());
    }

    public static TokenView of(IssuedTokens tokens, ActorRole role) {
        TokenView base = of(tokens);
        return new TokenView(base.accessToken(), base.refreshToken(), base.accessTokenId(), base.sessionId(),
                base.tenantId(), base.tenantVersion(), base.sessionGeneration(), base.accessExpiresAt(),
                base.refreshExpiresAt(), role.name());
    }

    @Override
    public String toString() {
        return "TokenView{accessTokenId=" + accessTokenId + ", session=" + sessionId + ", tenant=" + tenantId
                + ", role=" + role + '}';
    }
}
