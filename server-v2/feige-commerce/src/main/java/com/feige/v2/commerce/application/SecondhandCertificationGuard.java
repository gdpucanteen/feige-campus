package com.feige.v2.commerce.application;

import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;

/**
 * 二手域准入认证闸的唯一实现（审查 P0-2）：快照生效口径与错误码映射只写一遍，
 * 下单（{@code SecondhandOrderService}）与议价（{@code SecondhandOfferApplicationService}）
 * 共用，防止"策略文档承诺议价也要认证"这类口径在两条链路间漂移。
 */
final class SecondhandCertificationGuard {

    private SecondhandCertificationGuard() {
    }

    /** 未认证/认证失效抛对应 {@code STUDENT_VERIFICATION_*} 错误码；认证通过静默返回。 */
    static void requireCertifiedBuyer(StudentVerificationSnapshotPort port, ActiveTenant actor, String purpose) {
        StudentVerificationSnapshotPort.Snapshot snapshot = port.snapshot(actor.actorId(), actor.tenantId());
        if (snapshot.certifiedAt(actor.tenantId())) {
            return;
        }
        ErrorCode code = switch (snapshot.status()) {
            case PENDING -> ErrorCode.STUDENT_VERIFICATION_PENDING;
            case REJECTED -> ErrorCode.STUDENT_VERIFICATION_REJECTED;
            case EXPIRED -> ErrorCode.STUDENT_VERIFICATION_EXPIRED;
            case REVOKED -> ErrorCode.STUDENT_VERIFICATION_REVOKED;
            default -> ErrorCode.STUDENT_VERIFICATION_REQUIRED;
        };
        throw code.of("student verification required before " + purpose + ": " + snapshot.status());
    }
}
