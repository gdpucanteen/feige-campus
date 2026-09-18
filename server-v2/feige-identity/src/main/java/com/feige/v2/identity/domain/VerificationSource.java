package com.feige.v2.identity.domain;

/** 认证结论的来源：区分"谁给出的结论"，出问题时才能定位是模型误判还是人工放水。 */
public enum VerificationSource {

    /** 管理员逐条人工审核。 */
    MANUAL_REVIEW,
    /** 学校邮箱域名 + 验证码自动通过。 */
    EDU_EMAIL_AUTO,
    /** OCR + 名单比对自动通过（仍需可追溯的证据快照）。 */
    OCR_AUTO,
    /** 教务/学信名单一键比对。 */
    REGISTRY_MATCH,
    /** 历史数据一次性导入（只读，不允许作为 V2 新结论来源）。 */
    LEGACY_IMPORT;

    public boolean automated() {
        return this == EDU_EMAIL_AUTO || this == OCR_AUTO || this == REGISTRY_MATCH;
    }

    /** V2 新提交不接受 LEGACY_IMPORT：历史结论必须重新核验，避免把 V1 的错误固化成 V2 事实。 */
    public boolean acceptableForNewSubmission() {
        return this != LEGACY_IMPORT;
    }
}
