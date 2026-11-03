package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.bytes;
import static com.feige.v2.infrastructure.db.social.SocialValues.duplicateKeyDetail;
import static com.feige.v2.infrastructure.db.social.SocialValues.id;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireInstant;
import static com.feige.v2.infrastructure.db.social.SocialValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireColumn;
import static com.feige.v2.infrastructure.db.social.SocialValues.truncate;
import static com.feige.v2.infrastructure.db.social.SocialValues.utc;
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
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;
import com.feige.v2.social.port.ReportRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code content_report}（V1 + V13）的 jOOQ 仓储。
 *
 * <p>幂等：V13 增加 {@code uk_report_reporter (reporter_id, target_type, target_id)}——
 * 重复举报由唯一索引挡掉（先查后插挡不住并发），insertIfNew 在 1062 后按
 * (reporter, target) 重读确认，存在即返回 empty；重读不到行说明撞的是主键等意外冲突，
 * 必须报错而不是当成"重复"。
 *
 * <p>状态映射：聚合有四态（PENDING/FOLDED/UPHELD/REJECTED），V1 列注释只列了 OPEN/UPHELD/REJECTED；
 * 列是自由 VARCHAR，适配器把 PENDING 映射为 OPEN、FOLDED 以新值 FOLDED 落库
 * （自动折叠是策略结果，不能冒充人工 UPHELD——见 Report 聚合对裁决人的校验）。
 *
 * <p>CAS：端口 update 无期望版本参数，因此采用"读 version + 条件写 version"的两步：
 * 并发正确性仍由 {@code WHERE version = ?} 保证（先读只是探测，写才是裁决），
 * 0 行受影响即并发方先行，抛 OPTIMISTIC_LOCK_CONFLICT 让用例整体重试。
 *
 * <p>无落点字段：{@code duplicate}（重复举报不被存储，唯一键挡下后无行可存）。
 * {@code decisionReason} 自 V128 起有列（举报人结果页可读），随 insert/update 落库并回读。
 */
public final class JooqReportRepository implements ReportRepository {

    private static final Table<?> REPORT = table(name("content_report"));

    private static final Field<byte[]> ID = field(name("content_report", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("content_report", "tenant_id"), Long.class);
    private static final Field<byte[]> REPORTER_ID = field(name("content_report", "reporter_id"), byte[].class);
    private static final Field<String> TARGET_TYPE = field(name("content_report", "target_type"), String.class);
    private static final Field<byte[]> TARGET_ID = field(name("content_report", "target_id"), byte[].class);
    private static final Field<String> REASON_CODE = field(name("content_report", "reason_code"), String.class);
    private static final Field<String> DETAIL = field(name("content_report", "detail"), String.class);
    private static final Field<String> STATE = field(name("content_report", "state"), String.class);
    private static final Field<byte[]> HANDLER_ID = field(name("content_report", "handler_id"), byte[].class);
    /** V128：人工裁决理由（举报人可见）；PENDING/FOLDED 为 NULL。 */
    private static final Field<String> DECISION_REASON =
            field(name("content_report", "decision_reason"), String.class);
    private static final Field<LocalDateTime> HANDLED_AT =
            field(name("content_report", "handled_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("content_report", "created_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("content_report", "version"), Long.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, REPORTER_ID, TARGET_TYPE, TARGET_ID, REASON_CODE,
            DETAIL, STATE, HANDLER_ID, DECISION_REASON, HANDLED_AT, CREATED_AT, VERSION};

    static final String STATE_OPEN = "OPEN";
    static final String STATE_FOLDED = "FOLDED";
    static final String STATE_UPHELD = "UPHELD";
    static final String STATE_REJECTED = "REJECTED";
    static final int DETAIL_WIDTH = 1024;

    private final DSLContext dsl;

    public JooqReportRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<Report> insertIfNew(Report report) {
        Objects.requireNonNull(report, "report");
        try {
            dsl.insertInto(REPORT)
                    .set(ID, bytes(report.reportId()))
                    .set(TENANT_ID, report.tenantId())
                    .set(REPORTER_ID, bytes(report.reporterId()))
                    .set(TARGET_TYPE, report.targetType().name())
                    .set(TARGET_ID, bytes(report.targetId()))
                    .set(REASON_CODE, report.reason().name())
                    .set(DETAIL, truncate(report.detail(), DETAIL_WIDTH))
                    .set(STATE, stateOf(report.status()))
                    .set(HANDLER_ID, bytes(report.decidedBy()))
                    .set(DECISION_REASON, report.decisionReason())
                    .set(HANDLED_AT, utc(report.decidedAt()))
                    .set(CREATED_AT, utc(report.createdAt()))
                    .set(VERSION, 1L)
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            boolean exists = dsl.fetchExists(dsl.selectOne().from(REPORT)
                    .where(REPORTER_ID.eq(bytes(report.reporterId())))
                    .and(TARGET_TYPE.eq(report.targetType().name()))
                    .and(TARGET_ID.eq(bytes(report.targetId()))));
            if (exists) {
                return Optional.empty();
            }
            // 不是 (reporter, target) 唯一键在挡（例如主键意外相撞），按冲突上抛而不是谎报重复。
            throw ErrorCode.CONFLICT.of("举报 " + report.reportId() + " 写入冲突：" + duplicateKeyDetail(ex));
        }
        return Optional.of(report);
    }

    @Override
    public Optional<Report> findById(PublicId reportId) {
        Objects.requireNonNull(reportId, "reportId");
        return fetchOne(ID.eq(bytes(reportId)));
    }

    /**
     * 批量回读（PMX-P1-12）：租户谓词在 WHERE 里，不在内存里——否则跨校 ID 会先被读出来再被筛掉，
     * "读到了但不给看"这种口径在越权审计里说不清。
     */
    @Override
    public List<Report> findByIds(long tenantId, java.util.Collection<PublicId> reportIds) {
        Objects.requireNonNull(reportIds, "reportIds");
        if (reportIds.isEmpty()) {
            return List.of();
        }
        List<byte[]> keys = reportIds.stream().filter(Objects::nonNull).map(id -> bytes(id)).toList();
        if (keys.isEmpty()) {
            return List.of();
        }
        return dsl.select(COLUMNS).from(REPORT)
                .where(TENANT_ID.eq(tenantId))
                .and(ID.in(keys))
                .fetch(JooqReportRepository::map);
    }

    @Override
    public void update(Report report) {
        Objects.requireNonNull(report, "report");
        Long current = dsl.select(VERSION).from(REPORT)
                .where(ID.eq(bytes(report.reportId())))
                .limit(1)
                .fetchOne(VERSION);
        if (current == null) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("举报 " + report.reportId() + " 不存在");
        }
        int affected = dsl.update(REPORT)
                .set(STATE, stateOf(report.status()))
                .set(HANDLER_ID, bytes(report.decidedBy()))
                .set(DECISION_REASON, report.decisionReason())
                .set(HANDLED_AT, utc(report.decidedAt()))
                .set(VERSION, current + 1)
                .where(ID.eq(bytes(report.reportId())))
                .and(VERSION.eq(current))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("举报 " + report.reportId()
                    + " 乐观锁冲突：并发方已先行更新（期望 version=" + current + "）");
        }
    }

    @Override
    public long distinctReporters(PublicId targetId, ReactionTargetType targetType) {
        Objects.requireNonNull(targetId, "targetId");
        // 阈值只数"去重后的独立举报人"且只数未决两态（B2 / D5）：已裁决（UPHELD/REJECTED）
        // 的举报不再贡献阈值——否则误伤解封后，一个新举报者就能靠历史举报把目标翻回折叠。
        Field<Integer> countDistinct = field("count(distinct {0})", Integer.class, REPORTER_ID);
        Integer count = dsl.select(countDistinct).from(REPORT)
                .where(TARGET_ID.eq(bytes(targetId)))
                .and(TARGET_TYPE.eq(targetType.name()))
                .and(STATE.in(STATE_OPEN, STATE_FOLDED))
                .fetchOne(countDistinct);
        return count == null ? 0L : count;
    }

    @Override
    public List<Report> pendingFor(PublicId targetId, ReactionTargetType targetType, int limit) {
        Objects.requireNonNull(targetId, "targetId");
        // 未决 = PENDING + FOLDED（阈值折叠的举报仍待人工裁决），UPHELD/REJECTED 是终态。
        // 举报驳回的解封联动据此判断"目标上是否还有未决举报"（论坛审查 2026-10-01 P2-7）：
        // 只查 PENDING 会把 FOLDED 的其余举报漏掉，第 1 份被驳回即解封的缺陷会原样复发。
        return dsl.select(COLUMNS).from(REPORT)
                .where(TARGET_ID.eq(bytes(targetId)))
                .and(TARGET_TYPE.eq(targetType.name()))
                .and(STATE.in(STATE_OPEN, STATE_FOLDED))
                .orderBy(CREATED_AT.asc())
                .limit(Math.max(1, limit))
                .fetch(JooqReportRepository::map);
    }

    @Override
    public com.feige.v2.kernel.pagination.CursorPage<Report> pageByState(long tenantId,
                                                                         java.util.Collection<Report.Status> states,
                                                                         String cursor, int limit) {
        Objects.requireNonNull(states, "states");
        if (states.isEmpty()) {
            return com.feige.v2.kernel.pagination.CursorPage.empty();
        }
        int bounded = Math.max(1, limit);
        Condition condition = TENANT_ID.eq(tenantId).and(STATE.in(states.stream()
                .map(JooqReportRepository::stateOf).toList()));
        if (cursor != null && !cursor.isBlank()) {
            condition = condition.and(ID.lt(com.feige.v2.infrastructure.db.UuidBytes
                    .toBytes(PublicId.parse(cursor).uuid())));
        }
        List<Report> fetched = dsl.select(COLUMNS).from(REPORT)
                .where(condition)
                .orderBy(ID.desc())
                .limit(bounded + 1L)
                .fetch(JooqReportRepository::map);
        return SocialValues.pageOf(fetched, bounded, report -> report.reportId().value());
    }

    @Override
    public com.feige.v2.kernel.pagination.CursorPage<Report> pageByReporter(long tenantId,
                                                                            PublicId reporterId,
                                                                            String cursor, int limit) {
        Objects.requireNonNull(reporterId, "reporterId");
        int bounded = Math.max(1, limit);
        Condition condition = TENANT_ID.eq(tenantId).and(REPORTER_ID.eq(bytes(reporterId)));
        if (cursor != null && !cursor.isBlank()) {
            condition = condition.and(ID.lt(com.feige.v2.infrastructure.db.UuidBytes
                    .toBytes(PublicId.parse(cursor).uuid())));
        }
        List<Report> fetched = dsl.select(COLUMNS).from(REPORT)
                .where(condition)
                .orderBy(ID.desc())
                .limit(bounded + 1L)
                .fetch(JooqReportRepository::map);
        return SocialValues.pageOf(fetched, bounded, report -> report.reportId().value());
    }

    private Optional<Report> fetchOne(Condition condition) {
        return dsl.select(COLUMNS).from(REPORT).where(condition).limit(1)
                .fetch(JooqReportRepository::map).stream().findFirst();
    }

    static Report map(Record row) {
        PublicId reportId = requireColumn(id(row.get(ID)), "id", "举报", null);
        return new Report(reportId,
                requireColumn(id(row.get(TARGET_ID)), "target_id", "举报", reportId),
                requireColumn(targetTypeOf(row.get(TARGET_TYPE)), "target_type", "举报", reportId),
                requireColumn(row.get(TENANT_ID), "tenant_id", "举报", reportId),
                requireColumn(id(row.get(REPORTER_ID)), "reporter_id", "举报", reportId),
                requireColumn(reasonOf(row.get(REASON_CODE)), "reason_code", "举报", reportId),
                row.get(DETAIL),
                requireColumn(statusOf(row.get(STATE)), "state", "举报", reportId),
                // duplicate 无列：库里存下的都是有效举报。
                false,
                requireInstant(row.get(CREATED_AT), "created_at", "举报", reportId),
                SocialValues.instant(row.get(HANDLED_AT)),
                id(row.get(HANDLER_ID)),
                // V128：人工裁决理由随行回读，举报人结果页据此展示成立/驳回原因。
                row.get(DECISION_REASON));
    }

    static String stateOf(Report.Status status) {
        return switch (status) {
            case PENDING -> STATE_OPEN;
            case FOLDED -> STATE_FOLDED;
            case UPHELD -> STATE_UPHELD;
            case REJECTED -> STATE_REJECTED;
        };
    }

    static Report.Status statusOf(String state) {
        if (state == null) {
            return null;
        }
        return switch (state) {
            case STATE_OPEN -> Report.Status.PENDING;
            case STATE_FOLDED -> Report.Status.FOLDED;
            case STATE_UPHELD -> Report.Status.UPHELD;
            case STATE_REJECTED -> Report.Status.REJECTED;
            default -> throw ErrorCode.INTERNAL_ERROR.of("举报 state 列出现未知值: " + state);
        };
    }

    private static ReactionTargetType targetTypeOf(String raw) {
        return raw == null || raw.isBlank() ? null : ReactionTargetType.valueOf(raw);
    }

    private static Report.Reason reasonOf(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return Report.Reason.valueOf(raw);
    }
}
