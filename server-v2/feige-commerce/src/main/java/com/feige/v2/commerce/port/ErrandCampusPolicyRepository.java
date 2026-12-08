package com.feige.v2.commerce.port;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/** 每校跑腿营业策略仓储；缺行表示迁移前默认策略（启用、UTC、版本 0）。 */
public interface ErrandCampusPolicyRepository {

    Optional<PolicyRow> find(long tenantId);

    /** 同一学校的策略保存与区域增改共用学校行锁，保证时区预览 checksum 检查没有并发插入/更新窗口。 */
    default void lockScope(long tenantId) {
    }

    /** 首次保存以 expectedVersion=0 插入；后续保存按 row_version CAS。审计必须与策略写入原子提交。 */
    boolean save(PolicyRow next, long expectedVersion, PolicyAudit audit);

    record PolicyRow(long tenantId, boolean publishEnabled, boolean acceptEnabled, ZoneId timeZone,
                     long version, PublicId updatedBy, Instant updatedAt, String changeReason) {
        public PolicyRow {
            if (tenantId <= 0) throw ErrorCode.TENANT_CONTEXT_MISSING.of("跑腿学校策略缺少租户归属");
            timeZone = Objects.requireNonNull(timeZone, "timeZone");
            if (version < 1) throw ErrorCode.VALIDATION_FAILED.of("跑腿学校策略版本必须大于 0");
            updatedBy = Objects.requireNonNull(updatedBy, "updatedBy");
            updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
            changeReason = Objects.requireNonNull(changeReason, "changeReason");
        }
    }

    record PolicyAudit(PublicId id, long tenantId, long version,
                       boolean beforePublishEnabled, boolean afterPublishEnabled,
                       boolean beforeAcceptEnabled, boolean afterAcceptEnabled,
                       ZoneId beforeTimeZone, ZoneId afterTimeZone,
                       String reason, PublicId operatorId, Instant createdAt) {
        public PolicyAudit {
            id = Objects.requireNonNull(id, "id");
            beforeTimeZone = Objects.requireNonNull(beforeTimeZone, "beforeTimeZone");
            afterTimeZone = Objects.requireNonNull(afterTimeZone, "afterTimeZone");
            reason = Objects.requireNonNull(reason, "reason");
            operatorId = Objects.requireNonNull(operatorId, "operatorId");
            createdAt = Objects.requireNonNull(createdAt, "createdAt");
        }
    }
}
