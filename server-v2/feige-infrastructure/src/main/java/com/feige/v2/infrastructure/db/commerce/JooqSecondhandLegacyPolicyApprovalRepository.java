package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/** MySQL implementation of school-scoped anonymous retention approvals. */
public final class JooqSecondhandLegacyPolicyApprovalRepository
        implements SecondhandLegacyPolicyApprovalRepository {

    private static final Table<?> APPROVAL = table(name("secondhand_legacy_policy_approval"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT = field(name("tenant_id"), Long.class);
    private static final Field<Long> POLICY_REVISION = field(name("policy_revision"), Long.class);
    private static final Field<byte[]> REQUESTED_BY = field(name("requested_by"), byte[].class);
    private static final Field<String> REQUEST_REASON = field(name("request_reason"), String.class);
    private static final Field<String> REQUEST_KEY_HASH = field(name("request_key_hash"), String.class);
    private static final Field<String> REQUEST_FINGERPRINT = field(name("request_fingerprint"), String.class);
    private static final Field<LocalDateTime> REQUESTED_AT = field(name("requested_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> EXPIRES_AT = field(name("expires_at"), LocalDateTime.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<byte[]> DECIDED_BY = field(name("decided_by"), byte[].class);
    private static final Field<String> DECISION_REASON = field(name("decision_reason"), String.class);
    private static final Field<String> DECISION_KEY_HASH = field(name("decision_key_hash"), String.class);
    private static final Field<String> DECISION_FINGERPRINT = field(name("decision_fingerprint"), String.class);
    private static final Field<LocalDateTime> DECIDED_AT = field(name("decided_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> VALID_UNTIL = field(name("valid_until"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);

    private final DSLContext dsl;

    public JooqSecondhandLegacyPolicyApprovalRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<Approval> find(long tenantId, PublicId approvalId) {
        return dsl.select(ID, TENANT, POLICY_REVISION, REQUESTED_BY, REQUEST_REASON, REQUEST_KEY_HASH,
                        REQUEST_FINGERPRINT, REQUESTED_AT, EXPIRES_AT,
                        STATE, DECIDED_BY, DECISION_REASON, DECIDED_AT, VALID_UNTIL, VERSION)
                .from(APPROVAL).where(TENANT.eq(tenantId)).and(ID.eq(bytes(approvalId)))
                .fetchOptional(JooqSecondhandLegacyPolicyApprovalRepository::map);
    }

    @Override
    public Optional<Approval> findForUpdate(long tenantId, PublicId approvalId) {
        return dsl.select(ID, TENANT, POLICY_REVISION, REQUESTED_BY, REQUEST_REASON, REQUEST_KEY_HASH,
                        REQUEST_FINGERPRINT, REQUESTED_AT, EXPIRES_AT,
                        STATE, DECIDED_BY, DECISION_REASON, DECIDED_AT, VALID_UNTIL, VERSION)
                .from(APPROVAL).where(TENANT.eq(tenantId)).and(ID.eq(bytes(approvalId))).forUpdate()
                .fetchOptional(JooqSecondhandLegacyPolicyApprovalRepository::map);
    }

    @Override
    public Optional<Approval> active(long tenantId, long policyRevision, Instant now) {
        return dsl.select(ID, TENANT, POLICY_REVISION, REQUESTED_BY, REQUEST_REASON, REQUEST_KEY_HASH,
                        REQUEST_FINGERPRINT, REQUESTED_AT, EXPIRES_AT,
                        STATE, DECIDED_BY, DECISION_REASON, DECIDED_AT, VALID_UNTIL, VERSION)
                .from(APPROVAL).where(TENANT.eq(tenantId)).and(POLICY_REVISION.eq(policyRevision))
                .and(STATE.eq(State.APPROVED.name())).and(VALID_UNTIL.gt(utc(now)))
                .orderBy(DECIDED_AT.desc(), ID.desc()).limit(1)
                .fetchOptional(JooqSecondhandLegacyPolicyApprovalRepository::map);
    }

    @Override
    public boolean hasPending(long tenantId, long policyRevision, Instant now) {
        return dsl.fetchExists(dsl.selectOne().from(APPROVAL).where(TENANT.eq(tenantId))
                .and(POLICY_REVISION.eq(policyRevision)).and(STATE.eq(State.PENDING.name()))
                .and(EXPIRES_AT.gt(utc(now))));
    }

    @Override
    public Optional<Approval> findByIdempotency(long tenantId, PublicId requesterId, String keyHash) {
        return dsl.select(ID, TENANT, POLICY_REVISION, REQUESTED_BY, REQUEST_REASON, REQUEST_KEY_HASH,
                        REQUEST_FINGERPRINT, REQUESTED_AT, EXPIRES_AT, STATE, DECIDED_BY, DECISION_REASON,
                        DECIDED_AT, VALID_UNTIL, VERSION)
                .from(APPROVAL).where(TENANT.eq(tenantId)).and(REQUESTED_BY.eq(bytes(requesterId)))
                .and(REQUEST_KEY_HASH.eq(keyHash)).fetchOptional(JooqSecondhandLegacyPolicyApprovalRepository::map);
    }

    @Override
    public Optional<DecisionReplay> findByDecisionIdempotency(long tenantId, PublicId reviewerId, String keyHash) {
        return dsl.select(ID, DECISION_FINGERPRINT).from(APPROVAL).where(TENANT.eq(tenantId))
                .and(DECIDED_BY.eq(bytes(reviewerId))).and(DECISION_KEY_HASH.eq(keyHash))
                .forUpdate()
                .fetchOptional(row -> new DecisionReplay(PublicId.of(UuidBytes.fromBytes(row.get(ID))),
                        row.get(DECISION_FINGERPRINT)));
    }

    @Override
    public CursorPage<Approval> page(long tenantId, State state, PublicId cursor, int limit, Instant now) {
        var expired = STATE.eq(State.PENDING.name()).and(EXPIRES_AT.le(utc(now)));
        Field<String> displayedState = org.jooq.impl.DSL.when(expired, State.EXPIRED.name())
                .otherwise(STATE).as(STATE);
        var query = dsl.select(ID, TENANT, POLICY_REVISION, REQUESTED_BY, REQUEST_REASON, REQUEST_KEY_HASH,
                        REQUEST_FINGERPRINT, REQUESTED_AT, EXPIRES_AT,
                        displayedState, DECIDED_BY, DECISION_REASON, DECIDED_AT, VALID_UNTIL, VERSION)
                .from(APPROVAL).where(TENANT.eq(tenantId));
        if (state != null) {
            var matches = switch (state) {
                case EXPIRED -> STATE.eq(state.name()).or(expired);
                case PENDING -> STATE.eq(state.name()).and(EXPIRES_AT.gt(utc(now)));
                default -> STATE.eq(state.name());
            };
            query = query.and(matches);
        }
        if (cursor != null) {
            LocalDateTime anchorTime = dsl.select(REQUESTED_AT).from(APPROVAL).where(TENANT.eq(tenantId))
                    .and(ID.eq(bytes(cursor))).fetchOne(REQUESTED_AT);
            if (anchorTime == null) return new CursorPage<>(List.of(), null, false);
            query = query.and(REQUESTED_AT.lt(anchorTime)
                    .or(REQUESTED_AT.eq(anchorTime).and(ID.lt(bytes(cursor)))));
        }
        var rows = query.orderBy(REQUESTED_AT.desc(), ID.desc()).limit(limit + 1)
                .fetch(JooqSecondhandLegacyPolicyApprovalRepository::map);
        boolean more = rows.size() > limit;
        List<Approval> items = more ? List.copyOf(rows.subList(0, limit)) : List.copyOf(rows);
        String next = more && !items.isEmpty() ? items.get(items.size() - 1).id().value() : null;
        return new CursorPage<>(items, next, more);
    }

    @Override
    public Approval insert(Approval approval) {
        dsl.insertInto(APPROVAL).set(ID, bytes(approval.id())).set(TENANT, approval.tenantId())
                .set(POLICY_REVISION, approval.policyRevision()).set(REQUESTED_BY, bytes(approval.requestedBy()))
                .set(REQUEST_REASON, approval.requestReason()).set(REQUEST_KEY_HASH, approval.requestKeyHash())
                .set(REQUEST_FINGERPRINT, approval.requestFingerprint())
                .set(REQUESTED_AT, utc(approval.requestedAt()))
                .set(EXPIRES_AT, utc(approval.expiresAt())).set(STATE, approval.state().name())
                .set(VERSION, approval.version()).execute();
        return approval;
    }

    @Override
    public boolean decide(long tenantId, PublicId approvalId, long expectedVersion, PublicId reviewer,
                          Decision decision, String reason, Instant decidedAt, Instant validUntil) {
        return decideIdempotently(tenantId, approvalId, expectedVersion, reviewer, decision, reason,
                decidedAt, validUntil, null, null);
    }

    @Override
    public boolean decideIdempotently(long tenantId, PublicId approvalId, long expectedVersion, PublicId reviewer,
                                     Decision decision, String reason, Instant decidedAt, Instant validUntil,
                                     String decisionKeyHash, String decisionFingerprint) {
        var update = dsl.update(APPROVAL).set(STATE, decision == Decision.APPROVE
                        ? State.APPROVED.name() : State.REJECTED.name())
                .set(DECIDED_BY, bytes(reviewer)).set(DECISION_REASON, reason)
                .set(DECISION_KEY_HASH, decisionKeyHash).set(DECISION_FINGERPRINT, decisionFingerprint)
                .set(DECIDED_AT, utc(decidedAt)).set(VALID_UNTIL, validUntil == null ? null : utc(validUntil))
                .set(VERSION, expectedVersion + 1)
                .where(TENANT.eq(tenantId)).and(ID.eq(bytes(approvalId)))
                .and(STATE.eq(State.PENDING.name())).and(VERSION.eq(expectedVersion))
                .and(EXPIRES_AT.gt(utc(decidedAt)));
        try {
            return update.execute() == 1;
        } catch (RuntimeException failure) {
            if (decisionKeyHash != null && CommerceValues.isDuplicateKey(failure)) return false;
            throw failure;
        }
    }

    private static Approval map(org.jooq.Record row) {
        byte[] decidedBy = row.get(DECIDED_BY);
        LocalDateTime decidedAt = row.get(DECIDED_AT);
        LocalDateTime validUntil = row.get(VALID_UNTIL);
        return new Approval(PublicId.of(UuidBytes.fromBytes(row.get(ID))), row.get(TENANT), row.get(POLICY_REVISION),
                PublicId.of(UuidBytes.fromBytes(row.get(REQUESTED_BY))), row.get(REQUEST_REASON),
                row.get(REQUEST_KEY_HASH), row.get(REQUEST_FINGERPRINT),
                instant(row.get(REQUESTED_AT)), instant(row.get(EXPIRES_AT)), State.valueOf(row.get(STATE)),
                decidedBy == null ? null : PublicId.of(UuidBytes.fromBytes(decidedBy)), row.get(DECISION_REASON),
                decidedAt == null ? null : instant(decidedAt), validUntil == null ? null : instant(validUntil),
                row.get(VERSION));
    }

    private static byte[] bytes(PublicId id) {
        return UuidBytes.toBytes(id.uuid());
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime value) {
        return value.toInstant(ZoneOffset.UTC);
    }
}
