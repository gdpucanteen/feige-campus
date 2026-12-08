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

import com.feige.v2.commerce.domain.policy.SecondhandOrderImageRetentionSettings;
import com.feige.v2.commerce.port.SecondhandOrderImageRetentionPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;

/** jOOQ persistence for versioned image retention, manual holds and due reference release. */
public final class JooqSecondhandOrderImageRetentionRepository implements SecondhandOrderImageRetentionPort {

    private static final Table<?> SETTINGS = table(name("secondhand_order_image_retention_settings"));
    private static final Table<?> SNAPSHOT = table(name("secondhand_order_listing_snapshot"));
    private static final Table<?> IMAGES = table(name("secondhand_order_listing_snapshot_image"));
    private static final Table<?> HOLD = table(name("secondhand_order_image_hold"));
    private static final Table<?> AUDIT = table(name("secondhand_order_image_hold_audit"));

    private static final Field<Long> TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> ORDER = field(name("order_id"), byte[].class);
    private static final Field<String> HOLD_TYPE = field(name("hold_type"), String.class);
    private static final Field<Integer> RETENTION_DAYS = field(name("retention_days"), Integer.class);
    private static final Field<Long> REVISION = field(name("revision"), Long.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);
    private static final Field<byte[]> UPDATED_BY = field(name("updated_by"), byte[].class);
    private static final Field<LocalDateTime> RELEASE_AFTER =
            field(name("secondhand_order_listing_snapshot", "image_release_after"), LocalDateTime.class);
    private static final Field<LocalDateTime> RELEASED_AT =
            field(name("secondhand_order_listing_snapshot", "images_released_at"), LocalDateTime.class);
    private static final Field<byte[]> SNAPSHOT_ORDER =
            field(name("secondhand_order_listing_snapshot", "order_id"), byte[].class);
    private static final Field<Long> SNAPSHOT_TENANT =
            field(name("secondhand_order_listing_snapshot", "tenant_id"), Long.class);
    private static final Field<LocalDateTime> HOLD_AT =
            field(name("secondhand_order_image_hold", "placed_at"), LocalDateTime.class);
    private static final Field<String> REASON = field(name("reason"), String.class);
    private static final Field<byte[]> PLACED_BY = field(name("placed_by"), byte[].class);
    private static final Field<byte[]> ACTOR_ID = field(name("actor_id"), byte[].class);
    private static final Field<String> ACTION = field(name("action"), String.class);
    private static final Field<String> OPERATION_KEY = field(name("operation_key"), String.class);
    private static final Field<String> REQUEST_HASH = field(name("request_hash"), String.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<byte[]> AUDIT_ID = field(name("id"), byte[].class);

    private final DSLContext dsl;

    public JooqSecondhandOrderImageRetentionRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<SettingsSnapshot> settings(long tenantId) {
        return dsl.select(RETENTION_DAYS, REVISION).from(SETTINGS).where(TENANT.eq(tenantId))
                .fetchOptional(row -> new SettingsSnapshot(
                        new SecondhandOrderImageRetentionSettings(row.value1()), row.value2()));
    }

    @Override
    public boolean saveSettings(long tenantId, SecondhandOrderImageRetentionSettings settings,
                                PublicId updatedBy, Instant at, long expectedRevision) {
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(updatedBy, "updatedBy");
        if (expectedRevision == 0) {
            try {
                return dsl.insertInto(SETTINGS)
                        .set(TENANT, tenantId).set(RETENTION_DAYS, settings.retentionDays()).set(REVISION, 1L)
                        .set(UPDATED_AT, utc(at)).set(UPDATED_BY, bytes(updatedBy)).execute() == 1;
            } catch (RuntimeException ex) {
                if (!CommerceValues.isDuplicateKey(ex)) throw ex;
                return false;
            }
        }
        return dsl.update(SETTINGS).set(RETENTION_DAYS, settings.retentionDays())
                .set(REVISION, expectedRevision + 1).set(UPDATED_AT, utc(at)).set(UPDATED_BY, bytes(updatedBy))
                .where(TENANT.eq(tenantId)).and(REVISION.eq(expectedRevision)).execute() == 1;
    }

    @Override
    public Optional<OrderSnapshot> order(long tenantId, PublicId orderId) {
        byte[] order = bytes(orderId);
        return dsl.select(RELEASE_AFTER, RELEASED_AT).from(SNAPSHOT)
                .where(SNAPSHOT_TENANT.eq(tenantId).and(SNAPSHOT_ORDER.eq(order)))
                .fetchOptional(row -> new OrderSnapshot(instant(row.value1()), instant(row.value2()),
                        activeHolds(tenantId, order)));
    }

    @Override
    public HoldResult applyHold(long tenantId, PublicId orderId, HoldType type, String reason,
                                PublicId actorId, String idempotencyKey, String requestHash, Instant at) {
        return changeHold(tenantId, orderId, type, "HOLD", reason, actorId, idempotencyKey, requestHash, at);
    }

    @Override
    public HoldResult releaseHold(long tenantId, PublicId orderId, HoldType type, String reason,
                                  PublicId actorId, String idempotencyKey, String requestHash, Instant at) {
        return changeHold(tenantId, orderId, type, "RELEASE", reason, actorId, idempotencyKey, requestHash, at);
    }

    private HoldResult changeHold(long tenantId, PublicId orderId, HoldType type, String action, String reason,
                                  PublicId actorId, String idempotencyKey, String requestHash, Instant at) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(actorId, "actorId");
        byte[] order = bytes(orderId);
        if (!lockOrder(dsl, tenantId, order)) throw ErrorCode.RESOURCE_NOT_FOUND.of("订单图片快照不存在");
        Record snapshot = dsl.select(RELEASED_AT).from(SNAPSHOT)
                .where(SNAPSHOT_TENANT.eq(tenantId).and(SNAPSHOT_ORDER.eq(order)))
                .forUpdate().fetchOne();
        if (snapshot == null) throw ErrorCode.RESOURCE_NOT_FOUND.of("订单图片快照不存在");
        HoldResult replay = replay(tenantId, actorId, idempotencyKey, requestHash);
        if (replay != null) return replay;
        if (snapshot.get(RELEASED_AT) != null) {
            throw ErrorCode.CONFLICT.of("订单图片引用已按保留期限释放，不能再新增保全");
        }
        byte[] actor = bytes(actorId);
        String kind = type.name();
        boolean active = dsl.fetchExists(dsl.selectOne().from(HOLD)
                .where(TENANT.eq(tenantId).and(ORDER.eq(order)).and(HOLD_TYPE.eq(kind))));
        if (action.equals("RELEASE") && !active) {
            throw ErrorCode.CONFLICT.of("该类型的订单图片保全当前未生效");
        }
        var audit = new HoldAudit(PublicId.random(), type, action, reason, actorId, at);
        try {
            insertAudit(tenantId, order, audit, idempotencyKey, requestHash);
        } catch (RuntimeException failure) {
            if (!CommerceValues.isDuplicateKey(failure)) throw failure;
            HoldResult racedReplay = replay(tenantId, actorId, idempotencyKey, requestHash);
            if (racedReplay != null) return racedReplay;
            throw failure;
        }
        if (action.equals("HOLD") && !active) {
            dsl.insertInto(HOLD).set(TENANT, tenantId).set(ORDER, order).set(HOLD_TYPE, kind)
                    .set(REASON, reason).set(PLACED_BY, actor).set(HOLD_AT, utc(at)).execute();
        } else if (action.equals("RELEASE") && active) {
            dsl.deleteFrom(HOLD).where(TENANT.eq(tenantId).and(ORDER.eq(order)).and(HOLD_TYPE.eq(kind))).execute();
        }
        return new HoldResult(action.equals("HOLD") ? !active : active, false, audit);
    }

    private HoldResult replay(long tenantId, PublicId actorId, String key, String hash) {
        String operationKey = operationKey(actorId, key);
        Record row = dsl.select(AUDIT_ID, HOLD_TYPE, ACTION, REASON, CREATED_AT, ACTOR_ID, REQUEST_HASH)
                    .from(AUDIT).where(TENANT.eq(tenantId).and(OPERATION_KEY.eq(operationKey))).fetchOne();
        if (row == null) return null;
        if (!Objects.equals(row.get(REQUEST_HASH), hash)) {
            throw ErrorCode.CONFLICT.of("Idempotency-Key 已用于不同的订单图片保全请求");
        }
        HoldAudit audit = new HoldAudit(id(row.get(AUDIT_ID)), row.get(HOLD_TYPE) == null ? null
                : HoldType.valueOf(row.get(HOLD_TYPE)),
                row.get(ACTION), row.get(REASON), id(row.get(ACTOR_ID)), instant(row.get(CREATED_AT)));
        return new HoldResult(false, true, audit);
    }

    private void insertAudit(long tenantId, byte[] orderId, HoldAudit audit, String key, String hash) {
        dsl.insertInto(AUDIT).set(AUDIT_ID, bytes(audit.id())).set(TENANT, tenantId)
                .set(ORDER, orderId).set(HOLD_TYPE, audit.type() == null ? null : audit.type().name())
                .set(ACTION, audit.action())
                .set(REASON, audit.reason()).set(ACTOR_ID, audit.actorId() == null ? null : bytes(audit.actorId()))
                .set(OPERATION_KEY, operationKey(audit.actorId(), key)).set(REQUEST_HASH, hash)
                .set(CREATED_AT, utc(audit.createdAt()))
                .execute();
    }

    @Override
    public List<HoldAudit> holdAudit(long tenantId, PublicId orderId) {
        return dsl.select(AUDIT_ID, HOLD_TYPE, ACTION, REASON, ACTOR_ID, CREATED_AT).from(AUDIT)
                .where(TENANT.eq(tenantId).and(ORDER.eq(bytes(orderId))))
                .orderBy(CREATED_AT.asc(), AUDIT_ID.asc())
                .fetch(row -> new HoldAudit(id(row.value1()), row.value2() == null ? null : HoldType.valueOf(row.value2()), row.value3(),
                        row.value4(), id(row.value5()), instant(row.value6())));
    }

    @Override
    public int releaseDueImageReferences(Instant now, int limit) {
        List<OrderKey> due = dsl.select(SNAPSHOT_TENANT, SNAPSHOT_ORDER).from(SNAPSHOT)
                .where(RELEASE_AFTER.isNotNull().and(RELEASE_AFTER.le(utc(now))).and(RELEASED_AT.isNull()))
                .andNotExists(dsl.selectOne().from(HOLD)
                        .where(TENANT.eq(SNAPSHOT_TENANT).and(ORDER.eq(SNAPSHOT_ORDER))))
                .orderBy(RELEASE_AFTER.asc(), SNAPSHOT_TENANT.asc(), SNAPSHOT_ORDER.asc())
                .limit(Math.max(1, Math.min(limit, 500)))
                .fetch(row -> new OrderKey(row.value1(), row.value2()));
        int released = 0;
        for (OrderKey candidate : due) {
            boolean changed = dsl.transactionResult(configuration -> {
                DSLContext tx = DSL.using(configuration);
                if (!lockOrder(tx, candidate.tenantId(), candidate.orderId())) return false;
                Record snapshot = tx.select(RELEASED_AT).from(SNAPSHOT)
                        .where(SNAPSHOT_TENANT.eq(candidate.tenantId()).and(SNAPSHOT_ORDER.eq(candidate.orderId())))
                        .forUpdate().fetchOne();
                if (snapshot == null || snapshot.get(RELEASED_AT) != null) return false;
                if (tx.fetchExists(tx.selectOne().from(HOLD).where(TENANT.eq(candidate.tenantId())
                        .and(ORDER.eq(candidate.orderId()))))) return false;
                int dueNow = tx.fetchCount(SNAPSHOT, SNAPSHOT_TENANT.eq(candidate.tenantId())
                        .and(SNAPSHOT_ORDER.eq(candidate.orderId())).and(RELEASE_AFTER.le(utc(now)))
                        .and(RELEASED_AT.isNull()));
                if (dueNow == 0) return false;
                tx.deleteFrom(IMAGES).where(TENANT.eq(candidate.tenantId()).and(ORDER.eq(candidate.orderId())))
                        .execute();
                boolean releaseRecorded = tx.update(SNAPSHOT).set(RELEASED_AT, utc(now))
                        .where(SNAPSHOT_TENANT.eq(candidate.tenantId()).and(SNAPSHOT_ORDER.eq(candidate.orderId())))
                        .and(RELEASED_AT.isNull()).execute() == 1;
                if (!releaseRecorded) return false;
                PublicId auditId = PublicId.random();
                tx.insertInto(AUDIT).set(AUDIT_ID, bytes(auditId)).set(TENANT, candidate.tenantId())
                        .set(ORDER, candidate.orderId()).set(HOLD_TYPE, (String) null).set(ACTION, "AUTO_RELEASE")
                        .set(REASON, "超过订单图片保留期限，自动释放订单图片引用")
                        .set(ACTOR_ID, (byte[]) null)
                        .set(OPERATION_KEY, "AUTO_RELEASE:" + id(candidate.orderId()).value())
                        .set(REQUEST_HASH, "0".repeat(64)).set(CREATED_AT, utc(now)).execute();
                return true;
            });
            if (changed) released++;
        }
        return released;
    }

    private static boolean lockOrder(DSLContext transaction, long tenantId, byte[] orderId) {
        // IM teardown locks the order before rechecking holds. The image paths must lock in the same order.
        var id = field(name("secondhand_order", "id"), byte[].class);
        return transaction.select(id).from(table(name("secondhand_order")))
                .where(field(name("secondhand_order", "tenant_id"), Long.class).eq(tenantId)).and(id.eq(orderId))
                .forUpdate().fetchOne(id) != null;
    }

    private List<SecondhandOrderImageRetentionPort.ActiveHold> activeHolds(long tenantId, byte[] orderId) {
        return dsl.select(HOLD_TYPE, REASON, PLACED_BY, HOLD_AT).from(HOLD)
                .where(TENANT.eq(tenantId).and(ORDER.eq(orderId))).orderBy(HOLD_TYPE.asc())
                .fetch(row -> new SecondhandOrderImageRetentionPort.ActiveHold(HoldType.valueOf(row.value1()),
                        row.value2(), id(row.value3()), instant(row.value4())));
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    private static byte[] bytes(PublicId id) {
        return UuidBytes.toBytes(id.uuid());
    }

    private static PublicId id(byte[] id) {
        return id == null ? null : PublicId.of(UuidBytes.fromBytes(id));
    }

    private static String operationKey(PublicId actorId, String idempotencyKey) {
        return actorId.value() + ":" + idempotencyKey;
    }

    private record OrderKey(long tenantId, byte[] orderId) { }
}
