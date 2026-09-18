package com.feige.v2.content.domain;

import java.util.Objects;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;

/**
 * 一次访问判定的全部输入。
 *
 * <p>刻意把"策略 + 读者 + 内容快照 + 意图"打包：任何一个出口漏传其中一项时应在构造期失败，
 * 而不是退化成默认放行。{@code relationshipExists} 由服务端关系查询得出，客户端字段一律不进这里。
 *
 * @param reviewJustification ADMIN_REVIEW 必须携带的审计理由
 * @param relationshipExists  读者与作者是否存在好友/关注关系（FRIENDS_ONLY 判定输入）
 */
public record AccessPolicyRequest(SchoolAccessPolicy policy, ViewerAccess viewer,
                                  ContentVisibilitySnapshot snapshot, AccessPurpose purpose,
                                  String reviewJustification, boolean relationshipExists) {

    public AccessPolicyRequest {
        Objects.requireNonNull(policy, "policy");
        Objects.requireNonNull(viewer, "viewer");
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(purpose, "purpose");
        if (snapshot.visibility() == null) {
            throw ErrorCode.VALIDATION_FAILED.of("可见性快照缺少 visibility，拒绝按默认放行处理");
        }
        if (policy.tenantId() != snapshot.contentSchoolId()) {
            // 用别的学校的策略判定本校内容 = 跨校读取走了本校闸门，直接失败比静默放行安全。
            throw new V2Exception(ErrorCode.TENANT_MISMATCH,
                    "策略租户 " + policy.tenantId() + " 与内容学校 " + snapshot.contentSchoolId() + " 不一致");
        }
        if (purpose == AccessPurpose.ADMIN_REVIEW && (reviewJustification == null || reviewJustification.isBlank())) {
            throw ErrorCode.VALIDATION_FAILED.of("审核视角必须提供审计理由");
        }
    }

    public static AccessPolicyRequest userRead(SchoolAccessPolicy policy, ViewerAccess viewer,
                                               ContentVisibilitySnapshot snapshot) {
        return new AccessPolicyRequest(policy, viewer, snapshot, AccessPurpose.USER_READ, null, false);
    }

    public static AccessPolicyRequest userRead(SchoolAccessPolicy policy, ViewerAccess viewer,
                                               ContentVisibilitySnapshot snapshot, boolean relationshipExists) {
        return new AccessPolicyRequest(policy, viewer, snapshot, AccessPurpose.USER_READ, null, relationshipExists);
    }

    public static AccessPolicyRequest adminReview(SchoolAccessPolicy policy, ViewerAccess viewer,
                                                  ContentVisibilitySnapshot snapshot, String justification) {
        return new AccessPolicyRequest(policy, viewer, snapshot, AccessPurpose.ADMIN_REVIEW, justification, false);
    }

    public boolean isAuthor() {
        return !viewer.anonymous() && viewer.actorId().equals(snapshot.authorId());
    }

    public boolean authorVerifiedAtWriteTime() {
        return snapshot.authorVerification() != null && snapshot.authorVerification().verified();
    }

    /** 同校判定基准：优先作者认证学校（策略语义是"与作者同校"），缺省回落内容归属学校。 */
    public long authorSchoolReference() {
        Long verificationSchool = snapshot.authorVerificationSchoolId();
        return verificationSchool != null ? verificationSchool : snapshot.contentSchoolId();
    }
}
