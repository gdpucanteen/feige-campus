package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy;
import com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy.Place;
import com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy.Snapshot;
import com.feige.v2.commerce.port.SecondhandMeetingRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSON;
import org.jooq.Table;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

public final class JooqSecondhandMeetingRepository implements SecondhandMeetingRepository {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final TypeReference<List<Place>> PLACES_TYPE = new TypeReference<>() { };
    private static final Table<?> POLICIES = table(name("secondhand_meetup_policy"));
    private static final Table<?> MEETINGS = table(name("secondhand_order_meetup"));
    private static final Field<Long> TENANT = field(name("tenant_id"), Long.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<Boolean> ENABLED = field(name("enabled"), Boolean.class);
    private static final Field<String> ZONE = field(name("time_zone"), String.class);
    private static final Field<JSON> PLACES = field(name("places_json"), JSON.class);
    private static final Field<Boolean> PRIVATE_RESCHEDULING = field(name("private_rescheduling_allowed"), Boolean.class);
    private static final Field<byte[]> UPDATED_BY = field(name("updated_by"), byte[].class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);
    private static final Field<byte[]> ORDER = field(name("order_id"), byte[].class);
    private static final Field<String> CODE = field(name("place_code"), String.class);
    private static final Field<String> CAMPUS = field(name("campus"), String.class);
    private static final Field<String> PLACE_NAME = field(name("place_name"), String.class);
    private static final Field<String> LOCATION = field(name("location_text"), String.class);
    private static final Field<LocalDateTime> MEETING_AT = field(name("meeting_at"), LocalDateTime.class);
    private static final Field<Long> POLICY_VERSION = field(name("policy_version"), Long.class);
    private static final Field<Long> MEETING_REVISION = field(name("meeting_revision"), Long.class);
    private static final Field<Long> CHECKED_VERSION = field(name("availability_checked_version"), Long.class);
    private static final Field<Boolean> NOTICE_SENT = field(name("availability_notice_sent"), Boolean.class);
    private static final Field<byte[]> EVENT_ID = field(name("event_id"), byte[].class);
    private static final Field<byte[]> ACTOR_ID = field(name("actor_id"), byte[].class);
    private static final Field<String> ACTION = field(name("action"), String.class);
    private static final Field<String> STATUS = field(name("status"), String.class);
    private static final Field<byte[]> INTENT = field(name("intent_ciphertext"), byte[].class);
    private static final Field<LocalDateTime> EVENT_AT = field(name("event_at"), LocalDateTime.class);
    private static final Table<?> NEGOTIATION = table(name("secondhand_order_meetup_negotiation"));

    private final DSLContext dsl;

    public JooqSecondhandMeetingRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public Optional<SecondhandMeetingPolicy> policy(long tenantId, boolean forShare) {
        var query = dsl.select(VERSION, ENABLED, ZONE, PLACES, PRIVATE_RESCHEDULING)
                .from(POLICIES).where(TENANT.eq(tenantId));
        return (forShare ? query.forShare() : query).fetchOptional(row -> new SecondhandMeetingPolicy(row.value1(),
                row.value2(), row.value3(), MAPPER.readValue(row.value4().data(), PLACES_TYPE),
                !Boolean.FALSE.equals(row.value5())));
    }

    @Override
    public boolean savePolicy(long tenantId, SecondhandMeetingPolicy policy, PublicId administrator, Instant changedAt) {
        JSON document = JSON.valueOf(MAPPER.writeValueAsString(policy.places()));
        byte[] operator = UuidBytes.toBytes(administrator.uuid());
        if (policy.version() == 1) {
            try {
                return dsl.insertInto(POLICIES, TENANT, VERSION, ENABLED, ZONE, PLACES,
                                PRIVATE_RESCHEDULING, UPDATED_BY, UPDATED_AT)
                        .values(tenantId, policy.version(), policy.enabled(), policy.timeZone(), document,
                                policy.privateReschedulingAllowed(), operator, utc(changedAt)).execute() == 1;
            } catch (RuntimeException failure) {
                if (!isDuplicateKey(failure)) throw failure;
                return false;
            }
        }
        return dsl.update(POLICIES).set(VERSION, policy.version()).set(ENABLED, policy.enabled())
                .set(ZONE, policy.timeZone()).set(PLACES, document)
                .set(PRIVATE_RESCHEDULING, policy.privateReschedulingAllowed()).set(UPDATED_BY, operator)
                .set(UPDATED_AT, utc(changedAt)).where(TENANT.eq(tenantId).and(VERSION.eq(policy.version() - 1)))
                .execute() == 1;
    }

    @Override
    public void attach(long tenantId, PublicId orderId, Snapshot snapshot) {
        dsl.insertInto(MEETINGS, TENANT, ORDER, CODE, CAMPUS, PLACE_NAME, LOCATION, ZONE, MEETING_AT,
                        POLICY_VERSION, CHECKED_VERSION)
                .values(tenantId, UuidBytes.toBytes(orderId.uuid()), snapshot.placeCode(), snapshot.campus(),
                        snapshot.placeName(), snapshot.location(), snapshot.timeZone(), utc(snapshot.at()),
                        snapshot.policyVersion(), snapshot.policyVersion()).execute();
    }

    @Override
    public Optional<Snapshot> find(long tenantId, PublicId orderId) {
        return dsl.select(CODE, CAMPUS, PLACE_NAME, LOCATION, ZONE, MEETING_AT, POLICY_VERSION).from(MEETINGS)
                .where(TENANT.eq(tenantId).and(ORDER.eq(UuidBytes.toBytes(orderId.uuid()))))
                .fetchOptional(row -> new Snapshot(row.value1(), row.value2(), row.value3(), row.value4(), row.value5(),
                        instant(row.value6()), row.value7()));
    }

    @Override
    public boolean replace(long tenantId, PublicId orderId, Snapshot snapshot, long expectedRevision) {
        return advanceRevision(tenantId, orderId, expectedRevision, snapshot);
    }

    @Override
    public boolean advanceRevision(long tenantId, PublicId orderId, long expectedRevision, Snapshot snapshot) {
        var update = dsl.update(MEETINGS).set(MEETING_REVISION, expectedRevision + 1);
        if (snapshot != null) {
            update.set(CODE, snapshot.placeCode()).set(CAMPUS, snapshot.campus())
                    .set(PLACE_NAME, snapshot.placeName()).set(LOCATION, snapshot.location()).set(ZONE, snapshot.timeZone())
                    .set(MEETING_AT, utc(snapshot.at())).set(POLICY_VERSION, snapshot.policyVersion())
                    .set(CHECKED_VERSION, snapshot.policyVersion()).set(NOTICE_SENT, false);
        }
        return update
                .where(TENANT.eq(tenantId).and(ORDER.eq(UuidBytes.toBytes(orderId.uuid())))
                        .and(MEETING_REVISION.eq(expectedRevision)))
                .execute() == 1;
    }

    @Override
    public List<AvailabilityCandidate> pendingAvailability(Instant now, int limit) {
        return dsl.resultQuery("""
                SELECT m.tenant_id, m.order_id
                FROM secondhand_order_meetup m
                JOIN secondhand_meetup_policy p ON p.tenant_id=m.tenant_id
                JOIN secondhand_order o ON o.tenant_id=m.tenant_id AND o.id=m.order_id
                WHERE m.meeting_at > ? AND m.place_code IS NOT NULL
                    AND (m.availability_checked_version IS NULL OR m.availability_checked_version <> p.version)
                    AND o.order_state IN ('CREATED','RESERVED','PAID','SHIPPED')
                ORDER BY m.meeting_at, m.tenant_id, m.order_id LIMIT ?
                """, utc(now), limit).fetch(row -> new AvailabilityCandidate(row.get("tenant_id", Long.class),
                        PublicId.of(UuidBytes.fromBytes(row.get("order_id", byte[].class)))));
    }

    @Override
    public Optional<Availability> availability(long tenantId, PublicId orderId) {
        return dsl.select(CODE, CAMPUS, PLACE_NAME, LOCATION, ZONE, MEETING_AT, POLICY_VERSION, CHECKED_VERSION,
                        NOTICE_SENT)
                .from(MEETINGS).where(TENANT.eq(tenantId).and(ORDER.eq(UuidBytes.toBytes(orderId.uuid()))))
                .fetchOptional(row -> new Availability(new Snapshot(row.value1(), row.value2(), row.value3(),
                        row.value4(), row.value5(), instant(row.value6()), row.value7()), row.value8(), row.value9()));
    }

    @Override
    public void recordAvailability(long tenantId, PublicId orderId, long policyVersion, boolean unavailable) {
        dsl.update(MEETINGS).set(CHECKED_VERSION, policyVersion).set(NOTICE_SENT, unavailable)
                .where(TENANT.eq(tenantId).and(ORDER.eq(UuidBytes.toBytes(orderId.uuid())))).execute();
    }

    @Override
    public long revision(long tenantId, PublicId orderId) {
        return dsl.select(MEETING_REVISION).from(MEETINGS)
                .where(TENANT.eq(tenantId).and(ORDER.eq(UuidBytes.toBytes(orderId.uuid()))))
                .fetchOptional(MEETING_REVISION).orElse(0L);
    }

    @Override
    public Optional<NegotiationEvent> latestNegotiation(long tenantId, PublicId orderId) {
        return dsl.select(VERSION, EVENT_ID, ACTOR_ID, ACTION, STATUS, INTENT, EVENT_AT).from(NEGOTIATION)
                .where(TENANT.eq(tenantId).and(ORDER.eq(UuidBytes.toBytes(orderId.uuid()))))
                .orderBy(VERSION.desc()).limit(1).fetchOptional(this::negotiationRow);
    }

    @Override
    public List<NegotiationEvent> negotiationHistory(long tenantId, PublicId orderId) {
        return dsl.select(VERSION, EVENT_ID, ACTOR_ID, ACTION, STATUS, INTENT, EVENT_AT).from(NEGOTIATION)
                .where(TENANT.eq(tenantId).and(ORDER.eq(UuidBytes.toBytes(orderId.uuid()))))
                .orderBy(VERSION.asc()).fetch(this::negotiationRow);
    }

    @Override
    public boolean appendNegotiation(long tenantId, PublicId orderId, NegotiationEvent event, long expectedVersion) {
        long actual = dsl.select(MEETING_REVISION).from(MEETINGS)
                .where(TENANT.eq(tenantId).and(ORDER.eq(UuidBytes.toBytes(orderId.uuid()))))
                .forUpdate().fetchOptional(MEETING_REVISION).orElse(-1L);
        if (actual != expectedVersion) return false;
        dsl.insertInto(NEGOTIATION, TENANT, ORDER, VERSION, EVENT_ID, ACTOR_ID, ACTION, STATUS, INTENT, EVENT_AT)
                .values(tenantId, UuidBytes.toBytes(orderId.uuid()), event.version(),
                        UuidBytes.toBytes(event.eventId().uuid()), UuidBytes.toBytes(event.actorId().uuid()),
                        event.action(), event.status(), event.intentCiphertext(), utc(event.at())).execute();
        return true;
    }

    private NegotiationEvent negotiationRow(org.jooq.Record row) {
        return new NegotiationEvent(row.get(VERSION), PublicId.of(UuidBytes.fromBytes(row.get(EVENT_ID))),
                PublicId.of(UuidBytes.fromBytes(row.get(ACTOR_ID))), row.get(ACTION), row.get(STATUS),
                row.get(INTENT), instant(row.get(EVENT_AT)));
    }
}
