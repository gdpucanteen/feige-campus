package com.feige.v2.identity.domain;

/**
 * 设备会话状态。过期不单独建状态：到期时刻是事实，状态由 {@code TimeProvider} 现算，
 * 避免"过期任务没跑所以会话看起来还有效"。
 */
public enum SessionStatus {

    ACTIVE,
    REVOKED;

    public boolean usable() {
        return this == ACTIVE;
    }
}
