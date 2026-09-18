package com.feige.v2.identity.domain;

/** 学校（租户）状态。DISABLED 学校在 V2 里只读：不能登录进、不能切进、不能提交认证。 */
public enum SchoolStatus {

    ACTIVE,
    DISABLED,
    /** 归档：历史数据仍可读（资金追溯），但不再接受任何写入。 */
    ARCHIVED;

    public boolean acceptsWrites() {
        return this == ACTIVE;
    }
}
