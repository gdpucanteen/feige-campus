package com.feige.v2.identity.domain;

import java.util.Objects;

/**
 * 学号的不可逆落库形态：{@code digest} 与密文列配对用于校验，{@code hmacIndex} 用于等值查询。
 *
 * <p>两者都由 port 计算（domain 不做密码学），密钥体系相互独立：HMAC 索引密钥轮换只需重建索引列，
 * 不影响摘要列，反之亦然。
 */
public record StudentNumberFingerprint(String digest, String hmacIndex, String maskedValue) {

    public StudentNumberFingerprint {
        DomainGuard.requireText(digest, com.feige.v2.kernel.error.ErrorCode.INTERNAL_ERROR, "学号摘要");
        DomainGuard.requireText(hmacIndex, com.feige.v2.kernel.error.ErrorCode.INTERNAL_ERROR, "学号 HMAC 索引");
        DomainGuard.requireText(maskedValue, com.feige.v2.kernel.error.ErrorCode.INTERNAL_ERROR, "学号掩码");
        if (digest.equals(hmacIndex)) {
            throw new IllegalStateException("学号摘要与 HMAC 索引不得使用同一算法输出");
        }
        if (!maskedValue.contains("*")) {
            throw new IllegalStateException("学号掩码必须已脱敏");
        }
    }

    public static StudentNumberFingerprint of(String digest, String hmacIndex, StudentNumber number) {
        Objects.requireNonNull(number, "number");
        return new StudentNumberFingerprint(digest, hmacIndex, number.masked());
    }

    @Override
    public String toString() {
        return "StudentNumberFingerprint{masked=" + maskedValue + '}';
    }
}
