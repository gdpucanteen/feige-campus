package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.bytes;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.Channel;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.ChannelStatus;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.ExternalKey;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.Handling;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.LinkedOrder;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.LocalStatus;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.Observation;
import com.feige.v2.commerce.domain.trade.SecondhandComplaintPolicy;
import com.feige.v2.commerce.port.SecondhandChannelComplaintRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.exception.DataAccessException;

public final class JooqSecondhandChannelComplaintRepository implements SecondhandChannelComplaintRepository {
    private static final Table<?> ENTRIES = table(name("secondhand_channel_complaint"));
    private static final Table<?> POLICIES = table(name("secondhand_channel_complaint_policy"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT = field(name("tenant_id"), Long.class);
    private static final Field<String> CHANNEL = field(name("channel"), String.class);
    private static final Field<String> MERCHANT = field(name("merchant_ref"), String.class);
    private static final Field<String> EXTERNAL = field(name("complaint_ref"), String.class);
    private static final Field<String> STATUS = field(name("local_status"), String.class);
    private static final Field<byte[]> ORDER = field(name("order_id"), byte[].class);
    private static final Field<String> ORDER_NO = field(name("order_no"), String.class);
    private static final Field<String> CHANNEL_STATUS = field(name("channel_status"), String.class);
    private static final Field<String> SOURCE = field(name("channel_source_ref"), String.class);
    private static final Field<LocalDateTime> VERIFIED_AT = field(name("channel_verified_at"), LocalDateTime.class);
    private static final Field<byte[]> VERIFIED_BY = field(name("channel_verified_by"), byte[].class);
    private static final Field<byte[]> CREATED_BY = field(name("created_by"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<byte[]> UPDATED_BY = field(name("updated_by"), byte[].class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<byte[]> ASSIGNEE = field(name("assignee_id"), byte[].class);
    private static final Field<LocalDateTime> DUE_AT = field(name("response_due_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> ESCALATED_AT = field(name("escalated_at"), LocalDateTime.class);
    private static final Field<byte[]> ESCALATED_BY = field(name("escalated_by"), byte[].class);
    private static final Field<?>[] COLUMNS = { ID, TENANT, CHANNEL, MERCHANT, EXTERNAL, STATUS, ORDER, ORDER_NO,
            CHANNEL_STATUS, SOURCE, VERIFIED_AT, VERIFIED_BY, CREATED_BY, CREATED_AT, UPDATED_BY, UPDATED_AT, VERSION,
            ASSIGNEE, DUE_AT, ESCALATED_AT, ESCALATED_BY };

    private final DSLContext dsl;

    @Override
    public Optional<SecondhandComplaintPolicy> policy(long tenantId, SecondhandComplaintPolicy.Scope scope) {
        var policyTenant = field(name("tenant_id"), Long.class);
        var scopeChannel = field(name("scope_channel"), String.class);
        var scopeMerchant = field(name("scope_merchant"), String.class);
        var enabled = field(name("enabled"), Boolean.class);
        var minutes = field(name("response_minutes"), Integer.class);
        var assignee = field(name("escalation_assignee_id"), byte[].class);
        var version = field(name("version"), Long.class);
        var condition = policyTenant.eq(tenantId)
                .and(scopeChannel.eq(scope.channel() == null ? "" : scope.channel().name()))
                .and(scopeMerchant.eq(scope.merchantRef() == null ? "" : scope.merchantRef()));
        return dsl.select(enabled, minutes, assignee, version).from(POLICIES).where(condition)
                .fetchOptional(row -> new SecondhandComplaintPolicy(tenantId, scope.channel(), scope.merchantRef(),
                        row.value1(), row.value2(), id(row.value3()), null, row.value4()));
    }

    @Override
    public boolean savePolicy(SecondhandComplaintPolicy policy, long expectedVersion, Instant now) {
        var tenant = field(name("tenant_id"), Long.class);
        var channel = field(name("channel"), String.class);
        var merchant = field(name("merchant_ref"), String.class);
        var scopeChannel = field(name("scope_channel"), String.class);
        var scopeMerchant = field(name("scope_merchant"), String.class);
        var enabled = field(name("enabled"), Boolean.class);
        var minutes = field(name("response_minutes"), Integer.class);
        var assignee = field(name("escalation_assignee_id"), byte[].class);
        var version = field(name("version"), Long.class);
        var idField = field(name("id"), byte[].class);
        var updatedBy = field(name("updated_by"), byte[].class);
        var updatedAt = field(name("updated_at"), LocalDateTime.class);
        var update = dsl.update(POLICIES).set(enabled, policy.enabled()).set(minutes, policy.responseMinutes())
                .set(assignee, policy.escalationAssignee() == null ? null : bytes(policy.escalationAssignee()))
                .set(version, policy.version()).set(updatedBy, bytes(policy.updatedBy()))
                .set(updatedAt, utc(now)).where(tenant.eq(policy.tenantId()))
                .and(scopeChannel.eq(policy.channel() == null ? "" : policy.channel().name()))
                .and(scopeMerchant.eq(policy.merchantRef() == null ? "" : policy.merchantRef()))
                .and(version.eq(expectedVersion)).execute();
        if (update == 1) return true;
        if (expectedVersion != 0) return false;
        try {
            return dsl.insertInto(POLICIES).set(tenant, policy.tenantId())
                    .set(idField, bytes(PublicId.random()))
                    .set(channel, policy.channel() == null ? null : policy.channel().name())
                    .set(merchant, policy.merchantRef())
                    .set(scopeChannel, policy.channel() == null ? "" : policy.channel().name())
                    .set(scopeMerchant, policy.merchantRef() == null ? "" : policy.merchantRef())
                    .set(enabled, policy.enabled())
                    .set(minutes, policy.responseMinutes())
                    .set(assignee, policy.escalationAssignee() == null ? null : bytes(policy.escalationAssignee()))
                    .set(version, policy.version()).set(updatedBy, bytes(policy.updatedBy()))
                    .set(updatedAt, utc(now)).execute() == 1;
        } catch (DataAccessException failure) {
            if (com.feige.v2.infrastructure.db.DuplicateKeys.conflictsOn(failure, "uk_sh_complaint_policy_scope")) {
                return false;
            }
            throw failure;
        }
    }

    @Override
    public Optional<SecondhandComplaintPolicy.Effective> effectivePolicy(long tenantId, Channel channel,
                                                                          String merchantRef) {
        var specific = policy(tenantId, new SecondhandComplaintPolicy.Scope(channel, merchantRef));
        if (specific.isPresent()) return Optional.of(resolve(specific.get()));
        var channelWide = policy(tenantId, new SecondhandComplaintPolicy.Scope(channel, null));
        if (channelWide.isPresent()) return Optional.of(resolve(channelWide.get()));
        return policy(tenantId, new SecondhandComplaintPolicy.Scope(null, null)).map(JooqSecondhandChannelComplaintRepository::resolve);
    }

    private static SecondhandComplaintPolicy.Effective resolve(SecondhandComplaintPolicy policy) {
        boolean enabled = Boolean.TRUE.equals(policy.enabled());
        return new SecondhandComplaintPolicy.Effective(enabled,
                enabled ? java.time.Duration.ofMinutes(policy.responseMinutes()) : null,
                enabled ? policy.escalationAssignee() : null, policy.channel(), policy.merchantRef());
    }

    public JooqSecondhandChannelComplaintRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl);
    }

    @Override
    public boolean insert(SecondhandChannelComplaint entry) {
        var handling = entry.handling();
        try {
            return dsl.insertInto(ENTRIES).set(ID, bytes(entry.id())).set(TENANT, entry.tenantId())
                    .set(CHANNEL, entry.external().channel().name()).set(MERCHANT, entry.external().merchantRef())
                    .set(EXTERNAL, entry.external().complaintRef()).set(STATUS, entry.localStatus().name())
                    .set(CREATED_BY, bytes(entry.createdBy())).set(CREATED_AT, utc(entry.createdAt()))
                    .set(UPDATED_BY, bytes(entry.updatedBy())).set(UPDATED_AT, utc(entry.updatedAt()))
                    .set(DUE_AT, handling == null ? null : utc(handling.responseDueAt()))
                    .set(VERSION, entry.version()).execute() == 1;
        } catch (org.springframework.dao.DuplicateKeyException failure) {
            if (com.feige.v2.infrastructure.db.DuplicateKeys.conflictsOn(failure, "uk_sh_complaint_external")) return false;
            throw failure;
        } catch (DataAccessException failure) {
            if (com.feige.v2.infrastructure.db.DuplicateKeys.conflictsOn(failure, "uk_sh_complaint_external")) return false;
            throw failure;
        }
    }

    @Override
    public Optional<SecondhandChannelComplaint> find(long tenantId, PublicId id) {
        return dsl.select(COLUMNS).from(ENTRIES).where(scope(tenantId, id))
                .fetchOptional(JooqSecondhandChannelComplaintRepository::map);
    }

    @Override
    public Optional<SecondhandChannelComplaint> findByExternalForUpdate(long tenantId, ExternalKey key) {
        return dsl.select(COLUMNS).from(ENTRIES).where(TENANT.eq(tenantId))
                .and(CHANNEL.eq(key.channel().name())).and(MERCHANT.eq(key.merchantRef()))
                .and(EXTERNAL.eq(key.complaintRef())).forUpdate().fetchOptional(JooqSecondhandChannelComplaintRepository::map);
    }

    @Override
    public boolean compareAndSet(SecondhandChannelComplaint next, long expectedVersion) {
        var linked = next.linkedOrder();
        var observation = next.observation();
        var handling = next.handling();
        return dsl.update(ENTRIES).set(STATUS, next.localStatus().name())
                .set(ORDER, linked == null ? null : bytes(linked.id())).set(ORDER_NO, linked == null ? null : linked.orderNo())
                .set(CHANNEL_STATUS, observation == null ? null : observation.status().name())
                .set(SOURCE, observation == null ? null : observation.sourceRef())
                .set(VERIFIED_AT, observation == null ? null : utc(observation.verifiedAt()))
                .set(VERIFIED_BY, observation == null ? null : bytes(observation.verifiedBy()))
                .set(ASSIGNEE, handling == null ? null : bytes(handling.assigneeId()))
                .set(DUE_AT, handling == null ? null : utc(handling.responseDueAt()))
                .set(ESCALATED_AT, handling == null ? null : utc(handling.escalatedAt()))
                .set(ESCALATED_BY, handling == null ? null : bytes(handling.escalatedBy()))
                .set(UPDATED_BY, bytes(next.updatedBy())).set(UPDATED_AT, utc(next.updatedAt())).set(VERSION, next.version())
                .where(scope(next.tenantId(), next.id())).and(VERSION.eq(expectedVersion)).execute() == 1;
    }

    @Override
    public CursorPage<SecondhandChannelComplaint> page(long tenantId, LocalStatus status, Channel channel,
                                                      PublicId cursor, int limit, Instant overdueAt) {
        Condition scope = TENANT.eq(tenantId);
        if (status != null) scope = scope.and(STATUS.eq(status.name()));
        if (channel != null) scope = scope.and(CHANNEL.eq(channel.name()));
        if (overdueAt != null) scope = scope.and(STATUS.ne(LocalStatus.CLOSED.name())).and(DUE_AT.le(utc(overdueAt)));
        if (cursor != null) scope = scope.and(ID.lt(bytes(cursor)));
        var rows = dsl.select(COLUMNS).from(ENTRIES).where(scope).orderBy(ID.desc()).limit(limit + 1)
                .fetch(JooqSecondhandChannelComplaintRepository::map);
        boolean more = rows.size() > limit;
        var items = more ? rows.subList(0, limit) : rows;
        return new CursorPage<>(items, more ? items.getLast().id().value() : null, more);
    }

    private static Condition scope(long tenantId, PublicId id) {
        return TENANT.eq(tenantId).and(ID.eq(bytes(id)));
    }

    private static SecondhandChannelComplaint map(Record row) {
        byte[] orderId = row.get(ORDER);
        String externalStatus = row.get(CHANNEL_STATUS);
        PublicId assignee = id(row.get(ASSIGNEE));
        return new SecondhandChannelComplaint(id(row.get(ID)), row.get(TENANT),
                new ExternalKey(Channel.valueOf(row.get(CHANNEL)), row.get(MERCHANT), row.get(EXTERNAL)),
                LocalStatus.valueOf(row.get(STATUS)), orderId == null ? null : new LinkedOrder(id(orderId), row.get(ORDER_NO)),
                externalStatus == null ? null : new Observation(ChannelStatus.valueOf(externalStatus), row.get(SOURCE),
                        instant(row.get(VERIFIED_AT)), id(row.get(VERIFIED_BY))),
                assignee == null && row.get(DUE_AT) == null ? null : new Handling(assignee, instant(row.get(DUE_AT)),
                        instant(row.get(ESCALATED_AT)), id(row.get(ESCALATED_BY))), row.get(VERSION),
                id(row.get(CREATED_BY)), instant(row.get(CREATED_AT)), id(row.get(UPDATED_BY)), instant(row.get(UPDATED_AT)));
    }
}
