package com.feige.v2.identity.domain;

/** 账号-学校关系状态。非 ACTIVE 的关系既不参与切校授权，也不进入 viewScope。 */
public enum MembershipStatus {

    ACTIVE,
    SUSPENDED,
    REVOKED;

    public boolean grantsAccess() {
        return this == ACTIVE;
    }
}
