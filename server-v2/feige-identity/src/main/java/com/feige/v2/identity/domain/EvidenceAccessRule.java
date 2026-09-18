package com.feige.v2.identity.domain;

import java.util.Objects;

/**
 * 证明材料（学生证/在读证明）访问控制：签名 URL 之前必须先过这里。
 *
 * <p>规则刻意收窄：只有本人、本校有审核权的管理员、以及显式带平台范围的平台管理员可读，
 * 且被驳回/撤销的材料默认不可读。内容版主（MODERATOR）与财务（FINANCE_OPERATOR）看不到——
 * 它们与"核验身份"无关，最小权限不接受顺手查看。
 *
 * <p>{@code VerificationEvidencePort} 只负责按已批准的申请签短时 URL；把判定放在 domain 是为了
 * 让"谁能看原图"这件事在纯单测里可穷举，而不需要起对象存储。
 */
public final class EvidenceAccessRule {

    private EvidenceAccessRule() {
    }

    public static boolean mayRead(EvidenceReader reader, EvidenceDescriptor evidence) {
        Objects.requireNonNull(reader, "reader");
        Objects.requireNonNull(evidence, "evidence");
        if (!evidence.readableInPrinciple()) {
            return false;
        }
        if (isSubject(reader, evidence)) {
            // 本人只能看自己提交且仍在流程中的材料；已通过的记录后续走"认证信息"页而非原图。
            return evidence.sealed()
                    && evidence.verificationStatus() == com.feige.v2.contracts.access.VerificationStatus.PENDING;
        }
        if (reader.platformWide()) {
            return true;
        }
        return reader.role().canReviewVerification() && evidence.schoolId() == reader.activeTenantId();
    }

    private static boolean isSubject(EvidenceReader reader, EvidenceDescriptor evidence) {
        return reader.actorId().equals(evidence.subjectAccountId());
    }
}
