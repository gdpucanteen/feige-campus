package com.feige.v2.commerce.domain.errand;

/** 用户异议状态（V4 词表）。 */
public enum ErrandDisputeStatus {
    NONE,
    OPEN,
    RESOLVED,
    REJECTED;

    public boolean open() {
        return this == OPEN;
    }
}
