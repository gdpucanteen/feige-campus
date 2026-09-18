package com.feige.v2.contracts.access;

/** 学生认证状态。V2 不再保留 {@code alumniOnly} 字段，历史值只在离线 ETL 中转换。 */
public enum VerificationStatus {

    /** 从未提交认证。 */
    UNVERIFIED,
    PENDING,
    VERIFIED,
    REJECTED,
    /** 到期后由策略任务转入，不可逆，需重新提交。 */
    EXPIRED,
    /** 管理员撤销，必须带撤销原因与审计记录。 */
    REVOKED;

    public boolean verified() {
        return this == VERIFIED;
    }

    /** 是否可以被审核：只有 PENDING 与已过期的重新提交入口。 */
    public boolean reviewable() {
        return this == PENDING;
    }

    public static VerificationStatus fromStorage(String raw) {
        if (raw == null || raw.isBlank()) {
            return UNVERIFIED;
        }
        return valueOf(raw.trim().toUpperCase());
    }
}
