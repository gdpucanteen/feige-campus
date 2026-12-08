package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy;
import com.feige.v2.commerce.port.SecondhandLegacyNoticePolicyRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/** {@code secondhand_legacy_notice_policy} 的逐校乐观锁存储。 */
public final class JooqSecondhandLegacyNoticePolicyRepository
        implements SecondhandLegacyNoticePolicyRepository {

    private static final Table<?> POLICY = table(name("secondhand_legacy_notice_policy"));
    private static final Field<Long> TENANT = field(name("secondhand_legacy_notice_policy", "tenant_id"), Long.class);
    private static final Field<Boolean> ENABLED =
            field(name("secondhand_legacy_notice_policy", "enabled"), Boolean.class);
    private static final Field<Integer> INTERVAL_HOURS =
            field(name("secondhand_legacy_notice_policy", "reminder_interval_hours"), Integer.class);
    private static final Field<Integer> MAX_COUNT =
            field(name("secondhand_legacy_notice_policy", "max_reminder_count"), Integer.class);
    private static final Field<Integer> WINDOW_DAYS =
            field(name("secondhand_legacy_notice_policy", "response_window_days"), Integer.class);
    private static final Field<String> OVERDUE_ACTION =
            field(name("secondhand_legacy_notice_policy", "overdue_action"), String.class);
    private static final Field<Integer> REVISION =
            field(name("secondhand_legacy_notice_policy", "revision"), Integer.class);
    private static final Field<LocalDateTime> UPDATED_AT =
            field(name("secondhand_legacy_notice_policy", "updated_at"), LocalDateTime.class);
    private static final Field<byte[]> UPDATED_BY =
            field(name("secondhand_legacy_notice_policy", "updated_by"), byte[].class);
    private static final Table<?> APPROVAL = table(name("secondhand_legacy_policy_approval"));
    private static final Field<Long> APPROVAL_TENANT = field(name("secondhand_legacy_policy_approval", "tenant_id"), Long.class);
    private static final Field<Long> APPROVAL_REVISION = field(name("secondhand_legacy_policy_approval", "policy_revision"), Long.class);
    private static final Field<String> APPROVAL_STATE = field(name("secondhand_legacy_policy_approval", "state"), String.class);
    private static final Field<LocalDateTime> APPROVAL_VALID_UNTIL =
            field(name("secondhand_legacy_policy_approval", "valid_until"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqSecondhandLegacyNoticePolicyRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<Snapshot> find(long tenantId) {
        return find(tenantId, false);
    }

    @Override
    public Optional<Snapshot> lockForOverdueAction(long tenantId) {
        return find(tenantId, true);
    }

    @Override
    public Optional<Snapshot> lockForApprovalRequest(long tenantId) {
        var query = dsl.select(ENABLED, INTERVAL_HOURS, MAX_COUNT, WINDOW_DAYS, OVERDUE_ACTION, REVISION)
                .from(POLICY).where(TENANT.eq(tenantId));
        return query.forUpdate().fetchOptional(row -> new Snapshot(new SecondhandLegacyNoticePolicy(
                        Boolean.TRUE.equals(row.get(ENABLED)), row.get(INTERVAL_HOURS), row.get(MAX_COUNT),
                        row.get(WINDOW_DAYS), SecondhandLegacyNoticePolicy.OverdueAction.valueOf(
                                row.get(OVERDUE_ACTION))),
                row.get(REVISION).longValue()));
    }

    @Override
    public boolean hasActiveSoftDeleteApproval(long tenantId, long revision, Instant now) {
        return dsl.fetchExists(dsl.selectOne().from(APPROVAL).where(APPROVAL_TENANT.eq(tenantId))
                .and(APPROVAL_REVISION.eq(revision)).and(APPROVAL_STATE.eq("APPROVED"))
                .and(APPROVAL_VALID_UNTIL.gt(LocalDateTime.ofInstant(now, ZoneOffset.UTC))));
    }

    private Optional<Snapshot> find(long tenantId, boolean lock) {
        var query = dsl.select(ENABLED, INTERVAL_HOURS, MAX_COUNT, WINDOW_DAYS, OVERDUE_ACTION, REVISION)
                .from(POLICY).where(TENANT.eq(tenantId));
        var result = lock ? query.forShare() : query;
        return result.fetchOptional(row -> new Snapshot(new SecondhandLegacyNoticePolicy(
                        Boolean.TRUE.equals(row.get(ENABLED)), row.get(INTERVAL_HOURS), row.get(MAX_COUNT),
                        row.get(WINDOW_DAYS), SecondhandLegacyNoticePolicy.OverdueAction.valueOf(
                                row.get(OVERDUE_ACTION))),
                row.get(REVISION).longValue()));
    }

    @Override
    public boolean saveVersioned(long tenantId, SecondhandLegacyNoticePolicy policy, PublicId updatedBy,
                                 Instant at, long expectedVersion) {
        Objects.requireNonNull(policy, "policy");
        Objects.requireNonNull(updatedBy, "updatedBy");
        LocalDateTime timestamp = LocalDateTime.ofInstant(at, ZoneOffset.UTC);
        if (expectedVersion == 0) {
            try {
                dsl.insertInto(POLICY).set(TENANT, tenantId).set(ENABLED, policy.enabled())
                        .set(INTERVAL_HOURS, policy.reminderIntervalHours())
                        .set(MAX_COUNT, policy.maxReminderCount()).set(WINDOW_DAYS, policy.responseWindowDays())
                        .set(OVERDUE_ACTION, policy.overdueAction().name()).set(REVISION, 1)
                        .set(UPDATED_AT, timestamp).set(UPDATED_BY, UuidBytes.toBytes(updatedBy.uuid())).execute();
                return true;
            } catch (RuntimeException failure) {
                if (!CommerceValues.isDuplicateKey(failure)) throw failure;
                return false;
            }
        }
        return dsl.update(POLICY).set(ENABLED, policy.enabled())
                .set(INTERVAL_HOURS, policy.reminderIntervalHours())
                .set(MAX_COUNT, policy.maxReminderCount()).set(WINDOW_DAYS, policy.responseWindowDays())
                .set(OVERDUE_ACTION, policy.overdueAction().name())
                .set(REVISION, Math.toIntExact(expectedVersion) + 1)
                .set(UPDATED_AT, timestamp).set(UPDATED_BY, UuidBytes.toBytes(updatedBy.uuid()))
                .where(TENANT.eq(tenantId)).and(REVISION.eq(Math.toIntExact(expectedVersion))).execute() > 0;
    }
}
