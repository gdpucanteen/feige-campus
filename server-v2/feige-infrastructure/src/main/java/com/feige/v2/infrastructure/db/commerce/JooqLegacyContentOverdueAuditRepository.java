package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.List;

import com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/** The only application writer for legacy overdue audit rows; deliberately exposes no mutation API. */
public final class JooqLegacyContentOverdueAuditRepository implements LegacyContentOverdueAuditRepository {

    private static final Table<?> AUDIT = table(name("legacy_content_overdue_audit"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<String> CONTENT_FAMILY = field(name("content_family"), String.class);
    private static final Field<byte[]> CONTENT_ID = field(name("content_id"), byte[].class);
    private static final Field<String> ACTION = field(name("action"), String.class);
    private static final Field<String> SOURCE_STATE = field(name("source_state"), String.class);
    private static final Field<LocalDateTime> FIRST_NOTICE_AT = field(name("first_notice_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> RESPONSE_DEADLINE = field(name("response_deadline"), LocalDateTime.class);
    private static final Field<LocalDateTime> ACTED_AT = field(name("acted_at"), LocalDateTime.class);
    private static final Field<byte[]> OPERATOR_ID = field(name("operator_id"), byte[].class);
    private static final Field<Integer> POLICY_REVISION = field(name("policy_revision"), Integer.class);

    private final DSLContext dsl;

    public JooqLegacyContentOverdueAuditRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean append(ActionAudit audit) {
        Objects.requireNonNull(audit, "audit");
        return dsl.insertInto(AUDIT)
                .set(ID, UuidBytes.toBytes(com.feige.v2.kernel.id.PublicId.random().uuid()))
                .set(TENANT_ID, audit.tenantId())
                .set(CONTENT_FAMILY, audit.contentFamily().name())
                .set(CONTENT_ID, UuidBytes.toBytes(audit.contentId().uuid()))
                .set(ACTION, audit.action().name())
                .set(SOURCE_STATE, audit.sourceState())
                .set(FIRST_NOTICE_AT, utc(audit.firstNoticeAt()))
                .set(RESPONSE_DEADLINE, utc(audit.responseDeadline()))
                .set(ACTED_AT, utc(audit.actedAt()))
                .set(OPERATOR_ID, UuidBytes.toBytes(audit.operatorId().uuid()))
                .set(POLICY_REVISION, Math.toIntExact(audit.policyRevision()))
                .onDuplicateKeyIgnore()
                .execute() == 1;
    }

    @Override
    public CursorPage<AuditRow> page(long tenantId, ContentFamily family, Instant from, Instant to,
                                     PublicId cursor, int limit) {
        var query = dsl.select(ID, TENANT_ID, CONTENT_FAMILY, CONTENT_ID, ACTION, SOURCE_STATE,
                        FIRST_NOTICE_AT, RESPONSE_DEADLINE, ACTED_AT, OPERATOR_ID, POLICY_REVISION)
                .from(AUDIT).where(TENANT_ID.eq(tenantId));
        if (family != null) query = query.and(CONTENT_FAMILY.eq(family.name()));
        if (from != null) query = query.and(ACTED_AT.ge(utc(from)));
        if (to != null) query = query.and(ACTED_AT.lt(utc(to)));
        if (cursor != null) {
            byte[] cursorBytes = UuidBytes.toBytes(cursor.uuid());
            LocalDateTime anchorTime = dsl.select(ACTED_AT).from(AUDIT).where(TENANT_ID.eq(tenantId))
                    .and(ID.eq(cursorBytes)).fetchOne(ACTED_AT);
            if (anchorTime == null) return new CursorPage<>(List.of(), null, false);
            query = query.and(ACTED_AT.gt(anchorTime)
                    .or(ACTED_AT.eq(anchorTime).and(ID.gt(cursorBytes))));
        }
        var rows = query.orderBy(ACTED_AT.asc(), ID.asc()).limit(limit + 1).fetch(row -> {
            var audit = new ActionAudit(row.get(TENANT_ID), ContentFamily.valueOf(row.get(CONTENT_FAMILY)),
                    PublicId.of(UuidBytes.fromBytes(row.get(CONTENT_ID))), Action.valueOf(row.get(ACTION)),
                    row.get(SOURCE_STATE), instant(row.get(FIRST_NOTICE_AT)), instant(row.get(RESPONSE_DEADLINE)),
                    instant(row.get(ACTED_AT)), PublicId.of(UuidBytes.fromBytes(row.get(OPERATOR_ID))),
                    row.get(POLICY_REVISION));
            return new AuditRow(PublicId.of(UuidBytes.fromBytes(row.get(ID))), audit);
        });
        boolean more = rows.size() > limit;
        List<AuditRow> items = more ? List.copyOf(rows.subList(0, limit)) : List.copyOf(rows);
        String next = more && !items.isEmpty() ? items.get(items.size() - 1).id().value() : null;
        return new CursorPage<>(items, next, more);
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime value) {
        return value.toInstant(ZoneOffset.UTC);
    }
}
