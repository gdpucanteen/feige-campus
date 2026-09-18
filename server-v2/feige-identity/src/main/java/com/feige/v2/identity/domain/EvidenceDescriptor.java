package com.feige.v2.identity.domain;

import java.util.Objects;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.id.PublicId;

/** 证明材料的可读性描述符：ACL 判定只需要这些字段，不需要材料内容本身。 */
public record EvidenceDescriptor(
        String evidenceRef,
        PublicId subjectAccountId,
        long schoolId,
        VerificationStatus verificationStatus,
        boolean sealed) {

    public EvidenceDescriptor {
        DomainGuard.requireText(evidenceRef, com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED, "材料引用");
        Objects.requireNonNull(subjectAccountId, "subjectAccountId");
        Objects.requireNonNull(verificationStatus, "verificationStatus");
        if (schoolId <= 0) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("材料归属学校非法: " + schoolId);
        }
    }

    /** 被驳回/撤销的材料默认不可读：结论已经否定其价值，继续可读只会扩大泄露面。 */
    public boolean readableInPrinciple() {
        return verificationStatus != VerificationStatus.REJECTED && verificationStatus != VerificationStatus.REVOKED;
    }
}
