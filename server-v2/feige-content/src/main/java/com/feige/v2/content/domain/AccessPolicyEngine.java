package com.feige.v2.content.domain;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.error.ErrorCode;

/**
 * 内容访问策略引擎：唯一持有"谁能读认证用户内容"这条产品规则的纯领域实现。
 *
 * <p>判定顺序即优先级，且只使用服务端组装的输入：
 * <ol>
 *   <li>作者本人永远可读自己的内容（含匿名发布）；</li>
 *   <li>审核视角仅在校级作用域 + 审计理由下可读，普通读取路径不得复用；</li>
 *   <li>内容自身可见性范围（PRIVATE / SCHOOL_ONLY / FRIENDS_ONLY）；</li>
 *   <li>学校认证闸门：策略开启且作者在写入时已认证时，读者必须是已认证学生，
 *       {@code VERIFIED_SAME_SCHOOL} 还要求与作者同校。</li>
 * </ol>
 *
 * <p>拒绝统一返回 {@link ErrorCode#STUDENT_VERIFICATION_REQUIRED} 并带占位摘要：
 * 不按读者认证子状态拆分错误码，是为了避免把"你是 PENDING 还是 REVOKED"这类身份信息
 * 回传给未认证会话（信息最小化），读者状态的解释权属于身份上下文。
 */
public final class AccessPolicyEngine {

    public AccessDecision decide(AccessPolicyRequest request) {
        ContentVisibilitySnapshot snapshot = request.snapshot();

        if (request.isAuthor()) {
            return allow(snapshot);
        }
        if (request.purpose() == AccessPurpose.ADMIN_REVIEW) {
            return reviewDecision(request);
        }
        AccessDecision scope = decideVisibilityScope(request);
        if (!scope.allowed()) {
            return scope;
        }
        return decideVerificationGate(request);
    }

    /** 交互动作以"能读"为前置；拒绝原因原样透传，保证八个出口口径一致。 */
    public AccessDecision decideInteraction(AccessPolicyRequest request, ContentInteractionAction action) {
        AccessDecision read = decide(request);
        if (!read.allowed()) {
            return read;
        }
        ViewerAccess viewer = request.viewer();
        if (action.authorOnly() && !request.isAuthor()) {
            return AccessDecision.deny(ErrorCode.ACCESS_DENIED);
        }
        if (action.moderationOnly()) {
            return viewer.administrative() && inReviewScope(viewer, request.snapshot())
                    ? allow(request.snapshot())
                    : AccessDecision.deny(ErrorCode.ACCESS_DENIED);
        }
        return read;
    }

    private AccessDecision reviewDecision(AccessPolicyRequest request) {
        ViewerAccess viewer = request.viewer();
        if (!viewer.administrative() || !inReviewScope(viewer, request.snapshot())) {
            // 审核越权时不解释内容存在性，退化为普通读取判定，避免成为跨校枚举手段。
            AccessDecision fallback = decideVisibilityScope(request);
            return fallback.allowed() ? decideVerificationGate(request) : fallback;
        }
        return allow(request.snapshot());
    }

    private AccessDecision decideVisibilityScope(AccessPolicyRequest request) {
        ContentVisibilitySnapshot snapshot = request.snapshot();
        ViewerAccess viewer = request.viewer();
        return switch (snapshot.visibility()) {
            case PUBLIC -> AccessDecision.allow();
            case SCHOOL_ONLY -> snapshot.contentSchoolId() == viewer.activeTenantId()
                    ? AccessDecision.allow()
                    // 跨校读取必须由显式 viewScope + 审核视角承担，这里只是普通读取路径。
                    : AccessDecision.deny(ErrorCode.TENANT_MISMATCH);
            case FRIENDS_ONLY -> request.relationshipExists()
                    ? AccessDecision.allow()
                    : AccessDecision.deny(ErrorCode.ACCESS_DENIED);
            case PRIVATE -> AccessDecision.deny(ErrorCode.ACCESS_DENIED);
            // 帖级"仅认证用户可见"：读闸只看读者的有效认证，与学校策略闸门解耦——
            // 作者选择这条可见性时就已把受众收缩到认证学生，不再叠加校园开关。
            case VERIFIED_ONLY -> viewer.verified()
                    ? AccessDecision.allow()
                    : AccessDecision.deny(snapshot.denialCode());
        };
    }

    private AccessDecision decideVerificationGate(AccessPolicyRequest request) {
        ContentVisibilitySnapshot snapshot = request.snapshot();
        if (!request.authorVerifiedAtWriteTime()) {
            // 闸门只保护"认证用户发布的内容"；快照写入后不随作者状态变化，历史口径不变。
            return allow(snapshot);
        }
        SchoolAccessPolicyMode mode = request.policy().mode();
        if (!mode.enabled()) {
            return allow(snapshot);
        }
        ViewerAccess viewer = request.viewer();
        if (!viewer.verified()) {
            return AccessDecision.deny(snapshot.denialCode());
        }
        if (mode == SchoolAccessPolicyMode.VERIFIED_ONLY) {
            return allow(snapshot);
        }
        Long viewerSchool = viewer.verificationSchoolId();
        boolean sameSchool = viewerSchool != null && viewerSchool == request.authorSchoolReference();
        return sameSchool ? allow(snapshot) : AccessDecision.deny(snapshot.denialCode());
    }

    private boolean inReviewScope(ViewerAccess viewer, ContentVisibilitySnapshot snapshot) {
        return viewer.reviewScopeAllowed(snapshot.contentSchoolId());
    }

    private AccessDecision allow(ContentVisibilitySnapshot snapshot) {
        // 匿名内容即使放行也必须脱敏作者标识；脱敏由调用方按此标志执行。
        return snapshot.anonymous() ? AccessDecision.allowWithMask() : AccessDecision.allow();
    }
}
