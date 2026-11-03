package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.conflictKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.conflictsOn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.instant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.pageOf;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireInstant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.truncate;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.port.ContentReportRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code content_report} 的 jOOQ 仓储（V1 + V16 补唯一键）。
 *
 * <p>举报事实的两条硬约束：
 * <ul>
 *   <li><b>同一举报人同一目标同一理由只开一单</b>：V16 的
 *       {@code uk_content_report_dedup (reporter_id, target_type, target_id, reason_code)}
 *       让"先查后插"不再唯一可信 —— 并发举报在登记处就被 1062 挡下并翻译成 {@code false}；
 *       PRIMARY 冲突（举报 id 被复用）是调用方 bug，照抛 CONFLICT。</li>
 *   <li><b>处置可追溯</b>：{@code update} 只在带 handler 与 handled_at 的 CAS 里迁移状态
 *       （OPEN → UPHELD/REJECTED 单向，方向由领域记录保证）；{@code WHERE id=? AND version=?}
 *       使两名管理员同时处置同一条时后提交者影响行数为 0，必须失败重读。</li>
 * </ul>
 */
public final class JooqContentReportRepository implements ContentReportRepository {

    private static final Table<?> REPORT = table(name("content_report"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> REPORTER_ID = field(name("reporter_id"), byte[].class);
    private static final Field<String> TARGET_TYPE = field(name("target_type"), String.class);
    private static final Field<byte[]> TARGET_ID = field(name("target_id"), byte[].class);
    private static final Field<String> REASON_CODE = field(name("reason_code"), String.class);
    private static final Field<String> DETAIL = field(name("detail"), String.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<byte[]> HANDLER_ID = field(name("handler_id"), byte[].class);
    private static final Field<LocalDateTime> HANDLED_AT = field(name("handled_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, REPORTER_ID, TARGET_TYPE, TARGET_ID,
            REASON_CODE, DETAIL, STATE, HANDLER_ID, HANDLED_AT, CREATED_AT, VERSION};

    private static final String UK_CONTENT_REPORT_DEDUP = "uk_content_report_dedup";

    private final DSLContext dsl;

    public JooqContentReportRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean insert(Report report) {
        Objects.requireNonNull(report, "report");
        try {
            dsl.insertInto(REPORT)
                    .set(ID, bytes(report.id()))
                    .set(TENANT_ID, report.tenantId())
                    .set(REPORTER_ID, bytes(report.reporterId()))
                    .set(TARGET_TYPE, report.targetType())
                    .set(TARGET_ID, bytes(report.targetId()))
                    .set(REASON_CODE, report.reasonCode())
                    .set(DETAIL, truncate(report.detail(), 1024))
                    .set(STATE, report.state())
                    .set(HANDLER_ID, bytes(report.handlerId()))
                    .set(HANDLED_AT, utc(report.handledAt()))
                    .set(CREATED_AT, utc(report.createdAt()))
                    .set(VERSION, report.version())
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            if (conflictsOn(ex, UK_CONTENT_REPORT_DEDUP)) {
                return false;
            }
            throw ErrorCode.CONFLICT.of("举报 " + report.id() + " 主键重复：" + conflictKey(ex));
        }
        return true;
    }

    @Override
    public Optional<Report> findById(PublicId id) {
        Objects.requireNonNull(id, "id");
        return fetchOne(ID.eq(bytes(id)));
    }

    @Override
    public boolean update(Report report, long expectedVersion) {
        Objects.requireNonNull(report, "report");
        if (report.version() != expectedVersion + 1) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("Report " + report.id()
                    + " 乐观锁版本不连续：期望 " + (expectedVersion + 1) + "，实际 " + report.version());
        }
        return dsl.update(REPORT)
                .set(STATE, report.state())
                .set(HANDLER_ID, bytes(report.handlerId()))
                .set(HANDLED_AT, utc(report.handledAt()))
                .set(VERSION, expectedVersion + 1)
                .where(ID.eq(bytes(report.id())))
                .and(VERSION.eq(expectedVersion))
                .execute() == 1;
    }

    @Override
    public CursorPage<Report> listOpen(long tenantId, String targetType, PublicId cursor, int limit) {
        Condition condition = TENANT_ID.eq(tenantId).and(STATE.eq("OPEN"));
        if (targetType != null && !targetType.isBlank()) {
            condition = condition.and(TARGET_TYPE.eq(targetType));
        }
        if (cursor != null) {
            condition = condition.and(ID.gt(bytes(cursor)));
        }
        List<Report> fetched = dsl.select(COLUMNS)
                .from(REPORT)
                .where(condition)
                .orderBy(ID.asc())
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, report -> report.id().value());
    }

    @Override
    public long countOpenAgainst(String targetType, PublicId targetId) {
        Objects.requireNonNull(targetType, "targetType");
        Objects.requireNonNull(targetId, "targetId");
        Long counted = dsl.selectCount()
                .from(REPORT)
                .where(TARGET_TYPE.eq(targetType).and(TARGET_ID.eq(bytes(targetId)))
                        .and(STATE.eq("OPEN")))
                .fetchOne(0, Long.class);
        return counted == null ? 0L : counted;
    }

    private Optional<Report> fetchOne(Condition condition) {
        return dsl.select(COLUMNS)
                .from(REPORT)
                .where(condition)
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    private Report map(Record row) {
        PublicId reportId = requireColumn(id(row.get(ID)), "id", "Report", null);
        return new Report(reportId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "Report", reportId),
                requireColumn(id(row.get(REPORTER_ID)), "reporter_id", "Report", reportId),
                requireColumn(row.get(TARGET_TYPE), "target_type", "Report", reportId),
                requireColumn(id(row.get(TARGET_ID)), "target_id", "Report", reportId),
                requireColumn(row.get(REASON_CODE), "reason_code", "Report", reportId),
                row.get(DETAIL),
                requireColumn(row.get(STATE), "state", "Report", reportId),
                id(row.get(HANDLER_ID)),
                instant(row.get(HANDLED_AT)),
                requireInstant(row.get(CREATED_AT), "created_at", "Report", reportId),
                requireColumn(row.get(VERSION), "version", "Report", reportId));
    }
}
