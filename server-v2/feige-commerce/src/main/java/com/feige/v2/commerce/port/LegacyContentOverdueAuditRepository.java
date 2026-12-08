package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/** Insert-only metadata audit for legacy anonymous content overdue actions. */
public interface LegacyContentOverdueAuditRepository {

    /** @return true when this action was recorded; false when the idempotency key already exists. */
    boolean append(ActionAudit audit);

    default CursorPage<AuditRow> page(long tenantId, ContentFamily family, Instant from, Instant to,
                                      PublicId cursor, int limit) {
        throw new UnsupportedOperationException("legacy overdue audit paging is not implemented");
    }

    enum ContentFamily {
        SECONDHAND_LISTING, SECONDHAND_COMMENT, FORUM_COMMENT
    }

    enum Action {
        SOFT_DELETE
    }

    record AuditRow(PublicId id, ActionAudit audit) {
        public AuditRow {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(audit, "audit");
        }
    }

    record ActionAudit(long tenantId, ContentFamily contentFamily, PublicId contentId, Action action,
                       String sourceState, Instant firstNoticeAt, Instant responseDeadline, Instant actedAt,
                       PublicId operatorId, long policyRevision) {
        public ActionAudit {
            if (tenantId <= 0) throw ErrorCode.VALIDATION_FAILED.of("审计租户无效");
            contentFamily = Objects.requireNonNull(contentFamily, "contentFamily");
            contentId = Objects.requireNonNull(contentId, "contentId");
            action = Objects.requireNonNull(action, "action");
            sourceState = Objects.requireNonNull(sourceState, "sourceState");
            firstNoticeAt = Objects.requireNonNull(firstNoticeAt, "firstNoticeAt");
            responseDeadline = Objects.requireNonNull(responseDeadline, "responseDeadline");
            actedAt = Objects.requireNonNull(actedAt, "actedAt");
            operatorId = Objects.requireNonNull(operatorId, "operatorId");
            if (policyRevision < 0 || responseDeadline.isBefore(firstNoticeAt)) {
                throw ErrorCode.VALIDATION_FAILED.of("历史匿名内容逾期审计事实无效");
            }
            if (sourceState.isBlank() || sourceState.length() > 24) {
                throw ErrorCode.VALIDATION_FAILED.of("历史匿名内容逾期来源状态无效");
            }
        }
    }
}
