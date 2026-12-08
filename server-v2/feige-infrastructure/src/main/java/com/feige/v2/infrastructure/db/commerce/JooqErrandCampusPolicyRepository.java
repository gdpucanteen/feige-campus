package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.port.ErrandCampusPolicyRepository;
import com.feige.v2.commerce.port.ErrandCampusPolicyRepository.PolicyAudit;
import com.feige.v2.commerce.port.ErrandCampusPolicyRepository.PolicyRow;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/** {@code errand_school_policy} 与只增审计表的 jOOQ 适配器。 */
public final class JooqErrandCampusPolicyRepository implements ErrandCampusPolicyRepository {

    private static final Table<?> POLICIES = table(name("errand_school_policy"));
    private static final Table<?> AUDITS = table(name("errand_school_policy_audit"));
    private static final Field<Long> TENANT_ID = field(name("errand_school_policy", "tenant_id"), Long.class);
    private static final Field<Boolean> PUBLISH_ENABLED =
            field(name("errand_school_policy", "publish_enabled"), Boolean.class);
    private static final Field<Boolean> ACCEPT_ENABLED =
            field(name("errand_school_policy", "accept_enabled"), Boolean.class);
    private static final Field<String> TIME_ZONE = field(name("errand_school_policy", "time_zone_id"), String.class);
    private static final Field<Long> VERSION = field(name("errand_school_policy", "row_version"), Long.class);
    private static final Field<byte[]> UPDATED_BY = field(name("errand_school_policy", "updated_by"), byte[].class);
    private static final Field<LocalDateTime> UPDATED_AT =
            field(name("errand_school_policy", "updated_at"), LocalDateTime.class);
    private static final Field<String> REASON = field(name("errand_school_policy", "change_reason"), String.class);
    private static final Table<?> SCHOOLS = table(name("school"));
    private static final Field<Long> SCHOOL_ID = field(name("school", "id"), Long.class);

    private final DSLContext dsl;

    public JooqErrandCampusPolicyRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<PolicyRow> find(long tenantId) {
        return dsl.select(PUBLISH_ENABLED, ACCEPT_ENABLED, TIME_ZONE, VERSION, UPDATED_BY, UPDATED_AT, REASON)
                .from(POLICIES).where(TENANT_ID.eq(tenantId)).limit(1).fetchOptional(row -> map(row, tenantId));
    }

    @Override
    public void lockScope(long tenantId) {
        Long schoolId = dsl.select(SCHOOL_ID).from(SCHOOLS).where(SCHOOL_ID.eq(tenantId)).forUpdate()
                .fetchOne(SCHOOL_ID);
        if (schoolId == null) throw ErrorCode.RESOURCE_NOT_FOUND.of("学校不存在: " + tenantId);
    }

    @Override
    public boolean save(PolicyRow next, long expectedVersion, PolicyAudit audit) {
        Objects.requireNonNull(next, "next");
        Objects.requireNonNull(audit, "audit");
        if (next.version() != expectedVersion + 1 || next.tenantId() != audit.tenantId()
                || next.version() != audit.version()) {
            throw ErrorCode.VALIDATION_FAILED.of("跑腿策略版本与审计事实不一致");
        }
        int changed;
        if (expectedVersion == 0) {
            try {
                changed = dsl.insertInto(POLICIES)
                        .set(TENANT_ID, next.tenantId())
                        .set(PUBLISH_ENABLED, next.publishEnabled())
                        .set(ACCEPT_ENABLED, next.acceptEnabled())
                        .set(TIME_ZONE, next.timeZone().getId())
                        .set(VERSION, next.version())
                        .set(UPDATED_BY, UuidBytes.toBytes(next.updatedBy().uuid()))
                        .set(UPDATED_AT, utc(next.updatedAt()))
                        .set(REASON, next.changeReason())
                        .execute();
            } catch (RuntimeException duplicateOrFailure) {
                if (isDuplicateKey(duplicateOrFailure)) return false;
                throw duplicateOrFailure;
            }
        } else {
            changed = dsl.update(POLICIES)
                    .set(PUBLISH_ENABLED, next.publishEnabled())
                    .set(ACCEPT_ENABLED, next.acceptEnabled())
                    .set(TIME_ZONE, next.timeZone().getId())
                    .set(VERSION, next.version())
                    .set(UPDATED_BY, UuidBytes.toBytes(next.updatedBy().uuid()))
                    .set(UPDATED_AT, utc(next.updatedAt()))
                    .set(REASON, next.changeReason())
                    .where(TENANT_ID.eq(next.tenantId()).and(VERSION.eq(expectedVersion)))
                    .execute();
        }
        if (changed == 0) return false;
        appendAudit(audit);
        return true;
    }

    private void appendAudit(PolicyAudit audit) {
        dsl.insertInto(AUDITS)
                .set(field(name("errand_school_policy_audit", "id"), byte[].class),
                        UuidBytes.toBytes(audit.id().uuid()))
                .set(field(name("errand_school_policy_audit", "tenant_id"), Long.class), audit.tenantId())
                .set(field(name("errand_school_policy_audit", "version"), Long.class), audit.version())
                .set(field(name("errand_school_policy_audit", "before_publish_enabled"), Boolean.class),
                        audit.beforePublishEnabled())
                .set(field(name("errand_school_policy_audit", "after_publish_enabled"), Boolean.class),
                        audit.afterPublishEnabled())
                .set(field(name("errand_school_policy_audit", "before_accept_enabled"), Boolean.class),
                        audit.beforeAcceptEnabled())
                .set(field(name("errand_school_policy_audit", "after_accept_enabled"), Boolean.class),
                        audit.afterAcceptEnabled())
                .set(field(name("errand_school_policy_audit", "before_time_zone_id"), String.class),
                        audit.beforeTimeZone().getId())
                .set(field(name("errand_school_policy_audit", "after_time_zone_id"), String.class),
                        audit.afterTimeZone().getId())
                .set(field(name("errand_school_policy_audit", "change_reason"), String.class), audit.reason())
                .set(field(name("errand_school_policy_audit", "operator_id"), byte[].class),
                        UuidBytes.toBytes(audit.operatorId().uuid()))
                .set(field(name("errand_school_policy_audit", "created_at"), LocalDateTime.class),
                        utc(audit.createdAt()))
                .execute();
    }

    private static PolicyRow map(Record row, long tenantId) {
        try {
            return new PolicyRow(tenantId,
                    Boolean.TRUE.equals(requireColumn(row.get(PUBLISH_ENABLED), "publish_enabled", "跑腿策略", null)),
                    Boolean.TRUE.equals(requireColumn(row.get(ACCEPT_ENABLED), "accept_enabled", "跑腿策略", null)),
                    ZoneId.of(requireColumn(row.get(TIME_ZONE), "time_zone_id", "跑腿策略", null)),
                    requireColumn(row.get(VERSION), "row_version", "跑腿策略", null),
                    requireColumn(id(row.get(UPDATED_BY)), "updated_by", "跑腿策略", null),
                    requireInstant(row.get(UPDATED_AT), "updated_at", "跑腿策略", null),
                    requireColumn(row.get(REASON), "change_reason", "跑腿策略", null));
        } catch (java.time.DateTimeException malformed) {
            throw ErrorCode.INTERNAL_ERROR.of("跑腿学校策略包含无效时区", malformed);
        }
    }
}
