package com.feige.v2.identity.port;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.identity.domain.AccessTokenDraft;
import com.feige.v2.identity.domain.TokenMaterial;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 令牌签发端口（JWT/签名密钥全在 infrastructure，domain 不碰 {@code javax.crypto} 与 {@code com.auth0}）。
 */
public interface TokenIssuer {

    /** @return access 令牌明文 + 用于撤销清单的 tokenId */
    IssuedAccessToken issueAccessToken(AccessTokenDraft draft);

    /**
     * 生成 refresh 令牌。
     *
     * <p>明文与哈希成对返回：明文只出现在这一次响应里，哈希才进 {@code DeviceSession}。
     * 由同一实现负责生成，避免签发方与存储方使用不同的 KDF。
     */
    IssuedRefreshToken issueRefreshToken(PublicId accountId, PublicId sessionId, Instant expiresAt);

    /** 与签发同一套 KDF：应用层用它把客户端提交的 refresh 明文换成哈希，再按哈希定位会话。 */
    String hashRefreshToken(String presentedSecret);

    /**
     * @param tokenId  撤销清单（denylist）的键，登出/封禁后 access 令牌靠它提前失效
     * @param material 含明文，调用方只允许写进响应体一次
     */
    record IssuedAccessToken(String tokenId, TokenMaterial material) {

        public IssuedAccessToken {
            Objects.requireNonNull(material, "material");
            if (tokenId == null || tokenId.isBlank()) {
                throw ErrorCode.INTERNAL_ERROR.of("access 令牌必须携带可撤销的 tokenId");
            }
        }

        @Override
        public String toString() {
            return "IssuedAccessToken{tokenId=" + tokenId + ", " + material + '}';
        }
    }

    record IssuedRefreshToken(String secretHash, TokenMaterial material) {

        public IssuedRefreshToken {
            Objects.requireNonNull(secretHash, "secretHash");
            Objects.requireNonNull(material, "material");
            if (secretHash.equals(material.value())) {
                throw ErrorCode.INTERNAL_ERROR.of("refresh 哈希不得等于明文");
            }
        }

        @Override
        public String toString() {
            return "IssuedRefreshToken{hash=***, " + material + '}';
        }
    }
}
