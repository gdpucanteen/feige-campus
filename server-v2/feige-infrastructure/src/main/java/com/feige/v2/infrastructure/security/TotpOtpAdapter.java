package com.feige.v2.infrastructure.security;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.port.OtpPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 管理员 TOTP 二次因子适配器（满足 {@link OtpPort}）。
 *
 * <p>共享密钥从生成到使用全程加密：{@link #begin} 现场生成 160 位随机密钥，明文只出现在
 * provisioning URI 里一次；落库的是 AES-256-GCM 容器，AAD 绑定 {@code secretRef}，
 * 因此把某行的密文搬到另一行会直接解密失败。
 *
 * <p>重放保护按"时间步"而不是"码值"记账：同一 30 秒窗口内第二次提交同一个码必须失败，
 * 而窗口滑动后旧码本来就落在容差之外。写入走 {@link MfaTicketStore#consumeCode} 的 CAS，
 * 否则两个并发请求会同时通过"读—比—写"的间隙。
 */
public final class TotpOtpAdapter implements OtpPort {

    private final MfaTicketStore store;
    private final AesGcmCipher cipher;
    private final SecureRandom random;
    private final com.feige.v2.kernel.time.TimeProvider clock;

    public TotpOtpAdapter(MfaTicketStore store, AesGcmCipher cipher) {
        this(store, cipher, com.feige.v2.kernel.time.TimeProvider.system());
    }

    /** 生产装配与测试共用：时钟可注入，票据过期判定不再依赖系统墙钟。 */
    public TotpOtpAdapter(MfaTicketStore store, AesGcmCipher cipher,
                          com.feige.v2.kernel.time.TimeProvider clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.random = new SecureRandom();
    }

    @Override
    public Enrollment begin(PublicId accountId, long tenantId, String issuerLabel, Instant now, Duration ttl) {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(now, "now");
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw ErrorCode.VALIDATION_FAILED.of("绑定票据有效期必须为正");
        }
        byte[] secret = new byte[Totp.SECRET_BYTES];
        random.nextBytes(secret);
        String secretRef = "mfa/" + accountId.value() + "/" + PublicId.random().value();
        Instant expiresAt = now.plus(ttl);
        String uri = provisioningUri(issuerLabel, accountId, secret);
        try {
            store.insert(new MfaTicketStore.Ticket(secretRef, accountId, tenantId,
                    cipher.encrypt(secret, aad(secretRef)), AesGcmCipher.sha256Hex(
                    uri.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                    MfaTicketStore.Ticket.State.PENDING, now, expiresAt, null, null, null));
        } finally {
            java.util.Arrays.fill(secret, (byte) 0);
        }
        return new Enrollment(secretRef, uri, expiresAt);
    }

    @Override
    public boolean verify(String secretRef, String code, Instant now) {
        if (secretRef == null || code == null) {
            return false;
        }
        Optional<MfaTicketStore.Ticket> loaded = store.find(secretRef);
        if (loaded.isEmpty()) {
            return false;
        }
        MfaTicketStore.Ticket ticket = loaded.get();
        if (ticket.state() == MfaTicketStore.Ticket.State.PENDING && ticket.expiredAt(now)) {
            store.transition(secretRef, MfaTicketStore.Ticket.State.PENDING, MfaTicketStore.Ticket.State.EXPIRED, now,
                    "TICKET_EXPIRED");
            return false;
        }
        // expires_at 只约束未确认的绑定票据：确认之后密钥长期有效，否则管理员绑完 MFA 十分钟后就把自己锁在门外。
        if (ticket.state() != MfaTicketStore.Ticket.State.CONFIRMED
                && ticket.state() != MfaTicketStore.Ticket.State.PENDING) {
            return false;
        }
        long currentStep = Totp.stepOf(now.getEpochSecond());
        long matchedStep = Long.MIN_VALUE;
        byte[] secret = cipher.decrypt(ticket.secretCiphertext(), aad(secretRef));
        try {
            for (int drift = -Totp.ALLOWED_DRIFT_STEPS; drift <= Totp.ALLOWED_DRIFT_STEPS; drift++) {
                if (Totp.matches(code, Totp.code(secret, currentStep + drift))) {
                    matchedStep = currentStep + drift;
                    break;
                }
            }
        } finally {
            java.util.Arrays.fill(secret, (byte) 0);
        }
        if (matchedStep == Long.MIN_VALUE) {
            return false;
        }
        String stepHash = stepHash(secretRef, matchedStep);
        if (stepHash.equals(ticket.lastUsedCodeHash())) {
            // 同一时间步只用一次：码本身正确也必须拒绝，否则 30 秒窗口内可重放。
            return false;
        }
        return store.consumeCode(secretRef, ticket.lastUsedCodeHash(), stepHash);
    }

    @Override
    public boolean pendingTicketValid(String secretRef, PublicId accountId, Instant now) {
        return store.find(secretRef)
                .filter(ticket -> ticket.state() == MfaTicketStore.Ticket.State.PENDING)
                .filter(ticket -> ticket.accountId().equals(accountId))
                .filter(ticket -> !ticket.expiredAt(now))
                .isPresent();
    }

    @Override
    public void confirmBinding(String secretRef, PublicId accountId) {
        MfaTicketStore.Ticket ticket = store.find(secretRef)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("绑定票据不存在"));
        if (!ticket.accountId().equals(accountId)) {
            throw ErrorCode.ACCESS_DENIED.of("绑定票据不属于该账号");
        }
        if (ticket.state() == MfaTicketStore.Ticket.State.CONFIRMED) {
            return;
        }
        if (ticket.state() != MfaTicketStore.Ticket.State.PENDING) {
            throw ErrorCode.CONFLICT.of("绑定票据状态为 " + ticket.state() + "，不可确认");
        }
        Instant now = clock.now();
        if (ticket.expiredAt(now)) {
            store.transition(secretRef, MfaTicketStore.Ticket.State.PENDING, MfaTicketStore.Ticket.State.EXPIRED, now,
                    "TICKET_EXPIRED");
            throw ErrorCode.CONFLICT.of("绑定票据已过期，请重新领取");
        }
        if (!store.transition(secretRef, MfaTicketStore.Ticket.State.PENDING, MfaTicketStore.Ticket.State.CONFIRMED,
                now, null)) {
            throw ErrorCode.CONFLICT.of("绑定票据已被并发确认");
        }
    }

    @Override
    public void invalidate(String secretRef, String reason) {
        store.find(secretRef).ifPresent(ticket -> store.transition(secretRef, ticket.state(),
                MfaTicketStore.Ticket.State.INVALIDATED, clock.now(), reason));
    }

    private static String provisioningUri(String issuerLabel, PublicId accountId, byte[] secret) {
        String label = issuerLabel == null || issuerLabel.isBlank() ? "feige-campus" : issuerLabel;
        return "otpauth://totp/" + urlEncode(label) + ':' + accountId.value()
                + "?secret=" + Totp.base32(secret)
                + "&issuer=" + urlEncode(label)
                + "&algorithm=SHA1&digits=" + Totp.DIGITS + "&period=" + Totp.STEP_SECONDS;
    }

    /** AAD 把密文钉在自己所属的票据上：跨行搬运密文会认证失败，而不是静默换绑。 */
    private static String aad(String secretRef) {
        return "mfa-secret:" + secretRef;
    }

    private static String stepHash(String secretRef, long step) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest((secretRef + ':' + step)
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw ErrorCode.INTERNAL_ERROR.of("SHA-256 不可用", ex);
        }
    }

    private static String urlEncode(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
    }
}
