package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.instant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.FeedbackFollowUpRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

public final class JooqFeedbackFollowUpRepository implements FeedbackFollowUpRepository {
    private static final Table<?> SOURCES = table(name("feedback_ticket_secondhand_source"));
    private static final Table<?> SUPPLEMENTS = table(name("feedback_ticket_supplement"));
    private static final Field<Long> TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> TICKET_ID = field(name("ticket_id"), byte[].class);
    private static final Field<String> SOURCE_TYPE = field(name("source_type"), String.class);
    private static final Field<byte[]> SOURCE_ID = field(name("source_id"), byte[].class);
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<byte[]> SUBMITTER_ID = field(name("submitter_id"), byte[].class);
    private static final Field<String> REQUEST_KEY = field(name("request_key"), String.class);
    private static final Field<byte[]> BODY = field(name("body_ciphertext"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqFeedbackFollowUpRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = dsl;
        this.cipher = cipher;
    }

    @Override
    public Optional<Source> source(long tenantId, PublicId ticketId) {
        return dsl.select(SOURCE_TYPE, SOURCE_ID).from(SOURCES).where(scope(tenantId, ticketId))
                .fetchOptional(row -> new Source(SourceType.valueOf(row.value1()), id(row.value2())));
    }

    @Override
    public void link(long tenantId, PublicId ticketId, Source source) {
        dsl.insertInto(SOURCES).set(TENANT, tenantId).set(TICKET_ID, bytes(ticketId))
                .set(SOURCE_TYPE, source.type().name()).set(SOURCE_ID, bytes(source.id())).execute();
    }

    @Override
    public Optional<Supplement> findByKey(long tenantId, PublicId ticketId, String requestKey) {
        return dsl.select(ID, BODY, CREATED_AT).from(SUPPLEMENTS)
                .where(scope(tenantId, ticketId).and(REQUEST_KEY.eq(requestKey)))
                .fetchOptional(row -> supplement(tenantId, ticketId, row));
    }

    @Override
    public int supplementCount(long tenantId, PublicId ticketId) {
        return dsl.fetchCount(SUPPLEMENTS, scope(tenantId, ticketId));
    }

    @Override
    public List<Supplement> supplements(long tenantId, PublicId ticketId, int limit) {
        return dsl.select(ID, BODY, CREATED_AT).from(SUPPLEMENTS).where(scope(tenantId, ticketId))
                .orderBy(ID.asc()).limit(limit).fetch(row -> supplement(tenantId, ticketId, row));
    }

    @Override
    public void append(long tenantId, PublicId ticketId, PublicId submitterId, String requestKey,
                       Supplement supplement) {
        dsl.insertInto(SUPPLEMENTS).set(TENANT, tenantId).set(TICKET_ID, bytes(ticketId))
                .set(ID, bytes(supplement.id())).set(SUBMITTER_ID, bytes(submitterId)).set(REQUEST_KEY, requestKey)
                .set(BODY, cipher.encrypt(supplement.body(), aad(tenantId, ticketId, supplement.id())))
                .set(CREATED_AT, utc(supplement.createdAt())).execute();
    }

    private Supplement supplement(long tenantId, PublicId ticketId, Record row) {
        PublicId supplementId = id(row.get(ID));
        return new Supplement(supplementId, cipher.decryptToText(row.get(BODY), aad(tenantId, ticketId, supplementId)),
                instant(row.get(CREATED_AT)));
    }

    private static Condition scope(long tenantId, PublicId ticketId) {
        return TENANT.eq(tenantId).and(TICKET_ID.eq(bytes(ticketId)));
    }

    private static String aad(long tenantId, PublicId ticketId, PublicId supplementId) {
        return "feedback_ticket_supplement:" + tenantId + ":" + ticketId.value() + ":" + supplementId.value();
    }
}
