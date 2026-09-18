package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * {@code content_report} 举报事实端口（content 上下文持有表，审核与评价复用）。
 *
 * <p>列对应（V1__v2_baseline.sql）：{@code id / tenant_id / reporter_id / target_type / target_id /
 * reason_code / detail / state(OPEN/UPHELD/REJECTED) / handler_id / handled_at / created_at / version}。
 * 举报的处置必须留 handler 与 handled_at，且同一举报人同一目标同一理由不允许重复开单。
 */
public interface ContentReportRepository {

    /** @return false 表示同一 {@code (reporter, target, reason)} 已开单 */
    boolean insert(Report report);

    Optional<Report> findById(PublicId id);

    boolean update(Report report, long expectedVersion);

    CursorPage<Report> listOpen(long tenantId, String targetType, PublicId cursor, int limit);

    long countOpenAgainst(String targetType, PublicId targetId);

    /** 举报事实。{@code state} 只允许 OPEN → UPHELD / REJECTED 的单向迁移。 */
    record Report(
            PublicId id,
            long tenantId,
            PublicId reporterId,
            String targetType,
            PublicId targetId,
            String reasonCode,
            String detail,
            String state,
            PublicId handlerId,
            Instant handledAt,
            Instant createdAt,
            long version) {

        public static Report open(PublicId id, long tenantId, PublicId reporterId, String targetType,
                                  PublicId targetId, String reasonCode, String detail, Instant createdAt) {
            return new Report(id, tenantId, reporterId, targetType, targetId, reasonCode, detail,
                    "OPEN", null, null, createdAt, 1L);
        }

        public boolean open() {
            return "OPEN".equals(state);
        }
    }
}
