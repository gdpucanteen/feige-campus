package com.feige.v2.commerce.domain.errand;

/** 证据状态（V4 词表）。 */
public enum ErrandEvidenceStatus {
    PENDING,
    ACCEPTED,
    REJECTED,
    MISSING,
    EXPIRED;

    /** 用户侧可见的合格证据。 */
    public boolean qualified() {
        return this == ACCEPTED;
    }
}
