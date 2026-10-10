package com.feige.v2.content.domain;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.ViewerAccess;

/**
 * 检索前置过滤条件：由策略层按读者快照生成，实现方必须把它翻译成索引 filter 子句。
 *
 * <p>降级路径（ES 不可用改走 SQL 查询）必须复用同一对象，否则两条检索链路的可见范围会分叉。
 *
 * <p>注意这里<b>不给管理员开旁路</b>：搜索框是普通读取路径，审核视角必须走审核队列专用入口，
 * 否则"以管理员身份搜索"就成了绕过认证闸门的口子。
 *
 * @param excludeGated              是否排除"受闸门保护的内容"
 * @param requiredVerificationSchoolId VERIFIED_SAME_SCHOOL 时要求的认证学校，其余为 null
 */
public record SearchPolicyFilter(long tenantId, long policyVersion, boolean excludeGated,
                                 Long requiredVerificationSchoolId, boolean publicIndexOnly,
                                 boolean viewerVerified) {

    /** 兼容既有调用/测试：未显式携带读者认证态时按"未认证"的保守口径。 */
    public SearchPolicyFilter(long tenantId, long policyVersion, boolean excludeGated,
                              Long requiredVerificationSchoolId, boolean publicIndexOnly) {
        this(tenantId, policyVersion, excludeGated, requiredVerificationSchoolId, publicIndexOnly, false);
    }

    public static SearchPolicyFilter forViewer(ViewerAccess viewer, SchoolAccessPolicy policy) {
        SchoolAccessPolicyMode mode = policy.mode();
        if (!mode.enabled()) {
            // 策略 OFF 不等于无闸：帖级 VERIFIED_ONLY（V69）在镜像里按"读者已认证"放行，
            // 其余被闸文档（PRIVATE/FRIENDS_ONLY）任何搜索读者都不可见。
            return new SearchPolicyFilter(policy.tenantId(), policy.policyVersion(), false, null, true,
                    viewer.verified());
        }
        Long requiredSchool = mode == SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL && viewer.verified()
                ? viewer.verificationSchoolId() : null;
        return new SearchPolicyFilter(policy.tenantId(), policy.policyVersion(),
                !satisfiesGate(viewer, mode, policy.tenantId()), requiredSchool, true, viewer.verified());
    }

    /** 被过滤掉的命中数也不得回传：任何"还有 N 条你看不到"都是内容存在性探针。 */
    public static SearchPolicyFilter denyAll(long tenantId, long policyVersion) {
        return new SearchPolicyFilter(tenantId, policyVersion, true, null, true, false);
    }

    private static boolean satisfiesGate(ViewerAccess viewer, SchoolAccessPolicyMode mode, long tenantId) {
        if (!viewer.verified()) {
            return false;
        }
        if (mode == SchoolAccessPolicyMode.VERIFIED_ONLY) {
            return true;
        }
        Long viewerSchool = viewer.verificationSchoolId();
        return viewerSchool != null && viewerSchool == tenantId;
    }
}
