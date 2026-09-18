package com.feige.v2.identity.domain;

/** 会话撤销原因：审计与"是否可自助恢复"的判定依据。 */
public enum RevocationReason {

    /** 用户在该设备主动登出。 */
    LOGOUT,
    /** 用户选择"退出所有设备"。 */
    LOGOUT_EVERYWHERE,
    /** 管理员吊销可疑设备会话。 */
    ADMIN_REVOKE,
    /** 账号被封禁。 */
    ACCOUNT_BANNED,
    /** 账号注销。 */
    ACCOUNT_DELETED,
    /** 密码旋转后旧登录态一律失效。 */
    PASSWORD_ROTATED,
    /** refresh 轮换的正常一步：父会话用完即弃，重放检测的判据就是它已带子会话。 */
    ROTATED,
    /** 检测到 refresh 重放，整条会话族撤销。 */
    REFRESH_REPLAY,
    /** 切校导致旧租户令牌作废。 */
    STALE_TENANT,
    /** 会话自然过期时的落库标记。 */
    EXPIRED;

    public boolean drivenByReplay() {
        return this == REFRESH_REPLAY;
    }

    /** 重放属于安全事件，必须能与其他撤销原因区分地留在审计里。 */
    public boolean securityIncident() {
        return this == REFRESH_REPLAY || this == ADMIN_REVOKE || this == PASSWORD_ROTATED;
    }
}
