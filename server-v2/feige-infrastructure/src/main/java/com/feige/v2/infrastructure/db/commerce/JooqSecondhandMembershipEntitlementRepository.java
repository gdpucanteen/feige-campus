package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.bytes;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code secondhand_membership_entitlement} 的 jOOQ 仓储。
 *
 * <p>CAS 谓词是 {@code id + status + version}：支付回执激活与并发人工取消只有一方成功；
 * {@code uk_entitlement_payment} 把"一个支付单激活一份权益"钉在库层——渠道重复回调
 * 在 insert/unique 面就被吸收，不依赖应用层时序。
 */
public final class JooqSecondhandMembershipEntitlementRepository
        implements SecondhandMembershipEntitlementRepository {

    private static final Table<?> ENTITLEMENTS = table(name("secondhand_membership_entitlement"));

    private static final Field<byte[]> ID = field(name("secondhand_membership_entitlement", "id"), byte[].class);
    private static final Field<Long> TENANT_ID =
            field(name("secondhand_membership_entitlement", "tenant_id"), Long.class);
    private static final Field<byte[]> USER_ID =
            field(name("secondhand_membership_entitlement", "user_id"), byte[].class);
    private static final Field<String> PLAN_CODE =
            field(name("secondhand_membership_entitlement", "plan_code"), String.class);
    private static final Field<String> STATUS =
            field(name("secondhand_membership_entitlement", "status"), String.class);
    private static final Field<Long> PRICE_MINOR =
            field(name("secondhand_membership_entitlement", "price_minor"), Long.class);
    private static final Field<String> CURRENCY =
            field(name("secondhand_membership_entitlement", "currency"), String.class);
    private static final Field<Integer> BONUS_QUOTA =
            field(name("secondhand_membership_entitlement", "bonus_quota"), Integer.class);
    private static final Field<Integer> DURATION_DAYS =
            field(name("secondhand_membership_entitlement", "plan_duration_days"), Integer.class);
    private static final Field<java.time.LocalDateTime> STARTS_AT =
            field(name("secondhand_membership_entitlement", "starts_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> EXPIRES_AT =
            field(name("secondhand_membership_entitlement", "expires_at"), java.time.LocalDateTime.class);
    private static final Field<byte[]> PAYMENT_ORDER_ID =
            field(name("secondhand_membership_entitlement", "payment_order_id"), byte[].class);
    private static final Field<java.time.LocalDateTime> ACTIVATED_AT =
            field(name("secondhand_membership_entitlement", "activated_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> CREATED_AT =
            field(name("secondhand_membership_entitlement", "created_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> UPDATED_AT =
            field(name("secondhand_membership_entitlement", "updated_at"), java.time.LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("secondhand_membership_entitlement", "version"), Long.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, USER_ID, PLAN_CODE, STATUS, PRICE_MINOR, CURRENCY,
            BONUS_QUOTA, DURATION_DAYS, STARTS_AT, EXPIRES_AT, PAYMENT_ORDER_ID, ACTIVATED_AT, CREATED_AT,
            UPDATED_AT, VERSION};

    private final DSLContext dsl;

    public JooqSecondhandMembershipEntitlementRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean insert(Entitlement entitlement) {
        Objects.requireNonNull(entitlement, "entitlement");
        try {
            dsl.insertInto(ENTITLEMENTS)
                    .set(ID, UuidBytes.toBytes(entitlement.entitlementId().uuid()))
                    .set(TENANT_ID, entitlement.tenantId())
                    .set(USER_ID, UuidBytes.toBytes(entitlement.userId().uuid()))
                    .set(PLAN_CODE, entitlement.plan().planCode().name())
                    .set(STATUS, entitlement.state().name())
                    .set(PRICE_MINOR, entitlement.priceMinor())
                    .set(CURRENCY, entitlement.currency())
                    .set(BONUS_QUOTA, entitlement.bonusQuota())
                    .set(DURATION_DAYS, entitlement.plan().durationDays())
                    .set(STARTS_AT, utc(entitlement.startsAt()))
                    .set(EXPIRES_AT, utc(entitlement.expiresAt()))
                    .set(PAYMENT_ORDER_ID, bytes(entitlement.paymentOrderId()))
                    .set(ACTIVATED_AT, utc(entitlement.activatedAt()))
                    .set(CREATED_AT, utc(entitlement.createdAt()))
                    .set(UPDATED_AT, utc(entitlement.createdAt()))
                    .set(VERSION, entitlement.version())
                    .execute();
        } catch (RuntimeException ex) {
            // 支付单已被另一份权益占用 = 重复开通，按 false 由调用方转冲突
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
        return true;
    }

    @Override
    public boolean compareAndSet(Entitlement next, Entitlement.State expectedState, long expectedVersion) {
        Objects.requireNonNull(next, "next");
        int affected = dsl.update(ENTITLEMENTS)
                .set(STATUS, next.state().name())
                .set(STARTS_AT, utc(next.startsAt()))
                .set(EXPIRES_AT, utc(next.expiresAt()))
                .set(PAYMENT_ORDER_ID, bytes(next.paymentOrderId()))
                .set(ACTIVATED_AT, utc(next.activatedAt()))
                .set(UPDATED_AT, utc(java.util.Objects.requireNonNullElse(next.activatedAt(), Instant.now())))
                .set(VERSION, expectedVersion + 1)
                .where(ID.eq(UuidBytes.toBytes(next.entitlementId().uuid())))
                .and(STATUS.eq(expectedState.name()))
                .and(VERSION.eq(expectedVersion))
                .execute();
        return affected > 0;
    }

    @Override
    public Optional<Entitlement> findById(PublicId entitlementId) {
        Objects.requireNonNull(entitlementId, "entitlementId");
        return fetchOne(ID.eq(UuidBytes.toBytes(entitlementId.uuid())));
    }

    @Override
    public Optional<Entitlement> findByPaymentOrderId(long tenantId, PublicId paymentOrderId) {
        Objects.requireNonNull(paymentOrderId, "paymentOrderId");
        return fetchOne(TENANT_ID.eq(tenantId)
                .and(PAYMENT_ORDER_ID.eq(UuidBytes.toBytes(paymentOrderId.uuid()))));
    }

    @Override
    public Optional<Entitlement> findActive(long tenantId, PublicId userId, Instant now) {
        Objects.requireNonNull(userId, "userId");
        return dsl.select(COLUMNS)
                .from(ENTITLEMENTS)
                .where(TENANT_ID.eq(tenantId))
                .and(USER_ID.eq(UuidBytes.toBytes(userId.uuid())))
                .and(STATUS.eq(Entitlement.State.ACTIVE.name()))
                .and(EXPIRES_AT.gt(utc(now)))
                .orderBy(EXPIRES_AT.desc())
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<Entitlement> findPending(long tenantId, PublicId userId) {
        Objects.requireNonNull(userId, "userId");
        return dsl.select(COLUMNS)
                .from(ENTITLEMENTS)
                .where(TENANT_ID.eq(tenantId))
                .and(USER_ID.eq(UuidBytes.toBytes(userId.uuid())))
                .and(STATUS.eq(Entitlement.State.PENDING.name()))
                .orderBy(CREATED_AT.desc())
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    // ------------------------------------------------------------------ 内部

    private Optional<Entitlement> fetchOne(org.jooq.Condition condition) {
        return dsl.select(COLUMNS)
                .from(ENTITLEMENTS)
                .where(condition)
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    private Entitlement map(Record row) {
        PublicId entitlementId = CommerceValues.requireColumn(id(row.get(ID)), "id", "会员权益", null);
        return new Entitlement(
                entitlementId,
                CommerceValues.requireColumn(row.get(TENANT_ID), "tenant_id", "会员权益", entitlementId),
                CommerceValues.requireColumn(id(row.get(USER_ID)), "user_id", "会员权益", entitlementId),
                new Entitlement.Plan(
                        SecondhandGlobalSettings.PlanCode.parse(CommerceValues.requireColumn(row.get(PLAN_CODE),
                                "plan_code", "会员权益", entitlementId)),
                        CommerceValues.requireColumn(row.get(DURATION_DAYS), "plan_duration_days", "会员权益",
                                entitlementId)),
                Entitlement.State.valueOf(CommerceValues.requireColumn(row.get(STATUS), "status", "会员权益",
                        entitlementId)),
                CommerceValues.requireColumn(row.get(PRICE_MINOR), "price_minor", "会员权益", entitlementId),
                CommerceValues.requireColumn(row.get(CURRENCY), "currency", "会员权益", entitlementId),
                CommerceValues.requireColumn(row.get(BONUS_QUOTA), "bonus_quota", "会员权益", entitlementId),
                instantOrNull(row.get(STARTS_AT), "starts_at", entitlementId),
                instantOrNull(row.get(EXPIRES_AT), "expires_at", entitlementId),
                CommerceValues.id(row.get(PAYMENT_ORDER_ID)) == null ? null
                        : CommerceValues.id(row.get(PAYMENT_ORDER_ID)),
                instantOrNull(row.get(ACTIVATED_AT), "activated_at", entitlementId),
                CommerceValues.requireInstant(row.get(CREATED_AT), "created_at", "会员权益", entitlementId),
                CommerceValues.requireColumn(row.get(VERSION), "version", "会员权益", entitlementId));
    }

    private static Instant instantOrNull(java.time.LocalDateTime raw, String column, PublicId aggregateId) {
        return raw == null ? null : CommerceValues.requireInstant(raw, column, "会员权益", aggregateId);
    }
}
