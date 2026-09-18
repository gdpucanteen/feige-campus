package com.feige.v2.infrastructure.security;

import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Objects;
import java.util.Optional;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.AccessTokenDraft;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.identity.domain.TokenMaterial;
import com.feige.v2.identity.port.TokenIssuer;
import com.feige.v2.identity.port.TokenVerifier;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * V2 access/refresh 令牌适配器（HMAC-SHA256 签名 + jti 撤销清单）。
 *
 * <p>三条不能省的实现约束：
 * 1) 安全租户只从令牌声明读出，绝不从请求参数读；
 * 2) {@code tenantVersion}/{@code passwordVersion} 写进 claim，撤权与改密后旧令牌即时失效（配合撤销清单双保险）；
 * 3) refresh 只存哈希：明文只在签发时返回一次，DB 被拖也换不来会话。
 */
public final class JwtTokenAdapter implements TokenIssuer, TokenVerifier {

    private static final String CLAIM_SESSION = "sid";
    private static final String CLAIM_TENANT = "tnl";
    private static final String CLAIM_TENANT_VERSION = "tnv";
    private static final String CLAIM_PASSWORD_VERSION = "pv";
    private static final String CLAIM_ROLE = "role";
    private static final String CLAIM_DEVICE = "dev";

    /**
     * 复用同一个实例：每次签发都 new 一个 SecureRandom 会重新走播种路径，
     * 高并发登录时这一下阻塞落在用户可感知的延迟里（SpotBugs 的 DMI_RANDOM_USED_ONLY_ONCE 就是它）。
     * SecureRandom 本身线程安全，可以按类共享。
     */
    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();

    private final Algorithm algorithm;
    private final String issuer;
    private final TimeProvider time;
    private final Duration accessTtl;
    private final TokenRevocationStore revocations;

    public JwtTokenAdapter(byte[] accessSecret, String issuer, TimeProvider time, Duration accessTtl,
                           TokenRevocationStore revocations) {
        if (accessSecret == null || accessSecret.length < 32) {
            throw ErrorCode.INTERNAL_ERROR.of("JWT_ACCESS_SECRET 至少 32 字节，拒绝以弱密钥启动");
        }
        this.algorithm = Algorithm.HMAC256(accessSecret);
        this.issuer = Objects.requireNonNull(issuer, "issuer");
        this.time = Objects.requireNonNull(time, "time");
        this.accessTtl = Objects.requireNonNull(accessTtl, "accessTtl");
        this.revocations = Objects.requireNonNull(revocations, "revocations");
        if (accessTtl.isZero() || accessTtl.compareTo(Duration.ofMinutes(15)) > 0) {
            throw ErrorCode.INTERNAL_ERROR.of("V2 access 令牌有效期必须 <= 15 分钟，实际 " + accessTtl);
        }
    }

    @Override
    public IssuedAccessToken issueAccessToken(AccessTokenDraft draft) {
        String tokenId = PublicId.random().value();
        Instant expiresAt = draft.expiresAt() == null ? draft.issuedAt().plus(accessTtl) : draft.expiresAt();
        String value = JWT.create()
                .withIssuer(issuer)
                .withJWTId(tokenId)
                .withSubject(draft.accountId().value())
                .withClaim(CLAIM_SESSION, draft.sessionId().value())
                .withClaim(CLAIM_TENANT, draft.tenantId())
                .withClaim(CLAIM_TENANT_VERSION, draft.tenantVersion())
                .withClaim(CLAIM_PASSWORD_VERSION, draft.passwordVersion())
                .withClaim(CLAIM_ROLE, draft.role().name())
                .withClaim(CLAIM_DEVICE, draft.deviceId())
                .withIssuedAt(Date.from(draft.issuedAt()))
                .withExpiresAt(Date.from(expiresAt))
                .sign(algorithm);
        return new IssuedAccessToken(tokenId, new TokenMaterial(value, expiresAt));
    }

    @Override
    public IssuedRefreshToken issueRefreshToken(PublicId accountId, PublicId sessionId, Instant expiresAt) {
        byte[] secret = new byte[32];
        RANDOM.nextBytes(secret);
        String plain = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        return new IssuedRefreshToken(hashRefreshToken(plain), new TokenMaterial(plain, expiresAt));
    }

    @Override
    public String hashRefreshToken(String presentedSecret) {
        if (presentedSecret == null || presentedSecret.isBlank()) {
            return "";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(presentedSecret.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw ErrorCode.INTERNAL_ERROR.of("refresh 摘要计算失败", ex);
        }
    }

    @Override
    public Optional<TokenClaims> verify(String accessTokenValue) {
        if (accessTokenValue == null || accessTokenValue.isBlank()) {
            return Optional.empty();
        }
        try {
            DecodedJWT decoded = JWT.require(algorithm).withIssuer(issuer).build().verify(accessTokenValue);
            // 不区分"签名错/过期/格式错"地返回 empty：错误细节会成为探测密钥的 oracle
            return Optional.of(toClaims(decoded));
        } catch (com.auth0.jwt.exceptions.JWTVerificationException ex) {
            return Optional.empty();
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }

    private static TokenClaims toClaims(DecodedJWT decoded) {
        // 缺声明 / 空串 / 非 UUID 一律走同一条非法令牌路径。原先靠 catch NullPointerException 兜，
        // 既把 NPE 当控制流用，也让"缺 role"和"缺 tenant"长得一模一样；这里显式判空，
        // 抛出的 V2Exception 仍由 verify 统一收敛成 empty（不给探测密钥留 oracle）。
        String subject = decoded.getSubject();
        String session = decoded.getClaim(CLAIM_SESSION).asString();
        String roleClaim = decoded.getClaim(CLAIM_ROLE).asString();
        Long tenant = decoded.getClaim(CLAIM_TENANT).asLong();
        Long tenantVersion = decoded.getClaim(CLAIM_TENANT_VERSION).asLong();
        Long passwordVersion = decoded.getClaim(CLAIM_PASSWORD_VERSION).asLong();
        if (subject == null || session == null || roleClaim == null
                || tenant == null || tenantVersion == null || passwordVersion == null) {
            throw ErrorCode.TENANT_CONTEXT_MISSING.of("令牌声明不完整");
        }
        ActorRole role;
        try {
            role = ActorRole.valueOf(roleClaim);
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.TENANT_CONTEXT_MISSING.of("令牌角色声明非法");
        }
        return new TokenClaims(decoded.getId(), PublicId.parse(subject), PublicId.parse(session),
                tenant, tenantVersion, passwordVersion, role,
                decoded.getIssuedAtAsInstant(),
                decoded.getExpiresAtAsInstant());
    }

    @Override
    public boolean isRevoked(String tokenId, Instant now) {
        return tokenId != null && revocations.isRevoked(tokenId, now);
    }

    @Override
    public void revoke(String tokenId, Instant notAfter) {
        revocations.revoke(tokenId, notAfter, "UNSPECIFIED");
    }

    /** 完整判定：签名有效 + 未过期 + 未被撤销。Web 过滤器只用这一个入口，避免各处自己拼条件。 */
    public Optional<TokenClaims> verifyActive(String accessTokenValue) {
        Instant now = time.now();
        return verify(accessTokenValue)
                .filter(claims -> !claims.expiredAt(now))
                .filter(claims -> !isRevoked(claims.tokenId(), now));
    }
}
