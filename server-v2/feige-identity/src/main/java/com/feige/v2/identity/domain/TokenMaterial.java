package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * 已签发令牌的原始材料：明文只在签发的这一次响应里存在，仓储与日志一律不得保存 {@code value}。
 *
 * <p>{@code toString()} 掩码是硬要求——record 默认实现会把 JWT/refresh 明文连同对象一起
 * 打进异常堆栈和日志聚合器。
 */
public record TokenMaterial(String value, Instant expiresAt) {

    public TokenMaterial {
        Objects.requireNonNull(expiresAt, "expiresAt");
        DomainGuard.requireText(value, com.feige.v2.kernel.error.ErrorCode.INTERNAL_ERROR, "令牌材料");
    }

    public boolean expiredAt(Instant now) {
        return !now.isBefore(expiresAt);
    }

    @Override
    public String toString() {
        return "TokenMaterial{value=***" + (value == null ? 0 : value.length()) + " chars, expiresAt="
                + expiresAt + '}';
    }
}
