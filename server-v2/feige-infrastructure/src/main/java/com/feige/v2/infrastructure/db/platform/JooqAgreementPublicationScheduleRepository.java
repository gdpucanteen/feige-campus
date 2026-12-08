package com.feige.v2.infrastructure.db.platform;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AgreementPublicationSchedule;
import com.feige.v2.platform.operation.AgreementPublicationScheduleStore;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.exception.DataAccessException;
import org.jooq.impl.DSL;

/** MySQL 排期事实与 CAS；到时锁同一行，跨副本只允许一次状态推进。 */
public final class JooqAgreementPublicationScheduleRepository implements AgreementPublicationScheduleStore {
    private static final Table<?> SCHEDULE = DSL.table(DSL.name("agreement_publication_schedule"));
    private static final Table<?> DOCUMENT = DSL.table(DSL.name("agreement_document"));
    private static final Table<?> DRAFT = DSL.table(DSL.name("agreement_online_draft"));
    private static final Table<?> REVISION = DSL.table(DSL.name("agreement_revision"));
    private static final Field<byte[]> ID = DSL.field(DSL.name("id"), byte[].class);
    private static final Field<String> DOC_KEY = DSL.field(DSL.name("doc_key"), String.class);
    private static final Field<Long> EDIT_REVISION = DSL.field(DSL.name("edit_revision"), Long.class);
    private static final Field<Long> DRAFT_EDIT_REVISION = DSL.field(DSL.name("draft_edit_revision"), Long.class);
    private static final Field<LocalDateTime> EFFECTIVE_AT = DSL.field(DSL.name("effective_at"), LocalDateTime.class);
    private static final Field<String> STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<String> SCHEDULED_BY = DSL.field(DSL.name("scheduled_by"), String.class);
    private static final Field<String> REASON = DSL.field(DSL.name("reason"), String.class);
    private static final Field<LocalDateTime> CREATED_AT = DSL.field(DSL.name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> PROCESSED_AT = DSL.field(DSL.name("processed_at"), LocalDateTime.class);
    private static final Field<String> FAILURE_REASON = DSL.field(DSL.name("failure_reason"), String.class);
    private static final Field<String> RESOLVED_BY = DSL.field(DSL.name("resolved_by"), String.class);
    private static final Field<String> DOC_STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<String> VERSION = DSL.field(DSL.name("version"), String.class);
    private static final Field<String> DOC_VERSION = DSL.field(DSL.name("doc_version"), String.class);
    private static final String WAITING = AgreementPublicationSchedule.Status.SCHEDULED.name();

    private final DSLContext dsl;

    public JooqAgreementPublicationScheduleRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<AgreementPublicationSchedule> latest(String docKey) {
        return dsl.select(ID, DOC_KEY, DRAFT_EDIT_REVISION, EFFECTIVE_AT, STATUS,
                        SCHEDULED_BY, REASON, CREATED_AT, PROCESSED_AT, FAILURE_REASON, RESOLVED_BY)
                .from(SCHEDULE).where(DOC_KEY.eq(docKey)).orderBy(CREATED_AT.desc(), ID.desc()).limit(1)
                .fetchOptional().map(JooqAgreementPublicationScheduleRepository::map);
    }

    @Override
    public Optional<AgreementPublicationSchedule> find(String docKey, String scheduleId) {
        return dsl.select(ID, DOC_KEY, DRAFT_EDIT_REVISION, EFFECTIVE_AT, STATUS,
                        SCHEDULED_BY, REASON, CREATED_AT, PROCESSED_AT, FAILURE_REASON, RESOLVED_BY)
                .from(SCHEDULE).where(DOC_KEY.eq(docKey)).and(ID.eq(idBytes(scheduleId)))
                .fetchOptional().map(JooqAgreementPublicationScheduleRepository::map);
    }

    @Override
    public boolean insert(AgreementPublicationSchedule schedule) {
        var main = dsl.select(DOC_STATUS, EDIT_REVISION, VERSION).from(DOCUMENT)
                .where(DOC_KEY.eq(schedule.docKey())).forUpdate().fetchOne();
        if (main == null) return false;
        var draft = dsl.select(EDIT_REVISION, VERSION).from(DRAFT)
                .where(DOC_KEY.eq(schedule.docKey())).forUpdate().fetchOne();
        long revision = draft == null ? main.get(EDIT_REVISION) : draft.get(EDIT_REVISION);
        String version = draft == null ? main.get(VERSION) : draft.get(VERSION);
        if (revision != schedule.draftEditRevision()
                || (draft == null && !"DRAFT".equals(main.get(DOC_STATUS)))) return false;
        boolean alreadyPublished = dsl.fetchExists(dsl.selectOne().from(REVISION)
                .where(DOC_KEY.eq(schedule.docKey())).and(DOC_VERSION.eq(version)));
        if (alreadyPublished) return false;
        try {
            return dsl.insertInto(SCHEDULE)
                    .set(ID, idBytes(schedule.id()))
                    .set(DOC_KEY, schedule.docKey())
                    .set(DRAFT_EDIT_REVISION, schedule.draftEditRevision())
                    .set(EFFECTIVE_AT, utc(schedule.effectiveAt()))
                    .set(STATUS, WAITING)
                    .set(SCHEDULED_BY, schedule.scheduledBy())
                    .set(REASON, schedule.reason())
                    .set(CREATED_AT, utc(schedule.createdAt()))
                    .execute() == 1;
        } catch (DataAccessException duplicate) {
            if (isDuplicateKey(duplicate)) return false;
            throw duplicate;
        }
    }

    @Override
    public boolean cancel(String docKey, String scheduleId, String cancelledBy, Instant at) {
        return dsl.update(SCHEDULE).set(STATUS, AgreementPublicationSchedule.Status.CANCELLED.name())
                .set(PROCESSED_AT, utc(at)).set(RESOLVED_BY, cancelledBy)
                .where(ID.eq(idBytes(scheduleId))).and(DOC_KEY.eq(docKey)).and(STATUS.eq(WAITING))
                .execute() == 1;
    }

    @Override
    public List<String> dueIds(Instant at, int limit) {
        return dsl.select(ID).from(SCHEDULE).where(STATUS.eq(WAITING))
                .and(EFFECTIVE_AT.le(utc(at))).orderBy(EFFECTIVE_AT.asc(), ID.asc())
                .limit(limit).fetch(ID).stream()
                .map(bytes -> PublicId.of(UuidBytes.fromBytes(bytes)).value()).toList();
    }

    @Override
    public Optional<AgreementPublicationSchedule> lockDue(String scheduleId, Instant at) {
        return dsl.select(ID, DOC_KEY, DRAFT_EDIT_REVISION, EFFECTIVE_AT, STATUS,
                        SCHEDULED_BY, REASON, CREATED_AT, PROCESSED_AT, FAILURE_REASON, RESOLVED_BY)
                .from(SCHEDULE).where(ID.eq(idBytes(scheduleId))).and(STATUS.eq(WAITING))
                .and(EFFECTIVE_AT.le(utc(at))).forUpdate().fetchOptional()
                .map(JooqAgreementPublicationScheduleRepository::map);
    }

    @Override
    public boolean markApplied(String scheduleId, Instant at) {
        return dsl.update(SCHEDULE).set(STATUS, AgreementPublicationSchedule.Status.APPLIED.name())
                .set(PROCESSED_AT, utc(at)).set(RESOLVED_BY, "system:scheduled-publish")
                .where(ID.eq(idBytes(scheduleId))).and(STATUS.eq(WAITING)).execute() == 1;
    }

    @Override
    public boolean markFailed(String scheduleId, Instant at, String reason) {
        return dsl.update(SCHEDULE).set(STATUS, AgreementPublicationSchedule.Status.FAILED.name())
                .set(PROCESSED_AT, utc(at)).set(FAILURE_REASON, reason)
                .set(RESOLVED_BY, "system:scheduled-publish")
                .where(ID.eq(idBytes(scheduleId))).and(STATUS.eq(WAITING)).execute() == 1;
    }

    private static AgreementPublicationSchedule map(Record row) {
        return new AgreementPublicationSchedule(
                PublicId.of(UuidBytes.fromBytes(row.get(ID))).value(), row.get(DOC_KEY),
                row.get(DRAFT_EDIT_REVISION), instant(row.get(EFFECTIVE_AT)),
                AgreementPublicationSchedule.Status.valueOf(row.get(STATUS)), row.get(SCHEDULED_BY),
                row.get(REASON), instant(row.get(CREATED_AT)), instant(row.get(PROCESSED_AT)),
                row.get(FAILURE_REASON), row.get(RESOLVED_BY));
    }

    private static byte[] idBytes(String id) {
        return UuidBytes.toBytes(PublicId.of(java.util.UUID.fromString(id)).uuid());
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    private static boolean isDuplicateKey(DataAccessException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getErrorCode() == 1062) return true;
        }
        return false;
    }
}
