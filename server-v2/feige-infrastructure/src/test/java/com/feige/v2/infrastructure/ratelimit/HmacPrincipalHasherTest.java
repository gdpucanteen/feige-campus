package com.feige.v2.infrastructure.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 桶 key 主体摘要：确定性、定长、域分离，弱密钥与空输入在构造/调用期拒绝。 */
class HmacPrincipalHasherTest {

    private static final byte[] KEY = "dev-only-phone-hmac-key-32-bytes".getBytes(StandardCharsets.UTF_8);

    @Test
    @DisplayName("同一输入得到同一 64 位十六进制摘要；不同输入不碰撞")
    void deterministicFixedLengthHex() {
        HmacPrincipalHasher hasher = new HmacPrincipalHasher(KEY);

        String first = hasher.apply("019517ef-aaaa-7abc-8def-0123456789ab");
        String second = hasher.apply("019517ef-aaaa-7abc-8def-0123456789ab");
        String other = hasher.apply("192.168.10.7");

        assertThat(first).isEqualTo(second).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(other).hasSize(64).isNotEqualTo(first);
    }

    @Test
    @DisplayName("与手机号索引（HmacIndexer）同钥不同域：同一原文两侧摘要必须不同")
    void domainSeparatedFromIdentityIndex() {
        HmacPrincipalHasher hasher = new HmacPrincipalHasher(KEY);
        com.feige.v2.infrastructure.security.HmacIndexer indexer =
                new com.feige.v2.infrastructure.security.HmacIndexer(KEY);

        String value = "cross-domain-probe-value";

        assertThat(hasher.apply(value)).isNotEqualTo(indexer.index(value));
    }

    @Test
    @DisplayName("密钥不足 32 字节或输入为空一律拒绝")
    void rejectsWeakKeyAndBlankInput() {
        assertThatThrownBy(() -> new HmacPrincipalHasher(new byte[16]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HmacPrincipalHasher(null))
                .isInstanceOf(IllegalArgumentException.class);

        HmacPrincipalHasher hasher = new HmacPrincipalHasher(KEY);
        assertThatThrownBy(() -> hasher.apply(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> hasher.apply("  ")).isInstanceOf(IllegalArgumentException.class);
    }
}
