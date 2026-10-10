package com.feige.v2.identity.domain;

/** 学生认证方式：审核审计与证据保留周期都按类型区分。 */
public enum VerificationType {

    /** 上传学生证照片。 */
    STUDENT_CARD,
    /** 上传校园卡照片（卡面院校/姓名/学院信息可见）。 */
    CAMPUS_CARD,
    /** 上传在读证明/录取通知书。 */
    ENROLLMENT_PROOF,
    /** 学校邮箱验证码（自动通过，来源为 {@link VerificationSource#EDU_EMAIL_AUTO}）。 */
    EDU_EMAIL,
    /** 上传学信网/教务系统截图，人工核验在线报告。 */
    ACADEMIC_NETWORK,
    /** 线下人工窗口核验。 */
    OFFLINE_COUNTER;

    /** 需要上传证明材料、因此必须走签名 URL + 独立 ACL 的类型。 */
    public boolean requiresUploadedEvidence() {
        return this == STUDENT_CARD || this == CAMPUS_CARD || this == ENROLLMENT_PROOF
                || this == ACADEMIC_NETWORK;
    }

    public static VerificationType fromStorage(String raw) {
        DomainGuard.requireText(raw, com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED, "认证方式");
        return valueOf(raw.trim().toUpperCase());
    }
}
