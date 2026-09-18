package com.feige.v2.bootstrap.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Base64;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 启动期密钥与令牌参数校验：坏配置必须在绑定阶段炸掉，而不是等第一个登录请求。 */
class V2SecretsTest {

    private static final String SECRET_32 = "0123456789abcdef0123456789abcdef";
    private static final String AES_B64 = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String HMAC_B64 = Base64.getEncoder().encodeToString(new byte[33]);

    private static V2Secrets valid() {
        return new V2Secrets(new V2Secrets.Jwt(SECRET_32, "fedcba9876543210fedcba9876543210", "feige-campus-v2",
                Duration.ofMinutes(15), Duration.ofDays(30)),
                new V2Secrets.Crypto(AES_B64, HMAC_B64));
    }

    @Test
    @DisplayName("合规参数通过，且密钥原文不进 toString")
    void acceptsCompliantConfig() {
        V2Secrets secrets = valid();

        assertThat(secrets.aesKey()).hasSize(32);
        assertThat(secrets.phoneHmacKey()).hasSize(33);
        assertThat(secrets.jwtAccessKey()).hasSize(32);
        assertThat(secrets.toString())
                .doesNotContain(SECRET_32)
                .doesNotContain(AES_B64)
                .contains("accessKeyBytes=32");
    }

    @Test
    @DisplayName("弱/缺失/同-key/超长 TTL/错长度 AES 全部在构造期拒绝")
    void rejectsUnsafeConfig() {
        assertThatThrownBy(() -> new V2Secrets(new V2Secrets.Jwt("short",
                "another-secret-value-that-is-long-enough-32b", "iss",
                Duration.ofMinutes(5), Duration.ofHours(1)), new V2Secrets.Crypto(AES_B64, HMAC_B64)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_ACCESS_SECRET");

        V2Secrets base = valid();
        assertThatThrownBy(() -> new V2Secrets(new V2Secrets.Jwt(SECRET_32, SECRET_32, "iss",
                Duration.ofMinutes(5), Duration.ofHours(1)), base.crypto()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("不得相同");

        assertThatThrownBy(() -> new V2Secrets(new V2Secrets.Jwt(SECRET_32,
                "another-secret-value-that-is-long-enough-32b", "iss",
                Duration.ofMinutes(16), Duration.ofHours(1)), base.crypto()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("不得超过");

        // access 必须落在 15 分钟上限之内，否则先撞上限、根本走不到顺序检查。
        assertThatThrownBy(() -> new V2Secrets(new V2Secrets.Jwt(SECRET_32,
                "another-secret-value-that-is-long-enough-32b", "iss",
                Duration.ofMinutes(5), Duration.ofMinutes(1)), base.crypto()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("refresh-ttl 必须长于 access-ttl");

        assertThatThrownBy(() -> new V2Secrets(base.jwt(),
                new V2Secrets.Crypto(Base64.getEncoder().encodeToString(new byte[31]), HMAC_B64)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("正好 32 字节");

        assertThatThrownBy(() -> new V2Secrets(base.jwt(), new V2Secrets.Crypto("not-base64!!", HMAC_B64)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("不是合法 base64");
    }

    @Test
    @DisplayName("issuer 缺失被拒：没有签发方就无法拒绝跨环境令牌重放")
    void rejectsMissingIssuer() {
        V2Secrets base = valid();
        assertThatThrownBy(() -> new V2Secrets(new V2Secrets.Jwt(base.jwt().accessSecret(),
                base.jwt().refreshSecret(), "  ", Duration.ofMinutes(10), Duration.ofDays(1)), base.crypto()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("issuer");
    }
}
