package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Objects;

import com.feige.v2.commerce.port.SecondhandProfileAccessAuditRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import org.jooq.DSLContext;
import org.jooq.Field;

/**
 * {@code secondhand_user_profile_access}（V45）的 jOOQ 仓储：append-only，只提供插入。
 * 查看即留痕——插入失败（IO）直接上抛，不允许"查了但没留痕"。
 */
public final class JooqSecondhandProfileAccessAuditRepository
        implements SecondhandProfileAccessAuditRepository {

    private static final Field<byte[]> ID =
            field(name("secondhand_user_profile_access", "id"), byte[].class);
    private static final Field<Long> TENANT_ID =
            field(name("secondhand_user_profile_access", "tenant_id"), Long.class);
    private static final Field<byte[]> VIEWER_ID =
            field(name("secondhand_user_profile_access", "viewer_id"), byte[].class);
    private static final Field<byte[]> SUBJECT_ID =
            field(name("secondhand_user_profile_access", "subject_id"), byte[].class);
    private static final Field<String> REASON =
            field(name("secondhand_user_profile_access", "reason"), String.class);
    private static final Field<LocalDateTime> VIEWED_AT =
            field(name("secondhand_user_profile_access", "viewed_at"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqSecondhandProfileAccessAuditRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public void insert(AccessRecord record) {
        Objects.requireNonNull(record, "record");
        dsl.insertInto(table(name("secondhand_user_profile_access")))
                .set(ID, UuidBytes.toBytes(record.recordId().uuid()))
                .set(TENANT_ID, record.tenantId())
                .set(VIEWER_ID, UuidBytes.toBytes(record.viewerId().uuid()))
                .set(SUBJECT_ID, UuidBytes.toBytes(record.subjectId().uuid()))
                .set(REASON, record.reason())
                .set(VIEWED_AT, LocalDateTime.ofInstant(record.viewedAt(), java.time.ZoneOffset.UTC))
                .execute();
    }
}
