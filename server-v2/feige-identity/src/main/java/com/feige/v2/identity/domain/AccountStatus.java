package com.feige.v2.identity.domain;

/** 账号状态机：ACTIVE -> DISABLED ->（解封）ACTIVE；任意非 DELETED 可进入 DELETED（软删）。 */
public enum AccountStatus {

    ACTIVE,
    /** 管理员封禁；必须留操作者与原因，登录与令牌校验一律拒绝。 */
    DISABLED,
    /** 用户注销：保留账号墓碑与数据保留事实，不得物理删除。 */
    DELETED;

    public boolean loginAllowed() {
        return this == ACTIVE;
    }

    public static AccountStatus fromStorage(String raw) {
        if (raw == null || raw.isBlank()) {
            return ACTIVE;
        }
        return valueOf(raw.trim().toUpperCase());
    }
}
