package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 二手用户档案访问审计仓储（V45，append_only）：查看即留痕，只增不改。
 *
 * <p>档案本体是聚合查询不落库；本表只回答"这个人被谁、何时、为什么看过"——
 * 与 operation_audit（操作者维度的强操作痕）双轨，不互替。
 */
public interface SecondhandProfileAccessAuditRepository {

    void insert(AccessRecord record);

    record AccessRecord(PublicId recordId, long tenantId, PublicId viewerId, PublicId subjectId,
                        String reason, Instant viewedAt) {

        public AccessRecord {
            Objects.requireNonNull(recordId, "recordId");
            Objects.requireNonNull(viewerId, "viewerId");
            Objects.requireNonNull(subjectId, "subjectId");
            Objects.requireNonNull(reason, "reason");
            Objects.requireNonNull(viewedAt, "viewedAt");
            Invariant.check(tenantId > 0, ErrorCode.TENANT_CONTEXT_MISSING, "访问审计缺少租户归属");
            Invariant.check(!reason.isBlank(), ErrorCode.VALIDATION_FAILED, "访问审计必须写明理由");
        }
    }
}
