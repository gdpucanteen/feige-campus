package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.max;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandOperationSettings;
import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository;
import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository.ConfigRow;
import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository.ConfigStatus;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code errand_fulfillment_config} 的 jOOQ 仓储（E08 配置版本链）。
 *
 * <p>租户谓词进每一条查询；写入与状态推进都带 {@code row_version} CAS——并发发布的最终裁决
 * 是 {@code (tenant_id, version)} 唯一索引，本层只保证"不改写别人刚改过的行"。
 * V98 起 SCHEDULED（待生效）行占用版本号、计入 max 与历史，到期切换由服务层编排。
 */
public final class JooqErrandFulfillmentConfigRepository implements ErrandFulfillmentConfigRepository {

    private static final Table<?> CONFIG = table(name("errand_fulfillment_config"));

    private static final Field<byte[]> ID = field(name("errand_fulfillment_config", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("errand_fulfillment_config", "tenant_id"), Long.class);
    private static final Field<Integer> VERSION =
            field(name("errand_fulfillment_config", "version"), Integer.class);
    private static final Field<String> STATUS = field(name("errand_fulfillment_config", "status"), String.class);
    private static final Field<String> PICKUP_REQ =
            field(name("errand_fulfillment_config", "pickup_evidence_req"), String.class);
    private static final Field<Integer> PICKUP_MIN =
            field(name("errand_fulfillment_config", "pickup_evidence_min"), Integer.class);
    private static final Field<Integer> PICKUP_MAX =
            field(name("errand_fulfillment_config", "pickup_evidence_max"), Integer.class);
    private static final Field<String> DELIVERY_REQ =
            field(name("errand_fulfillment_config", "delivery_evidence_req"), String.class);
    private static final Field<Integer> DELIVERY_MIN =
            field(name("errand_fulfillment_config", "delivery_evidence_min"), Integer.class);
    private static final Field<Integer> DELIVERY_MAX =
            field(name("errand_fulfillment_config", "delivery_evidence_max"), Integer.class);
    private static final Field<Integer> PHONE_MINUTES =
            field(name("errand_fulfillment_config", "phone_visible_minutes"), Integer.class);
    private static final Field<Integer> AUTO_HOURS =
            field(name("errand_fulfillment_config", "auto_complete_hours"), Integer.class);
    private static final Field<Integer> RECEIPT_MAX =
            field(name("errand_fulfillment_config", "receipt_code_max_attempts"), Integer.class);
    private static final Field<Integer> EVIDENCE_RETENTION =
            field(name("errand_fulfillment_config", "evidence_retention_days"), Integer.class);
    private static final Field<Integer> POST_SALE_DAYS =
            field(name("errand_fulfillment_config", "post_sale_window_days"), Integer.class);
    private static final Field<Boolean> RISK_EXEMPT =
            field(name("errand_fulfillment_config", "risk_exempt"), Boolean.class);
    private static final Field<Long> MIN_FEE =
            field(name("errand_fulfillment_config", "min_fee_minor"), Long.class);
    private static final Field<Long> MAX_FEE =
            field(name("errand_fulfillment_config", "max_fee_minor"), Long.class);
    private static final Field<Integer> QUOTE_BASE_FEE =
            field(name("errand_fulfillment_config", "quote_base_fee_minor"), Integer.class);
    private static final Field<Integer> QUOTE_PER_KM_FEE =
            field(name("errand_fulfillment_config", "quote_per_km_fee_minor"), Integer.class);
    private static final Field<Integer> URGE_COOLDOWN =
            field(name("errand_fulfillment_config", "urge_cooldown_minutes"), Integer.class);
    private static final Field<Integer> ACCEPT_WINDOW =
            field(name("errand_fulfillment_config", "accept_window_minutes"), Integer.class);
    private static final Field<Integer> PICKUP_WINDOW =
            field(name("errand_fulfillment_config", "pickup_window_minutes"), Integer.class);
    private static final Field<Integer> DELIVERY_WINDOW =
            field(name("errand_fulfillment_config", "delivery_window_minutes"), Integer.class);
    private static final Field<Integer> COMMISSION_BPS =
            field(name("errand_fulfillment_config", "platform_commission_bps"), Integer.class);
    private static final Field<Integer> RIDER_DEFAULT_BPS =
            field(name("errand_fulfillment_config", "rider_default_bps"), Integer.class);
    private static final Field<Boolean> RIDER_DEFAULT_ENABLED =
            field(name("errand_fulfillment_config", "rider_default_enabled"), Boolean.class);
    private static final Field<Integer> RIDER_DAILY_QUOTA =
            field(name("errand_fulfillment_config", "rider_daily_quota"), Integer.class);
    private static final Field<Integer> RIDER_MAX_DISTANCE =
            field(name("errand_fulfillment_config", "rider_max_distance_meters"), Integer.class);
    private static final Field<Integer> RECEIPT_LOCK =
            field(name("errand_fulfillment_config", "receipt_code_lock_minutes"), Integer.class);
    private static final Field<Integer> RECEIPT_COOLDOWN =
            field(name("errand_fulfillment_config", "receipt_regenerate_cooldown_seconds"), Integer.class);
    private static final Field<Integer> LOCATION_STALE =
            field(name("errand_fulfillment_config", "location_stale_minutes"), Integer.class);
    private static final Field<Integer> LOCATION_JUMP =
            field(name("errand_fulfillment_config", "location_jump_meters"), Integer.class);
    private static final Field<Integer> URGE_MAX =
            field(name("errand_fulfillment_config", "urge_max_per_order"), Integer.class);
    private static final Field<Long> ITEM_VALUE_CEILING =
            field(name("errand_fulfillment_config", "item_value_ceiling_minor"), Long.class);
    private static final Field<LocalDateTime> EFFECTIVE_AT =
            field(name("errand_fulfillment_config", "effective_at"), LocalDateTime.class);
    private static final Field<String> CHANGE_REASON =
            field(name("errand_fulfillment_config", "change_reason"), String.class);
    private static final Field<byte[]> CREATED_BY =
            field(name("errand_fulfillment_config", "created_by"), byte[].class);
    private static final Field<byte[]> APPROVED_BY =
            field(name("errand_fulfillment_config", "approved_by"), byte[].class);
    private static final Field<String> CHECKSUM = field(name("errand_fulfillment_config", "checksum"), String.class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("errand_fulfillment_config", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> PUBLISHED_AT =
            field(name("errand_fulfillment_config", "published_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT =
            field(name("errand_fulfillment_config", "updated_at"), LocalDateTime.class);
    private static final Field<Long> ROW_VERSION =
            field(name("errand_fulfillment_config", "row_version"), Long.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, VERSION, STATUS, PICKUP_REQ, PICKUP_MIN, PICKUP_MAX,
            DELIVERY_REQ, DELIVERY_MIN, DELIVERY_MAX, PHONE_MINUTES, AUTO_HOURS, RECEIPT_MAX, EVIDENCE_RETENTION,
            POST_SALE_DAYS, RISK_EXEMPT, MIN_FEE, MAX_FEE, QUOTE_BASE_FEE, QUOTE_PER_KM_FEE, URGE_COOLDOWN,
            ACCEPT_WINDOW, PICKUP_WINDOW, DELIVERY_WINDOW, COMMISSION_BPS, RIDER_DEFAULT_BPS, RIDER_DEFAULT_ENABLED,
            RIDER_DAILY_QUOTA, RIDER_MAX_DISTANCE, RECEIPT_LOCK, RECEIPT_COOLDOWN, LOCATION_STALE, LOCATION_JUMP,
            URGE_MAX, ITEM_VALUE_CEILING, EFFECTIVE_AT,
            CHANGE_REASON, CREATED_BY, APPROVED_BY, CHECKSUM, CREATED_AT, PUBLISHED_AT, UPDATED_AT, ROW_VERSION};

    private final DSLContext dsl;

    public JooqErrandFulfillmentConfigRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean insert(ConfigRow row) {
        Objects.requireNonNull(row, "row");
        return dsl.insertInto(CONFIG)
                .set(ID, UuidBytes.toBytes(row.id().uuid()))
                .set(TENANT_ID, row.tenantId())
                .set(VERSION, row.version())
                .set(STATUS, row.status().name())
                .set(PICKUP_REQ, row.pickupEvidenceReq())
                .set(PICKUP_MIN, row.pickupEvidenceMin())
                .set(PICKUP_MAX, row.pickupEvidenceMax())
                .set(DELIVERY_REQ, row.deliveryEvidenceReq())
                .set(DELIVERY_MIN, row.deliveryEvidenceMin())
                .set(DELIVERY_MAX, row.deliveryEvidenceMax())
                .set(PHONE_MINUTES, row.phoneVisibleMinutes())
                .set(AUTO_HOURS, row.autoCompleteHours())
                .set(RECEIPT_MAX, row.receiptCodeMaxAttempts())
                .set(EVIDENCE_RETENTION, row.evidenceRetentionDays())
                .set(POST_SALE_DAYS, row.postSaleWindowDays())
                .set(RISK_EXEMPT, row.riskExempt())
                .set(MIN_FEE, row.minFeeMinor())
                .set(MAX_FEE, row.maxFeeMinor())
                .set(QUOTE_BASE_FEE, row.quoteBaseFeeMinor())
                .set(QUOTE_PER_KM_FEE, row.quotePerKmFeeMinor())
                .set(URGE_COOLDOWN, row.urgeCooldownMinutes())
                .set(ACCEPT_WINDOW, row.operations().acceptWindowMinutes())
                .set(PICKUP_WINDOW, row.operations().pickupWindowMinutes())
                .set(DELIVERY_WINDOW, row.operations().deliveryWindowMinutes())
                .set(COMMISSION_BPS, row.operations().platformCommissionBps())
                .set(RIDER_DEFAULT_BPS, row.operations().riderDefaultBps())
                .set(RIDER_DEFAULT_ENABLED, row.operations().riderDefaultEnabled())
                .set(RIDER_DAILY_QUOTA, row.operations().riderDailyQuota())
                .set(RIDER_MAX_DISTANCE, row.operations().riderMaxDistanceMeters())
                .set(RECEIPT_LOCK, row.operations().receiptCodeLockMinutes())
                .set(RECEIPT_COOLDOWN, row.operations().receiptRegenerateCooldownSeconds())
                .set(LOCATION_STALE, row.operations().locationStaleMinutes())
                .set(LOCATION_JUMP, row.operations().locationJumpMeters())
                .set(URGE_MAX, row.operations().urgeMaxPerOrder())
                .set(ITEM_VALUE_CEILING, row.operations().itemValueCeilingMinor())
                .set(EFFECTIVE_AT, utc(row.effectiveAt()))
                .set(CHANGE_REASON, row.changeReason())
                .set(CREATED_BY, UuidBytes.toBytes(row.createdBy().uuid()))
                .set(APPROVED_BY, row.approvedBy() == null ? null : UuidBytes.toBytes(row.approvedBy().uuid()))
                .set(CHECKSUM, row.checksum())
                .set(CREATED_AT, utc(row.createdAt()))
                .set(PUBLISHED_AT, utc(row.publishedAt()))
                .set(UPDATED_AT, utc(row.publishedAt() == null ? row.createdAt() : row.publishedAt()))
                .set(ROW_VERSION, row.rowVersion())
                .execute() > 0;
    }

    @Override
    public boolean compareAndSet(ConfigRow next, long expectRowVersion) {
        Objects.requireNonNull(next, "next");
        return dsl.update(CONFIG)
                .set(VERSION, next.version())
                .set(STATUS, next.status().name())
                // effective_at 必须随 CAS 落库：publish 把 DRAFT 行推进为 SCHEDULED 时，
                // 生效时刻只在这条 UPDATE 里写——漏写会让待生效行以 NULL 落库，
                // 行级不变量（SCHEDULED 必须携带生效时刻）随后把整块看板读成 400。
                .set(EFFECTIVE_AT, utc(next.effectiveAt()))
                .set(CHANGE_REASON, next.changeReason())
                .set(APPROVED_BY, next.approvedBy() == null ? null : UuidBytes.toBytes(next.approvedBy().uuid()))
                .set(PUBLISHED_AT, utc(next.publishedAt()))
                .set(UPDATED_AT, utc(next.publishedAt() == null ? next.createdAt() : next.publishedAt()))
                .set(ROW_VERSION, expectRowVersion + 1)
                .where(ID.eq(UuidBytes.toBytes(next.id().uuid())))
                .and(TENANT_ID.eq(next.tenantId()))
                .and(ROW_VERSION.eq(expectRowVersion))
                .execute() > 0;
    }

    @Override
    public Optional<ConfigRow> find(long tenantId, PublicId configId) {
        return fetchOne(TENANT_ID.eq(tenantId).and(ID.eq(UuidBytes.toBytes(configId.uuid()))));
    }

    @Override
    public Optional<ConfigRow> findPublished(long tenantId) {
        return fetchOne(TENANT_ID.eq(tenantId).and(STATUS.eq(ConfigStatus.PUBLISHED.name())));
    }

    @Override
    public List<ConfigRow> findByStatus(long tenantId, ConfigStatus status) {
        return dsl.select(COLUMNS)
                .from(CONFIG)
                .where(TENANT_ID.eq(tenantId).and(STATUS.eq(status.name())))
                .orderBy(CREATED_AT.desc())
                .limit(50)
                .fetch(this::map);
    }

    @Override
    public List<ConfigRow> findDueScheduled(java.time.Instant now) {
        return dsl.select(COLUMNS)
                .from(CONFIG)
                .where(STATUS.eq(ConfigStatus.SCHEDULED.name()))
                .and(field(name("errand_fulfillment_config", "effective_at"), LocalDateTime.class)
                        .le(utc(now)))
                .orderBy(field(name("errand_fulfillment_config", "effective_at"), LocalDateTime.class).asc())
                .limit(100)
                .fetch(this::map);
    }

    @Override
    public List<ConfigRow> history(long tenantId, int limit) {
        return dsl.select(COLUMNS)
                .from(CONFIG)
                .where(TENANT_ID.eq(tenantId).and(STATUS.in(ConfigStatus.PUBLISHED.name(),
                        ConfigStatus.SUPERSEDED.name(), ConfigStatus.SCHEDULED.name())))
                .orderBy(VERSION.desc())
                .limit(limit)
                .fetch(this::map);
    }

    @Override
    public int maxPublishedVersion(long tenantId) {
        Integer max = dsl.select(max(field(name("errand_fulfillment_config", "version"), Integer.class)))
                .from(CONFIG)
                .where(TENANT_ID.eq(tenantId))
                .and(STATUS.in(ConfigStatus.PUBLISHED.name(), ConfigStatus.SUPERSEDED.name(),
                        ConfigStatus.SCHEDULED.name()))
                .fetchOne(0, Integer.class);
        return max == null ? 0 : max;
    }

    // ------------------------------------------------------------------ 内部

    private Optional<ConfigRow> fetchOne(Condition condition) {
        return dsl.select(COLUMNS)
                .from(CONFIG)
                .where(condition)
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    private ConfigRow map(Record row) {
        PublicId configId = requireColumn(id(row.get(ID)), "id", "履约配置", null);
        return new ConfigRow(
                configId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "履约配置", configId),
                requireColumn(row.get(VERSION), "version", "履约配置", configId),
                ConfigStatus.valueOf(requireColumn(row.get(STATUS), "status", "履约配置", configId)),
                requireColumn(row.get(PICKUP_REQ), "pickup_evidence_req", "履约配置", configId),
                requireColumn(row.get(PICKUP_MIN), "pickup_evidence_min", "履约配置", configId),
                requireColumn(row.get(PICKUP_MAX), "pickup_evidence_max", "履约配置", configId),
                requireColumn(row.get(DELIVERY_REQ), "delivery_evidence_req", "履约配置", configId),
                requireColumn(row.get(DELIVERY_MIN), "delivery_evidence_min", "履约配置", configId),
                requireColumn(row.get(DELIVERY_MAX), "delivery_evidence_max", "履约配置", configId),
                requireColumn(row.get(PHONE_MINUTES), "phone_visible_minutes", "履约配置", configId),
                requireColumn(row.get(AUTO_HOURS), "auto_complete_hours", "履约配置", configId),
                requireColumn(row.get(RECEIPT_MAX), "receipt_code_max_attempts", "履约配置", configId),
                requireColumn(row.get(EVIDENCE_RETENTION), "evidence_retention_days", "履约配置", configId),
                requireColumn(row.get(POST_SALE_DAYS), "post_sale_window_days", "履约配置", configId),
                Boolean.TRUE.equals(row.get(RISK_EXEMPT)),
                requireColumn(row.get(MIN_FEE), "min_fee_minor", "履约配置", configId),
                requireColumn(row.get(MAX_FEE), "max_fee_minor", "履约配置", configId),
                instant(row.get(EFFECTIVE_AT)),
                requireColumn(row.get(QUOTE_BASE_FEE), "quote_base_fee_minor", "履约配置", configId),
                requireColumn(row.get(QUOTE_PER_KM_FEE), "quote_per_km_fee_minor", "履约配置", configId),
                requireColumn(row.get(URGE_COOLDOWN), "urge_cooldown_minutes", "履约配置", configId),
                new ErrandOperationSettings(
                        requireColumn(row.get(ACCEPT_WINDOW), "accept_window_minutes", "履约配置", configId),
                        requireColumn(row.get(PICKUP_WINDOW), "pickup_window_minutes", "履约配置", configId),
                        requireColumn(row.get(DELIVERY_WINDOW), "delivery_window_minutes", "履约配置", configId),
                        requireColumn(row.get(COMMISSION_BPS), "platform_commission_bps", "履约配置", configId),
                        requireColumn(row.get(RIDER_DEFAULT_BPS), "rider_default_bps", "履约配置", configId),
                        Boolean.TRUE.equals(row.get(RIDER_DEFAULT_ENABLED)),
                        requireColumn(row.get(RIDER_DAILY_QUOTA), "rider_daily_quota", "履约配置", configId),
                        requireColumn(row.get(RIDER_MAX_DISTANCE), "rider_max_distance_meters", "履约配置", configId),
                        requireColumn(row.get(RECEIPT_LOCK), "receipt_code_lock_minutes", "履约配置", configId),
                        requireColumn(row.get(RECEIPT_COOLDOWN), "receipt_regenerate_cooldown_seconds", "履约配置",
                                configId),
                        requireColumn(row.get(LOCATION_STALE), "location_stale_minutes", "履约配置", configId),
                        requireColumn(row.get(LOCATION_JUMP), "location_jump_meters", "履约配置", configId),
                        requireColumn(row.get(URGE_MAX), "urge_max_per_order", "履约配置", configId),
                        requireColumn(row.get(ITEM_VALUE_CEILING), "item_value_ceiling_minor", "履约配置", configId)),
                row.get(CHANGE_REASON),
                requireColumn(id(row.get(CREATED_BY)), "created_by", "履约配置", configId),
                id(row.get(APPROVED_BY)),
                row.get(CHECKSUM),
                requireInstant(row.get(CREATED_AT), "created_at", "履约配置", configId),
                instant(row.get(PUBLISHED_AT)),
                requireColumn(row.get(ROW_VERSION), "row_version", "履约配置", configId));
    }
}
