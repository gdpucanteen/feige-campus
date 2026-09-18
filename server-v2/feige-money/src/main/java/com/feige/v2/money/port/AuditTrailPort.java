package com.feige.v2.money.port;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 审计出口：资金上下文里"非纯业务动作"的一切都必须留痕——回调被拒、人工关单、
 * 工单裁决、补偿重放。审计写失败不得吞掉，因此实现方需与业务写同一事务或同等可靠通道。
 */
public interface AuditTrailPort {

    void record(AuditFact fact);

    /**
     * @param actorId 操作者；系统/渠道触发的动作为 {@code null}（由 {@link #system} 构造）
     */
    record AuditFact(PublicId auditId, long tenantId, PublicId actorId, String action, String resourceType,
                     PublicId resourceId, String outcome, String detail, String traceId, Instant occurredAt) {

        public AuditFact {
            Objects.requireNonNull(auditId, "auditId");
            Objects.requireNonNull(action, "action");
            Objects.requireNonNull(resourceType, "resourceType");
            Objects.requireNonNull(resourceId, "resourceId");
            Objects.requireNonNull(occurredAt, "occurredAt");
            if (tenantId <= 0) {
                throw ErrorCode.TENANT_MISMATCH.of("审计事实必须属于具体租户");
            }
            if (detail != null && detail.length() > 500) {
                throw ErrorCode.VALIDATION_FAILED.of("审计详情过长，可能夹带原始报文");
            }
        }

        public static AuditFact of(PublicId auditId, long tenantId, PublicId actorId, String action,
                                   String resourceType, PublicId resourceId, String outcome, String detail,
                                   String traceId, Instant occurredAt) {
            return new AuditFact(auditId, tenantId, actorId, action, resourceType, resourceId, outcome, detail,
                    traceId, occurredAt);
        }

        /** 系统（worker / 回调）触发的审计事实。 */
        public static AuditFact system(PublicId auditId, long tenantId, String action, String resourceType,
                                       PublicId resourceId, String outcome, String detail, String traceId,
                                       Instant occurredAt) {
            return new AuditFact(auditId, tenantId, null, action, resourceType, resourceId, outcome, detail, traceId,
                    occurredAt);
        }
    }
}
