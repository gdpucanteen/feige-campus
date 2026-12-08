package com.feige.v2.identity.domain;

/**
 * 高风险管理动作：未绑定 MFA 的管理员一律拒绝（{@code AUTH_MFA_REQUIRED}）。
 *
 * <p>枚举而不是字符串，是为了让"哪些动作算高风险"成为可穷举审计的契约；
 * 新增动作时必须显式决定是否纳入 MFA 范围，不能靠配置里的拼写。
 */
public enum HighRiskAction {

    /** 变更学校访问策略/认证开关。 */
    ACCESS_POLICY_CHANGE,
    /** 学生认证审核（通过与驳回同等高风险，结论直接影响可见性）。 */
    STUDENT_VERIFICATION_REVIEW,
    /** 撤销已通过的学生认证。 */
    STUDENT_VERIFICATION_REVOKE,
    /** 管理员手动认证（线下窗口核验后直接落一条已通过的认证，与审核通过同档高风险）。 */
    STUDENT_VERIFICATION_GRANT,
    /** 封禁或解封账号。 */
    ACCOUNT_BAN,
    /** 禁言或解禁账号（只影响发内容，不影响登录；与封禁同口径要求二次因子）。 */
    ACCOUNT_MUTE,
    /** 创建或解除校级个人处分。 */
    SCHOOL_USER_SANCTION,
    /** 强制退款（由资金上下文在执行前调用本门禁）。 */
    FORCED_REFUND,
    /** 吊销他人设备会话。 */
    SESSION_REVOCATION,
    /** 管理员重置他人登录凭据（一次性临时密码经短信渠道投递）。 */
    CREDENTIAL_RESET,
    /** 授予或回收跨校角色。 */
    ROLE_GRANT,
    /** 修改平台级登录/密码/告警安全策略。 */
    SECURITY_POLICY_CHANGE,
    /** 增删管理后台 IP 白名单（直接改变管理端入口可达范围）。 */
    ADMIN_IP_WHITELIST_CHANGE,
    /** 提现放款（受理/确认到账/确认失败都推进真实资金去向，P1-05）。 */
    WITHDRAWAL_PAYOUT,
    /** 提现驳回（解冻回用户可用余额，P1-05）。 */
    WITHDRAWAL_REJECT,
    /** 管理端订单资金强操作（强制退款/放款/完结/取消/裁决，P1-05）。 */
    ORDER_FUNDS_ACTION;

    public boolean requiresSecondFactor() {
        return true;
    }
}
