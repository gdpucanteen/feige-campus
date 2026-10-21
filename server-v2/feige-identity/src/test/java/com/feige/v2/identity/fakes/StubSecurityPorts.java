package com.feige.v2.identity.fakes;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.domain.AccessTokenDraft;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.identity.domain.TokenMaterial;
import com.feige.v2.identity.port.HmacIndexer;
import com.feige.v2.identity.port.OtpPort;
import com.feige.v2.identity.port.PasswordHasher;
import com.feige.v2.identity.port.PasswordVerifier;
import com.feige.v2.identity.port.TokenIssuer;
import com.feige.v2.identity.port.TokenVerifier;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 安全端口的确定性替身：口令、令牌、HMAC、TOTP 全部用可预测算法替代。
 *
 * <p>刻意不复用真实密码学：这三类实现一旦在单测里出现，就会把"是否走了端口"和"算法对不对"混在一起，
 * 前者是本任务的验收对象，后者属于基础设施测试。
 */
public final class StubSecurityPorts {

    private StubSecurityPorts() {
    }

    /** 与 {@link PasswordVerifiers} 共享前缀，模拟"摘要自描述算法与 cost"。 */
    public static final class PasswordHashers implements PasswordHasher {

        static final String PREFIX = "$2y$12$stub$";

        private int hashes;

        @Override
        public String hash(String rawPassword) {
            hashes++;
            return PREFIX + sha256Prefix(rawPassword);
        }

        public int hashes() {
            return hashes;
        }
    }

    public static final class PasswordVerifiers implements PasswordVerifier {

        private int burns;
        private int comparisons;
        private String lastComparedRaw;

        @Override
        public boolean matches(String rawPassword, String passwordDigest) {
            comparisons++;
            lastComparedRaw = rawPassword;
            return passwordDigest != null && passwordDigest.equals(PasswordHashers.PREFIX + sha256Prefix(rawPassword));
        }

        @Override
        public boolean requiresRehash(String passwordDigest) {
            return !passwordDigest.startsWith(PasswordHashers.PREFIX);
        }

        @Override
        public void burnComparableVerificationTime(String rawPassword) {
            burns++;
            comparisons++;
            lastComparedRaw = rawPassword;
        }

        public int burns() {
            return burns;
        }

        public int comparisons() {
            return comparisons;
        }

        public String lastComparedRaw() {
            return lastComparedRaw;
        }
    }

    /**
     * 令牌替身：access 值形如 {@code AT[tokenId]}，refresh 哈希形如 {@code H(明文)}。
     *
     * <p>与 {@link TokenVerifiers} 共用同一注册表，模拟"同一套密钥体系签发与验签"。
     */
    public static final class TokenIssuers implements TokenIssuer {

        private final Map<String, TokenClaims> issued = new LinkedHashMap<>();
        private final Map<String, String> refreshHashes = new LinkedHashMap<>();
        private int counter;

        @Override
        public IssuedAccessToken issueAccessToken(AccessTokenDraft draft) {
            String tokenId = "at-" + (++counter);
            Instant expiresAt = draft.expiresAt();
            issued.put(tokenId, new TokenClaims(tokenId, draft.accountId(), draft.sessionId(), draft.tenantId(),
                    draft.tenantVersion(), draft.passwordVersion(), draft.role(), draft.issuedAt(), expiresAt));
            return new IssuedAccessToken(tokenId,
                    new TokenMaterial("AT[" + tokenId + "]", expiresAt));
        }

        @Override
        public IssuedRefreshToken issueRefreshToken(PublicId accountId, PublicId sessionId, Instant expiresAt) {
            String secret = "RT-" + (++counter) + '-' + sessionId.value();
            String hash = hashRefreshToken(secret);
            refreshHashes.put(hash, secret);
            return new IssuedRefreshToken(hash, new TokenMaterial(secret, expiresAt));
        }

        @Override
        public String hashRefreshToken(String presentedSecret) {
            Objects.requireNonNull(presentedSecret, "presentedSecret");
            return "H(" + sha256Prefix(presentedSecret) + ')';
        }

        public Map<String, TokenClaims> issued() {
            return issued;
        }

        public int issuedCount() {
            return counter;
        }
    }

    public static final class TokenVerifiers implements TokenVerifier, Snapshotable {

        private final Map<String, TokenClaims> registry;
        private final Map<String, Instant> denylist = new LinkedHashMap<>();
        private int signatureFailures;

        public TokenVerifiers(Map<String, TokenClaims> registry) {
            this.registry = registry;
        }

        @Override
        public Optional<TokenClaims> verify(String accessTokenValue) {
            if (accessTokenValue == null || !accessTokenValue.startsWith("AT[") || !accessTokenValue.endsWith("]")) {
                signatureFailures++;
                return Optional.empty();
            }
            String tokenId = accessTokenValue.substring(3, accessTokenValue.length() - 1);
            TokenClaims claims = registry.get(tokenId);
            if (claims == null) {
                signatureFailures++;
                return Optional.empty();
            }
            return Optional.of(claims);
        }

        @Override
        public boolean isRevoked(String tokenId, Instant now) {
            Instant notAfter = denylist.get(tokenId);
            return notAfter != null && now.isBefore(notAfter);
        }

        @Override
        public void revoke(String tokenId, Instant notAfter) {
            denylist.put(tokenId, notAfter);
        }

        public int signatureFailures() {
            return signatureFailures;
        }

        public int denylistSize() {
            return denylist.size();
        }

        @Override
        public Object snapshotState() {
            return new LinkedHashMap<>(denylist);
        }

        @Override
        @SuppressWarnings("unchecked")
        public void restoreState(Object state) {
            denylist.clear();
            denylist.putAll((Map<String, Instant>) state);
        }
    }

    /** 学号索引替身：digest 与 HMAC 索引使用不同前缀与不同派生方式，满足"两者不得同源"。 */
    public static final class HmacIndexers implements HmacIndexer {

        private final List<String> indexed = new ArrayList<>();

        @Override
        public String digest(String plaintext) {
            return "DIG-" + sha256Prefix("digest|" + plaintext);
        }

        @Override
        public String index(String plaintext) {
            indexed.add(plaintext);
            return "IDX-" + sha256Prefix("index|" + plaintext);
        }

        /** 用于断言"实现确实拿到过明文"，同时验证 domain 之外没有留存明文。 */
        public List<String> seenPlaintexts() {
            return List.copyOf(indexed);
        }
    }

    /** TOTP 替身：固定校验码 {@code 123456}，并跟踪票据状态。 */
    public static final class Otps implements OtpPort {

        public static final String VALID_CODE = "123456";

        private final Map<String, Pending> pending = new LinkedHashMap<>();
        private final Map<String, PublicId> bound = new LinkedHashMap<>();
        private final List<String> verifiedCodes = new ArrayList<>();
        private int tickets;

        @Override
        public Enrollment begin(PublicId accountId, long tenantId, String issuerLabel, Instant now, Duration ttl) {
            String secretRef = "otp://" + issuerLabel + '/' + accountId.value() + '/' + (++tickets);
            pending.put(secretRef, new Pending(accountId, tenantId, now.plus(ttl)));
            return new Enrollment(secretRef, "otpauth://totp/" + secretRef + "?secret=SHARED-SECRET",
                    now.plus(ttl));
        }

        @Override
        public boolean verify(String secretRef, String code, Instant now) {
            verifiedCodes.add(secretRef + '=' + code);
            boolean known = pending.containsKey(secretRef) || bound.containsKey(secretRef);
            return known && VALID_CODE.equals(code);
        }

        @Override
        public boolean pendingTicketValid(String secretRef, PublicId accountId, Instant now) {
            Pending ticket = pending.get(secretRef);
            return ticket != null && ticket.accountId().equals(accountId) && now.isBefore(ticket.expiresAt());
        }

        @Override
        public void confirmBinding(String secretRef, PublicId accountId) {
            if (pending.remove(secretRef) == null) {
                throw ErrorCode.CONFLICT.of("绑定票据不存在或已被消费");
            }
            bound.put(secretRef, accountId);
        }

        @Override
        public void invalidate(String secretRef, String reason) {
            pending.remove(secretRef);
            bound.remove(secretRef);
        }

        public List<String> verifiedCodes() {
            return List.copyOf(verifiedCodes);
        }

        public boolean isBound(String secretRef) {
            return bound.containsKey(secretRef);
        }

        private record Pending(PublicId accountId, long tenantId, Instant expiresAt) {
        }
    }

    /** 稳定的短摘要：只为 fake 内部的等值比较，不承担安全强度。 */
    static String sha256Prefix(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(24);
            for (int i = 0; i < 12; i++) {
                builder.append(Character.forDigit((digest[i] >> 4) & 0xF, 16));
                builder.append(Character.forDigit(digest[i] & 0xF, 16));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("测试环境缺少 SHA-256", ex);
        }
    }
}
