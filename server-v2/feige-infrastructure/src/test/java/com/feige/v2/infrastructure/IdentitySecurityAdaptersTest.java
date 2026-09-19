package com.feige.v2.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;


import com.feige.v2.identity.port.OtpPort;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.infrastructure.security.BcryptPasswordAdapter;
import com.feige.v2.infrastructure.security.MfaTicketStore;
import com.feige.v2.infrastructure.security.StudentIdentifierIndex;
import com.feige.v2.infrastructure.security.Totp;
import com.feige.v2.infrastructure.security.TotpOtpAdapter;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 身份链路的安全适配器（口令摘要、学号索引、TOTP 二次因子）。
 *
 * <p>这一层没有数据库参与，全部是可判定的密码学行为；任何"看起来通过"的断言都不写。
 */
class IdentitySecurityAdaptersTest {

    private static final byte[] INDEX_KEY = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final byte[] OTHER_INDEX_KEY =
            "fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.UTF_8);
    private static final byte[] CIPHER_KEY = "abcdef0123456789abcdef0123456789".getBytes(StandardCharsets.UTF_8);
    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

    private final PublicId admin = PublicId.random();

    // ---------------------------------------------------------------- 口令

    @Test
    @DisplayName("BCrypt 摘要自描述并可校验；错误口令与坏摘要都只返回 false")
    void bcryptRoundTrip() {
        BcryptPasswordAdapter bcrypt = new BcryptPasswordAdapter(10);
        String digest = bcrypt.hash("Correect-Horse-7");

        assertThat(digest).startsWith("$2b$10$").hasSize(60);
        assertThat(bcrypt.matches("Correect-Horse-7", digest)).isTrue();
        assertThat(bcrypt.matches("correect-horse-7", digest)).isFalse();
        assertThat(bcrypt.matches("Correect-Horse-7", "$2b$10$not-a-real-digest")).isFalse();
        assertThat(bcrypt.matches("Correect-Horse-7", null)).isFalse();
    }

    @Test
    @DisplayName("摘要不含明文，且 cost 提升时要求透明重算")
    void bcryptDetectsCostUpgrade() {
        BcryptPasswordAdapter cheap = new BcryptPasswordAdapter(10);
        BcryptPasswordAdapter strong = new BcryptPasswordAdapter(11);
        String digest = cheap.hash("rotate-me");

        assertThat(digest).doesNotContain("rotate-me");
        assertThat(cheap.requiresRehash(digest)).isFalse();
        assertThat(strong.requiresRehash(digest)).isTrue();
        assertThat(strong.matches("rotate-me", digest)).isTrue();
        assertThat(strong.requiresRehash("garbage")).isTrue();
    }

    @Test
    @DisplayName("拒绝弱 cost 与超过 BCrypt 72 字节上限的口令")
    void bcryptRejectsUnsafeInput() {
        assertThatThrownBy(() -> new BcryptPasswordAdapter(8)).isInstanceOf(V2Exception.class);
        BcryptPasswordAdapter bcrypt = new BcryptPasswordAdapter(10);
        assertThatThrownBy(() -> bcrypt.hash("x".repeat(73))).isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> bcrypt.hash("")).isInstanceOf(V2Exception.class);
        bcrypt.burnComparableVerificationTime("anything");
    }

    // ---------------------------------------------------------------- 学号索引

    @Test
    @DisplayName("无密钥摘要与带密钥索引互不替代；换密钥只影响索引列")
    void digestAndIndexUseDifferentKeySystems() {
        StudentIdentifierIndex index = new StudentIdentifierIndex(INDEX_KEY);
        StudentIdentifierIndex other = new StudentIdentifierIndex(OTHER_INDEX_KEY);

        assertThat(index.digest("20210101")).isEqualTo(index.digest("20210101"));
        assertThat(index.digest("20210101")).isEqualTo(
                com.feige.v2.infrastructure.security.AesGcmCipher.sha256Hex("20210101".getBytes(StandardCharsets.UTF_8)));
        assertThat(index.index("20210101")).isNotEqualTo(other.index("20210101"));
        assertThat(index.index("20210101")).isNotEqualTo(index.digest("20210101"));
    }

    @Test
    @DisplayName("全角、大小写与首尾空格归一后产生同一索引，避免同学号双登记")
    void normalisesBeforeIndexing() {
        StudentIdentifierIndex index = new StudentIdentifierIndex(INDEX_KEY);
        String canonical = index.index("st20210101");

        assertThat(index.index("  ST20210101 ")).isEqualTo(canonical);
        assertThat(index.index("ｓｔ２０２１０１０１")).isEqualTo(canonical);
        assertThat(index.matches("ST20210101", canonical)).isTrue();
        assertThatThrownBy(() -> index.index("   ")).isInstanceOf(V2Exception.class);
    }

    // ---------------------------------------------------------------- TOTP

    @Test
    @DisplayName("绑定票据只对领取它的那个账号有效，过期即作废")
    void ticketIsBoundToItsAccountAndTtl() {
        TotpOtpAdapter otp = adapter();
        OtpPort.Enrollment ticket = otp.begin(admin, 100L, "feige-campus-admin", T0, Duration.ofMinutes(10));

        assertThat(otp.pendingTicketValid(ticket.secretRef(), admin, T0)).isTrue();
        assertThat(otp.pendingTicketValid(ticket.secretRef(), PublicId.random(), T0)).isFalse();
        assertThat(otp.pendingTicketValid(ticket.secretRef(), admin, T0.plus(Duration.ofMinutes(10))))
                .as("到期后不能再被确认")
                .isFalse();
        assertThat(ticket.toString()).doesNotContain(ticket.provisioningUri());
    }

    @Test
    @DisplayName("当前时间步的码通过，同一码二次提交被拒；相邻步的码仍可用")
    void verifyAcceptsCurrentStepAndBlocksReplay() {
        MfaTicketStore store = new MfaTicketStore.InMemory();
        TotpOtpAdapter otp = new TotpOtpAdapter(store, new AesGcmCipher(CIPHER_KEY), () -> T0);
        OtpPort.Enrollment ticket = otp.begin(admin, 100L, "feige", T0, Duration.ofMinutes(10));
        bound(otp, ticket);
        byte[] secret = secretOf(ticket);
        long step = Totp.stepOf(T0.getEpochSecond());

        String code = Totp.code(secret, step);
        assertThat(otp.verify(ticket.secretRef(), code, T0)).isTrue();
        assertThat(otp.verify(ticket.secretRef(), code, T0))
                .as("同一时间步重放必须失败")
                .isFalse();
        assertThat(otp.verify(ticket.secretRef(), Totp.code(secret, step + 400), T0))
                .as("超出 ±1 步容差的码必须失败")
                .isFalse();
        assertThat(otp.verify(ticket.secretRef(), Totp.code(secret, step + 1), T0.plusSeconds(Totp.STEP_SECONDS)))
                .isTrue();
    }

    @Test
    @DisplayName("确认后的票据不能改绑他人，重复确认幂等")
    void confirmBindingCannotBeHijacked() {
        TotpOtpAdapter otp = adapter();
        OtpPort.Enrollment ticket = otp.begin(admin, 100L, "feige", T0, Duration.ofMinutes(10));

        PublicId intruder = PublicId.random();
        assertThatThrownBy(() -> otp.confirmBinding(ticket.secretRef(), intruder))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);

        otp.confirmBinding(ticket.secretRef(), admin);
        otp.confirmBinding(ticket.secretRef(), admin);
        assertThat(otp.verify(ticket.secretRef(),
                Totp.code(secretOf(ticket), Totp.stepOf(T0.getEpochSecond()) + 400), T0))
                .as("超出容差窗口的码不得通过")
                .isFalse();
    }

    @Test
    @DisplayName("未确认的过期票据落到 EXPIRED；确认后的密钥不受票据 TTL 影响")
    void expiryAppliesOnlyToPendingTickets() {
        MfaTicketStore store = new MfaTicketStore.InMemory();
        TotpOtpAdapter otp = new TotpOtpAdapter(store, new AesGcmCipher(CIPHER_KEY), () -> T0);
        OtpPort.Enrollment stale = otp.begin(admin, 100L, "feige", T0, Duration.ofMinutes(10));
        Duration later = Duration.ofMinutes(30);

        assertThat(otp.verify(stale.secretRef(), Totp.code(secretOf(stale), Totp.stepOf(T0.plus(later).getEpochSecond())),
                T0.plus(later))).isFalse();
        assertThat(store.find(stale.secretRef()).orElseThrow().state())
                .isEqualTo(MfaTicketStore.Ticket.State.EXPIRED);
        assertThatThrownBy(() -> otp.confirmBinding(stale.secretRef(), admin)).isInstanceOf(V2Exception.class);

        OtpPort.Enrollment enrolled = otp.begin(admin, 100L, "feige", T0, Duration.ofMinutes(10));
        otp.confirmBinding(enrolled.secretRef(), admin);
        byte[] secret = secretOf(enrolled);
        Instant muchLater = T0.plus(Duration.ofDays(3));
        assertThat(otp.verify(enrolled.secretRef(), Totp.code(secret, Totp.stepOf(muchLater.getEpochSecond())),
                muchLater))
                .as("管理员绑定成功一周后仍要能登录：票据 TTL 不是密钥寿命")
                .isTrue();
    }

    @Test
    @DisplayName("撤销绑定后任何码都失效，并留下原因")
    void invalidationKillsTheSecret() {
        MfaTicketStore store = new MfaTicketStore.InMemory();
        TotpOtpAdapter otp = new TotpOtpAdapter(store, new AesGcmCipher(CIPHER_KEY), () -> T0);
        OtpPort.Enrollment ticket = otp.begin(admin, 100L, "feige", T0, Duration.ofMinutes(10));
        otp.confirmBinding(ticket.secretRef(), admin);
        byte[] secret = secretOf(ticket);
        long step = Totp.stepOf(T0.getEpochSecond());

        assertThat(otp.verify(ticket.secretRef(), Totp.code(secret, step), T0)).isTrue();
        otp.invalidate(ticket.secretRef(), "ADMIN_KILLED_MFA");
        MfaTicketStore.Ticket killed = store.find(ticket.secretRef()).orElseThrow();
        assertThat(killed.state()).isEqualTo(MfaTicketStore.Ticket.State.INVALIDATED);
        assertThat(killed.invalidatedReason()).isEqualTo("ADMIN_KILLED_MFA");
        assertThat(otp.verify(ticket.secretRef(), Totp.code(secret, step), T0)).isFalse();
    }

    @Test
    @DisplayName("密文与 secretRef 通过 AAD 绑定：搬到别人的票据上直接解不开")
    void ciphertextCannotBeMovedBetweenTickets() {
        MfaTicketStore store = new MfaTicketStore.InMemory();
        TotpOtpAdapter otp = new TotpOtpAdapter(store, new AesGcmCipher(CIPHER_KEY), () -> T0);
        OtpPort.Enrollment real = otp.begin(admin, 100L, "feige", T0, Duration.ofMinutes(10));
        byte[] stolenCiphertext = store.find(real.secretRef()).orElseThrow().secretCiphertext();

        // 模拟拖库后把 A 行的密文逐行搬到 B 行：绕开 begin 直接写库。
        MfaTicketStore forged = new MfaTicketStore.InMemory();
        forged.insert(new MfaTicketStore.Ticket("mfa/victim", admin, 100L, stolenCiphertext, "digest",
                MfaTicketStore.Ticket.State.CONFIRMED, T0, T0.plus(Duration.ofDays(3650)), null, null, null));
        TotpOtpAdapter victim = new TotpOtpAdapter(forged, new AesGcmCipher(CIPHER_KEY));

        assertThatThrownBy(() -> victim.verify("mfa/victim", Totp.code(secretOf(real),
                Totp.stepOf(T0.getEpochSecond())), T0))
                .as("AAD 不一致必须解密失败，而不是把 A 的密钥当成 B 的")
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("Base32 往返并拒绝非字母表字符")
    void base32RoundTrips() {
        byte[] secret = new byte[Totp.SECRET_BYTES];
        for (int i = 0; i < secret.length; i++) {
            secret[i] = (byte) (i * 7 + 3);
        }
        String encoded = Totp.base32(secret);
        assertThat(encoded).doesNotContain("=").isEqualTo(encoded.toUpperCase());
        assertThat(Totp.base32Decode(encoded)).isEqualTo(secret);
        assertThat(Totp.base32Decode(encoded.toLowerCase())).isEqualTo(secret);
        assertThatThrownBy(() -> Totp.base32Decode("1!3")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("RFC 6238 校验码是 6 位十进制，且不同时间步几乎必然不同")
    void codeIsSixDigitsAndStepDependent() {
        byte[] secret = Totp.base32Decode("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ");
        String code = Totp.code(secret, 1234567890L);
        assertThat(code).hasSize(6).matches("\\d{6}");
        assertThat(Totp.code(secret, 1234567891L)).isNotEqualTo(code);
        assertThat(Totp.matches(code, code)).isTrue();
        assertThat(Totp.matches(code, "000000")).isFalse();
        assertThat(Totp.matches(null, code)).isFalse();
    }

    private TotpOtpAdapter adapter() {
        return new TotpOtpAdapter(new MfaTicketStore.InMemory(), new AesGcmCipher(CIPHER_KEY), () -> T0);
    }

    private void bound(TotpOtpAdapter otp, OtpPort.Enrollment ticket) {
        otp.confirmBinding(ticket.secretRef(), admin);
    }

    /** 从 provisioning URI 里取回共享密钥：等价于真实设备上 Authenticator 扫码得到的内容。 */
    private static byte[] secretOf(OtpPort.Enrollment enrollment) {
        String uri = enrollment.provisioningUri();
        String secret = uri.substring(uri.indexOf("secret=") + "secret=".length());
        return Totp.base32Decode(secret.split("&")[0]);
    }
}
