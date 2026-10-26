package com.feige.v2.infrastructure.db.platform;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.port.ClientErrorReportRepository;

import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Result;
import org.jooq.Table;

/**
 * {@link ClientErrorReportRepository} 的 jOOQ 适配器（V120 {@code client_error_report}）。
 *
 * <p>刻意用字符串表名/列名而不是 jOOQ 生成类：这是一张只存不处理的遥测表，
 * 与 {@link JooqFeedbackTicketRepository} 同风格。时间列一律 UTC
 * （{@link PlatformValues#utc}），与库内其它事实表同一口径。
 */
public final class JooqClientErrorReportRepository implements ClientErrorReportRepository {

    private static final Table<?> TABLE = table(name("client_error_report"));

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> USER_ID = field(name("user_id"), byte[].class);
    private static final Field<String> USER_ID_MASKED = field(name("user_id_masked"), String.class);
    private static final Field<String> PAGE_PATH = field(name("page_path"), String.class);
    private static final Field<String> ERROR_TYPE = field(name("error_type"), String.class);
    private static final Field<String> ERROR_MESSAGE = field(name("error_message"), String.class);
    private static final Field<String> STACK_SUMMARY = field(name("stack_summary"), String.class);
    private static final Field<String> NETWORK_STATUS = field(name("network_status"), String.class);
    private static final Field<Long> CLIENT_TIME = field(name("client_time"), Long.class);
    private static final Field<String> STATUS = field(name("status"), String.class);
    private static final Field<LocalDateTime> RESOLVED_AT = field(name("resolved_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);

    private final DSLContext dslContext;

    public JooqClientErrorReportRepository(DSLContext dslContext) {
        this.dslContext = dslContext;
    }

    @Override
    public PublicId insert(NewClientErrorReport report) {
        Instant now = Instant.now();
        PublicId rowId = PublicId.random();
        dslContext.insertInto(TABLE)
                .set(ID, PlatformValues.bytes(rowId))
                .set(TENANT_ID, report.tenantId())
                .set(USER_ID, PlatformValues.bytes(report.userId()))
                .set(USER_ID_MASKED, report.userIdMasked())
                .set(PAGE_PATH, PlatformValues.truncate(report.pagePath(), 255))
                .set(ERROR_TYPE, report.errorType())
                .set(ERROR_MESSAGE, PlatformValues.truncate(report.errorMessage(), 1000))
                .set(STACK_SUMMARY, PlatformValues.truncate(report.stackSummary(), 2000))
                .set(NETWORK_STATUS, PlatformValues.truncate(report.networkStatus(), 32))
                .set(CLIENT_TIME, report.clientTime())
                .set(STATUS, "OPEN")
                .set(CREATED_AT, PlatformValues.utc(now))
                .execute();
        return rowId;
    }

    @Override
    public CursorPage<ClientErrorReport> list(long tenantId, ClientErrorFilter filter, int limit) {
        Condition condition = TENANT_ID.eq(tenantId);
        if (filter.errorType() != null && !filter.errorType().isBlank()) {
            condition = condition.and(ERROR_TYPE.eq(filter.errorType()));
        }
        if (filter.pagePath() != null && !filter.pagePath().isBlank()) {
            condition = condition.and(PAGE_PATH.like(PlatformValues.likeContains(filter.pagePath())));
        }
        if (filter.status() != null && !filter.status().isBlank()) {
            condition = condition.and(STATUS.eq(filter.status()));
        }
        if (filter.from() != null) {
            condition = condition.and(CREATED_AT.greaterOrEqual(PlatformValues.utc(filter.from())));
        }
        if (filter.to() != null) {
            condition = condition.and(CREATED_AT.lessOrEqual(PlatformValues.utc(filter.to())));
        }
        if (filter.cursorId() != null && !filter.cursorId().isBlank()) {
            // 游标=上页最后一条行主键字符串；非法游标按无游标处理（旧 Long.parseLong 失败回落同口径）。
            try {
                condition = condition.and(ID.lessThan(
                        com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                                PublicId.parse(filter.cursorId().trim()).uuid())));
            } catch (IllegalArgumentException ignored) {
                // 非法游标：不生效
            }
        }
        Result<?> fetched = dslContext.selectFrom(TABLE)
                .where(condition)
                .orderBy(ID.desc())
                .limit(limit + 1)
                .fetch();
        List<ClientErrorReport> items = new ArrayList<>(fetched.size());
        for (org.jooq.Record row : fetched) {
            items.add(toModel(row));
        }
        return PlatformValues.pageOf(items, limit, item -> item.id().value());
    }

    @Override
    public boolean markResolved(long tenantId, PublicId id, Instant resolvedAt) {
        int updated = dslContext.update(TABLE)
                .set(STATUS, "RESOLVED")
                .set(RESOLVED_AT, PlatformValues.utc(resolvedAt))
                .where(TENANT_ID.eq(tenantId))
                .and(ID.eq(PlatformValues.bytes(id)))
                .and(STATUS.eq("OPEN"))
                .execute();
        return updated > 0;
    }

    @Override
    public java.util.Optional<ClientErrorReport> findById(long tenantId, PublicId id) {
        Record row = dslContext.selectFrom(TABLE)
                .where(TENANT_ID.eq(tenantId).and(ID.eq(PlatformValues.bytes(id))))
                .fetchOne();
        return row == null ? java.util.Optional.empty() : java.util.Optional.of(toModel(row));
    }

    private static ClientErrorReport toModel(Record row) {
        return new ClientErrorReport(
                PlatformValues.id(row.get(ID)),
                row.get(TENANT_ID, Long.class),
                row.get(USER_ID_MASKED, String.class),
                row.get(PAGE_PATH, String.class),
                row.get(ERROR_TYPE, String.class),
                row.get(ERROR_MESSAGE, String.class),
                row.get(STACK_SUMMARY, String.class),
                row.get(NETWORK_STATUS, String.class),
                row.get(CLIENT_TIME, Long.class),
                row.get(STATUS, String.class),
                PlatformValues.instant(row.get(RESOLVED_AT)),
                PlatformValues.instant(row.get(CREATED_AT)));
    }
}
