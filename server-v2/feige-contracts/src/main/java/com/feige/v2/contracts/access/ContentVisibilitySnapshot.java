package com.feige.v2.contracts.access;

import java.util.Set;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 内容可见性事实快照：随内容写入固化，之后即使作者状态变化也不覆盖，
 * 策略变更只能通过事件驱动重算与缓存失效（主执行文档 §5.2 "immutable visibility snapshot"）。
 *
 * @param anonymous           作者是否匿名发布
 * @param authorPseudonymId   匿名时对外展示的稳定别名 ID，绝不携带真实 userId
 */
public record ContentVisibilitySnapshot(
        PublicId contentId,
        long contentSchoolId,
        PublicId authorId,
        VerificationStatus authorVerification,
        Long authorVerificationSchoolId,
        boolean anonymous,
        PublicId authorPseudonymId,
        Visibility visibility,
        long policyVersion) {

    public enum Visibility {
        PUBLIC, SCHOOL_ONLY, PRIVATE, FRIENDS_ONLY,
        /** 仅认证用户可见：作者写入时必须已认证；读者必须持有效认证（任一学校）。 */
        VERIFIED_ONLY
    }

    public boolean authorVerifiedAt(long schoolId) {
        return authorVerification != null && authorVerification.verified()
                && authorVerificationSchoolId != null && authorVerificationSchoolId == schoolId;
    }

    /** 对外暴露的作者标识：匿名内容绝不返回真实作者 ID。 */
    public PublicId exposedAuthorId() {
        return anonymous ? authorPseudonymId : authorId;
    }

    public Set<PublicId> referencedIds() {
        return anonymous ? Set.of(authorPseudonymId) : Set.of(authorId);
    }

    public ErrorCode denialCode() {
        return ErrorCode.STUDENT_VERIFICATION_REQUIRED;
    }
}
