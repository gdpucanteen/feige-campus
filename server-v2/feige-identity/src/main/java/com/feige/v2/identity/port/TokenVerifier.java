package com.feige.v2.identity.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.identity.domain.TokenClaims;

/**
 * Access Token 验签与撤销清单端口。
 *
 * <p>职责边界：本端口只做密码学（验签）与"是否被提前撤销"的判断，
 * 到期判定留给应用层用 {@code TimeProvider} 完成——否则测试无法冻结时间，
 * 多实例时钟偏移也会让同一个令牌在不同节点上一半有效一半失效。
 */
public interface TokenVerifier {

    /** @return 验签成功时的声明；签名错误、格式非法或密钥不认一律 empty（不区分原因，避免成为 oracle） */
    Optional<TokenClaims> verify(String accessTokenValue);

    /** 撤销清单：登出、封禁、密码旋转后 access 令牌要在自然过期前失效，只能靠它。 */
    boolean isRevoked(String tokenId, Instant now);

    /** {@code notAfter} 用令牌的过期时刻：到期后条目自动失效，清单不会无限增长。 */
    void revoke(String tokenId, Instant notAfter);
}
