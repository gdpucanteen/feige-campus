package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.bytes;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.DirectMessageReportAccessPort;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/** Tenant and participant scoped gate for reporting an incoming, non-destroyed DM. */
public final class JooqDirectMessageReportAccess implements DirectMessageReportAccessPort {
    private static final Table<?> MESSAGE = table(name("direct_message"));
    private static final Table<?> CONVERSATION = table(name("conversation"));
    private static final Field<byte[]> MESSAGE_ID = field(name("direct_message", "id"), byte[].class);
    private static final Field<Long> MESSAGE_TENANT = field(name("direct_message", "tenant_id"), Long.class);
    private static final Field<byte[]> CONVERSATION_ID = field(name("direct_message", "conversation_id"), byte[].class);
    private static final Field<byte[]> SENDER_ID = field(name("direct_message", "sender_id"), byte[].class);
    private static final Field<LocalDateTime> RECALLED_AT = field(name("direct_message", "recalled_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> DESTROYED_AT = field(name("direct_message", "destroyed_at"), LocalDateTime.class);
    private static final Field<byte[]> CONVERSATION_ROW_ID = field(name("conversation", "id"), byte[].class);
    private static final Field<Long> CONVERSATION_TENANT = field(name("conversation", "tenant_id"), Long.class);
    private static final Field<byte[]> PARTICIPANT_A = field(name("conversation", "participant_a"), byte[].class);
    private static final Field<byte[]> PARTICIPANT_B = field(name("conversation", "participant_b"), byte[].class);

    private final DSLContext dsl;

    public JooqDirectMessageReportAccess(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean reportableBy(long tenantId, PublicId reporterId, PublicId messageId) {
        byte[] reporter = bytes(reporterId);
        return dsl.select(MESSAGE_ID).from(MESSAGE)
                .join(CONVERSATION).on(CONVERSATION_ROW_ID.eq(CONVERSATION_ID))
                .where(MESSAGE_ID.eq(bytes(messageId)))
                .and(MESSAGE_TENANT.eq(tenantId))
                .and(CONVERSATION_TENANT.eq(tenantId))
                .and(PARTICIPANT_A.eq(reporter).or(PARTICIPANT_B.eq(reporter)))
                .and(SENDER_ID.ne(reporter))
                .and(RECALLED_AT.isNull())
                .and(DESTROYED_AT.isNull())
                .limit(1)
                .forUpdate()
                // fetchOne(field) is rewritten by jOOQ on MySQL to SELECT EXISTS(...), which strips
                // the locking clause. Fetch the bounded row result explicitly so FOR UPDATE reaches MySQL.
                .fetch().isNotEmpty();
    }
}
