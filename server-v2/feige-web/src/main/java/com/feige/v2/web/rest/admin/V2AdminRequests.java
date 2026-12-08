package com.feige.v2.web.rest.admin;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.web.security.V2Requests;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 管理端路由的统一入口闸门：认证 + 角色，全部取自服务端上下文。
 *
 * <p>契约 {@code /api/v2/admin/*} 的 {@code x-roles} 并集是
 * {@code MODERATOR/SCHOOL_ADMIN/PLATFORM_ADMIN/FINANCE_OPERATOR}——恰好等于
 * {@code ActorRole#administrative()}。这里只挡"根本不是管理角色"的请求；
 * 更细的判定（版主只在本校板块、财务只能碰订单、平台才可跨校）由各 application service
 * 依据 {@link ActiveTenant} 自行裁决，交付层不得复制这些规则。
 *
 * <p>租户谓词同样只能来自 {@link ActiveTenant}：请求体/路径里的 schoolId 一律先过
 * {@link ActiveTenant#viewScopeAllowed(long)} 或 {@link ActiveTenant#requireSameTenant(long)}，
 * 校级管理员没有跨校通道。
 */
public final class V2AdminRequests {

    private V2AdminRequests() {
    }

    /** 管理端全部路由的公共前置：未登录 401（由 {@link V2Requests#tenant} 抛出），非管理角色 403。 */
    public static ActiveTenant administrator(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        if (!administratorEnough(actor, request)) {
            throw ErrorCode.ACCESS_DENIED.of("管理端接口需要管理角色，当前角色: " + actor.role());
        }
        return actor;
    }

    /**
     * V72 细粒度 RBAC 的衔接点：被指派自定义角色的账号基础角色可能是 STUDENT——
     * 细闸（{@code AdminPermissionInterceptor}）已按"路径 → 权限键"放行并在请求上打标，
     * 粗闸对持标请求让路，功能面由细闸裁决；未打标（内置角色/未注册路径）维持旧口径，
     * 不放大任何一条旧规则。
     */
    private static boolean administratorEnough(ActiveTenant actor, HttpServletRequest request) {
        if (actor.role().administrative()) {
            return true;
        }
        return Boolean.TRUE.equals(request.getAttribute(
                com.feige.v2.web.security.AdminPermissionInterceptor.ATTR_CUSTOM_ROLE));
    }

    /**
     * 契约 {@code x-roles: [SCHOOL_ADMIN, PLATFORM_ADMIN]} 的那一档：内容版主与财务运营不在此档。
     * {@link #administrator} 按 {@code administrative()} 放行四个角色，对这一档的动作为宽。
     */
    static ActiveTenant schoolAdministrator(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        // ActorRole 上没有 schoolAdministrator() 方法（主线预存编译破损，VC-157 rebase 实测）；
        // canReviewVerification() 的角色集恰为 SCHOOL_ADMIN/PLATFORM_ADMIN，与下方文案一致。
        if (!actor.role().canReviewVerification() && !administratorEnough(actor, request)) {
            throw ErrorCode.ACCESS_DENIED.of("该动作仅 SCHOOL_ADMIN/PLATFORM_ADMIN 可执行，当前角色: "
                    + actor.role());
        }
        return actor;
    }

    /** 订单/导出等资金敏感队列：契约 x-roles 不含 MODERATOR，比 {@link #administrator} 更窄。 */
    static ActiveTenant moneyOperator(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        if (!actor.role().canOperateMoney() && !administratorEnough(actor, request)) {
            throw ErrorCode.ACCESS_DENIED.of("该队列需要 SCHOOL_ADMIN/PLATFORM_ADMIN/FINANCE_OPERATOR，当前角色: "
                    + actor.role());
        }
        return actor;
    }

    /** 路径上的学校参数必须落在服务端签发的视图范围内；校级管理员请求他校即 403 TENANT_MISMATCH。 */
    static void requireSchoolInScope(ActiveTenant actor, long schoolId) {
        if (!actor.viewScopeAllowed(schoolId)) {
            throw ErrorCode.TENANT_MISMATCH.of("学校 " + schoolId + " 不在当前管理员的可视范围内");
        }
    }

    /**
     * 审计行的来源地址：{@code getRemoteAddr()} 的值已由 {@code ForwardedHeaderFilter}
     * （{@code server.forward-headers-strategy: framework}）按 {@code X-Forwarded-For} 最左项改写，
     * 与 {@code V2RateLimitFilter} 同一口径，也因此同样没有可信代理白名单
     * （见 docs/operations/V2-OPERATIONS.md 第 7 节"可信代理与 XFF 采信"那行）；本值只以 /24 前缀入表（PII 门禁）。
     */
    static String clientIp(HttpServletRequest request) {
        return request.getRemoteAddr();
    }
}
