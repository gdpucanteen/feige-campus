package com.feige.v2.contracts.tenant;

/** V2 角色模型：只有服务端签发的 JWT 可以决定角色，客户端字段一律不参与判定。 */
public enum ActorRole {

    /** 未登录访客。 */
    ANONYMOUS,
    /** 已注册学生（是否通过学生认证由 {@code VerificationStatus} 表达）。 */
    STUDENT,
    /** 内容版主，仅在本校板块内拥有 moderation 权限。 */
    MODERATOR,
    /** 校级管理员，作用域被限制在其租户内。 */
    SCHOOL_ADMIN,
    /** 平台管理员，可跨校但每个动作必须落审计。 */
    PLATFORM_ADMIN,
    /** 支付/账务运营，可执行补偿工单但不可修改账本事实。 */
    FINANCE_OPERATOR;

    public boolean administrative() {
        return this == MODERATOR || this == SCHOOL_ADMIN || this == PLATFORM_ADMIN || this == FINANCE_OPERATOR;
    }

    /** 是否可以跨校读取（仍需显式 viewScope）。 */
    public boolean platformWide() {
        return this == PLATFORM_ADMIN;
    }

    /**
     * 契约里标 {@code [SCHOOL_ADMIN, PLATFORM_ADMIN]} 的那一档管理动作。
     *
     * <p>比 {@link #administrative()} 窄一档：内容版主与财务运营不在这一档。
     * 之所以要有这个名字——管理端路由的公共前置用的是 {@code administrative()}，而契约上
     * 二十余条动作只授权给校管/平台管两档；缺了这个谓词，各入口只能自己抄一遍枚举，
     * 抄漏一处就是越权（台账：撤销认证、改学校准入策略、评价裁决都曾漏抄）。
     */
    public boolean schoolAdministrator() {
        return this == SCHOOL_ADMIN || this == PLATFORM_ADMIN;
    }

    public boolean canReviewVerification() {
        return schoolAdministrator();
    }

    public boolean canOperateMoney() {
        return this == SCHOOL_ADMIN || this == PLATFORM_ADMIN || this == FINANCE_OPERATOR;
    }
}
