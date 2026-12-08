package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.pageOf;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.truncate;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandLocationStatus;
import com.feige.v2.commerce.domain.errand.ErrandLocationTrack;
import com.feige.v2.commerce.domain.errand.ErrandLocationTrack.Point;
import com.feige.v2.commerce.port.ErrandLocationRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code errand_location_track} 的 jOOQ 仓储：一个订单一条轨迹（PK order_id），写入全走 version CAS。
 *
 * <p>坐标列可空是语义而不是缺陷：保留期匿名化后坐标为 NULL、状态事实保留——读路径必须容忍
 * {@code first/last_*} 全 NULL 的行。到期/过期两类扫描是跨租户清理任务入口（同
 * {@code findPaidUnacceptedBefore} 的超时扫描口径），不带租户谓词；其余读写一律租户隔离。
 */
public final class JooqErrandLocationRepository implements ErrandLocationRepository {

    private static final Table<?> TRACK = table(name("errand_location_track"));

    private static final Field<byte[]> ORDER_ID = field(name("errand_location_track", "order_id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("errand_location_track", "tenant_id"), Long.class);
    private static final Field<byte[]> RIDER_ID = field(name("errand_location_track", "rider_id"), byte[].class);
    private static final Field<Integer> CONSENT_VERSION =
            field(name("errand_location_track", "consent_version"), Integer.class);
    private static final Field<String> CONSENT_TEXT =
            field(name("errand_location_track", "consent_text_version"), String.class);
    // DATETIME(6) stores UTC wall time. Bind and fetch its text to avoid JDBC applying the JVM time zone.
    private static final org.jooq.DataType<LocalDateTime> UTC_DATETIME =
            org.jooq.impl.SQLDataType.VARCHAR.asConvertedDataType(LocalDateTime.class,
                    value -> value == null ? null : LocalDateTime.parse(value.replace(' ', 'T')),
                    value -> value == null ? null : value.toString().replace('T', ' '));

    private static final Field<LocalDateTime> CONSENTED_AT =
            field(name("errand_location_track", "consented_at"), UTC_DATETIME);
    private static final Field<java.math.BigDecimal> FIRST_LAT =
            field(name("errand_location_track", "first_lat"), java.math.BigDecimal.class);
    private static final Field<java.math.BigDecimal> FIRST_LNG =
            field(name("errand_location_track", "first_lng"), java.math.BigDecimal.class);
    private static final Field<Integer> FIRST_ACCURACY =
            field(name("errand_location_track", "first_accuracy_m"), Integer.class);
    private static final Field<LocalDateTime> FIRST_CAPTURED_AT =
            field(name("errand_location_track", "first_captured_at"), UTC_DATETIME);
    private static final Field<java.math.BigDecimal> LAST_LAT =
            field(name("errand_location_track", "last_lat"), java.math.BigDecimal.class);
    private static final Field<java.math.BigDecimal> LAST_LNG =
            field(name("errand_location_track", "last_lng"), java.math.BigDecimal.class);
    private static final Field<Integer> LAST_ACCURACY =
            field(name("errand_location_track", "last_accuracy_m"), Integer.class);
    private static final Field<LocalDateTime> LAST_CAPTURED_AT =
            field(name("errand_location_track", "last_captured_at"), UTC_DATETIME);
    private static final Field<String> STATUS = field(name("errand_location_track", "status"), String.class);
    private static final Field<String> ANOMALY_REASON =
            field(name("errand_location_track", "anomaly_reason"), String.class);
    private static final Field<LocalDateTime> LAST_REPORT_AT =
            field(name("errand_location_track", "last_report_at"), UTC_DATETIME);
    private static final Field<LocalDateTime> RETENTION_EXPIRES_AT =
            field(name("errand_location_track", "retention_expires_at"), UTC_DATETIME);
    private static final Field<Long> VERSION = field(name("errand_location_track", "version"), Long.class);
    private static final Field<LocalDateTime> UPDATED_AT =
            field(name("errand_location_track", "updated_at"), UTC_DATETIME);

    private static final Field<?>[] COLUMNS = {ORDER_ID, TENANT_ID, RIDER_ID, CONSENT_VERSION, CONSENT_TEXT,
            CONSENTED_AT, FIRST_LAT, FIRST_LNG, FIRST_ACCURACY, FIRST_CAPTURED_AT,
            LAST_LAT, LAST_LNG, LAST_ACCURACY, LAST_CAPTURED_AT,
            STATUS, ANOMALY_REASON, LAST_REPORT_AT, RETENTION_EXPIRES_AT, VERSION, UPDATED_AT};

    private final DSLContext dsl;
    private final TimeProvider time;

    /** {@code time} 只服务 {@code updated_at}（库行的行级时间戳），业务事实全部取自轨迹自身。 */
    public JooqErrandLocationRepository(DSLContext dsl, TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.time = Objects.requireNonNull(time, "time");
    }

    @Override
    public boolean insert(ErrandLocationTrack track) {
        Objects.requireNonNull(track, "track");
        try {
            dsl.insertInto(TRACK)
                    .set(ORDER_ID, UuidBytes.toBytes(track.orderId().uuid()))
                    .set(TENANT_ID, track.tenantId())
                    .set(RIDER_ID, UuidBytes.toBytes(track.riderId().uuid()))
                    .set(CONSENT_VERSION, track.consentVersion())
                    .set(CONSENT_TEXT, track.consentTextVersion())
                    .set(CONSENTED_AT, utc(track.consentedAt()))
                    .set(FIRST_LAT, decimal(point(track).map(Point::latitude)))
                    .set(FIRST_LNG, decimal(point(track).map(Point::longitude)))
                    .set(FIRST_ACCURACY, point(track).map(Point::accuracyMeters).orElse(null))
                    .set(FIRST_CAPTURED_AT, utc(point(track).map(Point::capturedAt).orElse(null)))
                    .set(LAST_LAT, decimal(latest(track).map(Point::latitude)))
                    .set(LAST_LNG, decimal(latest(track).map(Point::longitude)))
                    .set(LAST_ACCURACY, latest(track).map(Point::accuracyMeters).orElse(null))
                    .set(LAST_CAPTURED_AT, utc(latest(track).map(Point::capturedAt).orElse(null)))
                    .set(STATUS, track.status().name())
                    .set(ANOMALY_REASON, truncate(track.anomalyReason(), 64))
                    .set(LAST_REPORT_AT, utc(track.lastReportAt()))
                    .set(RETENTION_EXPIRES_AT, utc(track.retentionExpiresAt()))
                    .set(VERSION, track.version())
                    .set(UPDATED_AT, utc(track.lastReportAt()))
                    .execute();
        } catch (RuntimeException ex) {
            // 重复接单重放的 insert 冲突按 1062 → false（应用层先查后写，这里是并发兜底）。
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
        return true;
    }

    /** CAS：末点/状态随 version 推进；0 行受影响即并发上报冲突，调用方重读后重放。 */
    @Override
    public boolean compareAndSet(ErrandLocationTrack next, long expectVersion) {
        Objects.requireNonNull(next, "next");
        requireNextVersion(next.version(), expectVersion + 1, "定位轨迹", next.orderId());
        int affected = dsl.update(TRACK)
                .set(FIRST_LAT, decimal(firstOf(next).map(Point::latitude)))
                .set(FIRST_LNG, decimal(firstOf(next).map(Point::longitude)))
                .set(FIRST_ACCURACY, firstOf(next).map(Point::accuracyMeters).orElse(null))
                .set(FIRST_CAPTURED_AT, utc(firstOf(next).map(Point::capturedAt).orElse(null)))
                .set(LAST_LAT, decimal(latest(next).map(Point::latitude)))
                .set(LAST_LNG, decimal(latest(next).map(Point::longitude)))
                .set(LAST_ACCURACY, latest(next).map(Point::accuracyMeters).orElse(null))
                .set(LAST_CAPTURED_AT, utc(latest(next).map(Point::capturedAt).orElse(null)))
                .set(STATUS, next.status().name())
                .set(ANOMALY_REASON, truncate(next.anomalyReason(), 64))
                .set(LAST_REPORT_AT, utc(next.lastReportAt()))
                .set(VERSION, expectVersion + 1)
                .set(UPDATED_AT, utc(time.now()))
                .where(ORDER_ID.eq(UuidBytes.toBytes(next.orderId().uuid())))
                .and(TENANT_ID.eq(next.tenantId()))
                .and(VERSION.eq(expectVersion))
                .execute();
        return affected > 0;
    }

    /**
     * 中转交接：CAS 同时切换骑手、独立同意和新轨迹首点，旧骑手的首末点不会被伪装成承接骑手数据。
     */
    @Override
    public boolean transferRider(ErrandLocationTrack next, long expectVersion) {
        Objects.requireNonNull(next, "next");
        requireNextVersion(next.version(), expectVersion + 1, "定位轨迹", next.orderId());
        int affected = dsl.update(TRACK)
                .set(RIDER_ID, UuidBytes.toBytes(next.riderId().uuid()))
                .set(CONSENT_VERSION, next.consentVersion())
                .set(CONSENT_TEXT, next.consentTextVersion())
                .set(CONSENTED_AT, utc(next.consentedAt()))
                .set(FIRST_LAT, decimal(firstOf(next).map(Point::latitude)))
                .set(FIRST_LNG, decimal(firstOf(next).map(Point::longitude)))
                .set(FIRST_ACCURACY, firstOf(next).map(Point::accuracyMeters).orElse(null))
                .set(FIRST_CAPTURED_AT, utc(firstOf(next).map(Point::capturedAt).orElse(null)))
                .set(LAST_LAT, decimal(latest(next).map(Point::latitude)))
                .set(LAST_LNG, decimal(latest(next).map(Point::longitude)))
                .set(LAST_ACCURACY, latest(next).map(Point::accuracyMeters).orElse(null))
                .set(LAST_CAPTURED_AT, utc(latest(next).map(Point::capturedAt).orElse(null)))
                .set(STATUS, next.status().name())
                .set(ANOMALY_REASON, truncate(next.anomalyReason(), 64))
                .set(LAST_REPORT_AT, utc(next.lastReportAt()))
                .set(VERSION, expectVersion + 1)
                .set(UPDATED_AT, utc(time.now()))
                .where(ORDER_ID.eq(UuidBytes.toBytes(next.orderId().uuid())))
                .and(TENANT_ID.eq(next.tenantId()))
                .and(VERSION.eq(expectVersion))
                .execute();
        return affected > 0;
    }

    @Override
    public Optional<ErrandLocationTrack> find(long tenantId, PublicId orderId) {
        Objects.requireNonNull(orderId, "orderId");
        return dsl.select(COLUMNS)
                .from(TRACK)
                .where(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    /** 保留到期扫描：仍持有坐标（first_lat IS NOT NULL）且到期时间早于阈值；跨租户清理任务入口。 */
    @Override
    public CursorPage<ErrandLocationTrack> findExpiredBefore(Instant threshold, String cursor, int limit) {
        return scan(FIRST_LAT.isNotNull().and(RETENTION_EXPIRES_AT.le(utc(threshold))), cursor, limit);
    }

    /** 过期检测扫描：ACTIVE 且末点时间早于阈值（骑手失联）；跨租户超时任务入口。 */
    @Override
    public CursorPage<ErrandLocationTrack> findStaleBefore(Instant lastReportBefore, String cursor, int limit) {
        return scan(STATUS.eq(ErrandLocationStatus.ACTIVE.name())
                .and(LAST_REPORT_AT.isNotNull())
                .and(LAST_REPORT_AT.le(utc(lastReportBefore))), cursor, limit);
    }

    /** 匿名化：只清坐标列（first/last 全 NULL），状态与同意事实保留；CAS 防止覆盖并发推进。 */
    @Override
    public boolean eraseCoordinates(long tenantId, PublicId orderId, long expectVersion) {
        Objects.requireNonNull(orderId, "orderId");
        int affected = dsl.update(TRACK)
                .set(FIRST_LAT, (java.math.BigDecimal) null)
                .set(FIRST_LNG, (java.math.BigDecimal) null)
                .set(FIRST_ACCURACY, (Integer) null)
                .set(FIRST_CAPTURED_AT, (LocalDateTime) null)
                .set(LAST_LAT, (java.math.BigDecimal) null)
                .set(LAST_LNG, (java.math.BigDecimal) null)
                .set(LAST_ACCURACY, (Integer) null)
                .set(LAST_CAPTURED_AT, (LocalDateTime) null)
                .set(VERSION, expectVersion + 1)
                .set(UPDATED_AT, utc(time.now()))
                .where(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(VERSION.eq(expectVersion))
                .execute();
        return affected > 0;
    }

    // ---------------------------------------------------------------- 内部

    /**
     * 整行删除（骑手放弃接单，P2-31）：不清坐标而是删行——{@code persistConsent} 以"行存在"
     * 判定同意已登记，留着行会让下一位骑手的同意与首点被短路跳过，轨迹挂在已离开的骑手名下。
     */
    @Override
    public boolean deleteByOrder(long tenantId, PublicId orderId) {
        Objects.requireNonNull(orderId, "orderId");
        return dsl.deleteFrom(TRACK)
                .where(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .execute() > 0;
    }

    private CursorPage<ErrandLocationTrack> scan(Condition predicate, String cursor, int limit) {
        Condition condition = cursor == null || cursor.isBlank()
                ? predicate
                : predicate.and(ORDER_ID.gt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        List<ErrandLocationTrack> fetched = dsl.select(COLUMNS)
                .from(TRACK)
                .where(condition)
                .orderBy(ORDER_ID)
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, track -> track.orderId().value());
    }

    private ErrandLocationTrack map(Record row) {
        PublicId trackOrderId = requireColumn(id(row.get(ORDER_ID)), "order_id", "定位轨迹", null);
        Point first = point(row, FIRST_LAT, FIRST_LNG, FIRST_ACCURACY, FIRST_CAPTURED_AT);
        Point last = point(row, LAST_LAT, LAST_LNG, LAST_ACCURACY, LAST_CAPTURED_AT);
        return new ErrandLocationTrack(
                trackOrderId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "定位轨迹", trackOrderId),
                requireColumn(id(row.get(RIDER_ID)), "rider_id", "定位轨迹", trackOrderId),
                requireColumn(row.get(CONSENT_VERSION), "consent_version", "定位轨迹", trackOrderId),
                requireColumn(row.get(CONSENT_TEXT), "consent_text_version", "定位轨迹", trackOrderId),
                requireInstant(row.get(CONSENTED_AT), "consented_at", "定位轨迹", trackOrderId),
                first,
                last,
                ErrandLocationStatus.valueOf(requireColumn(row.get(STATUS), "status", "定位轨迹", trackOrderId)),
                row.get(ANOMALY_REASON),
                requireInstant(row.get(LAST_REPORT_AT), "last_report_at", "定位轨迹", trackOrderId),
                requireInstant(row.get(RETENTION_EXPIRES_AT), "retention_expires_at", "定位轨迹", trackOrderId),
                requireColumn(row.get(VERSION), "version", "定位轨迹", trackOrderId));
    }

    /** 坐标四列 → 点：lat 为 NULL 表示坐标已匿名化，四列必须同时为 NULL（部分 NULL 是数据故障）。 */
    private static Point point(Record row, Field<java.math.BigDecimal> lat, Field<java.math.BigDecimal> lng,
                               Field<Integer> accuracy, Field<LocalDateTime> capturedAt) {
        java.math.BigDecimal latitude = row.get(lat);
        if (latitude == null) {
            return null;
        }
        return new Point(latitude.doubleValue(),
                requireColumn(row.get(lng), lng.getName(), "定位轨迹", null).doubleValue(),
                requireColumn(row.get(accuracy), accuracy.getName(), "定位轨迹", null),
                requireInstant(row.get(capturedAt), capturedAt.getName(), "定位轨迹", null));
    }

    private static java.util.Optional<Point> point(ErrandLocationTrack track) {
        return java.util.Optional.ofNullable(track.firstPoint());
    }

    private static java.util.Optional<Point> latest(ErrandLocationTrack track) {
        return java.util.Optional.ofNullable(track.lastPoint());
    }

    private static java.util.Optional<Point> firstOf(ErrandLocationTrack track) {
        return java.util.Optional.ofNullable(track.firstPoint());
    }

    /** DECIMAL(9,6) 列写入：6 位小数约 0.11m 精度，超出部分截断不抛（采集精度本就到不了）。 */
    private static java.math.BigDecimal decimal(java.util.Optional<Double> value) {
        return value.map(v -> java.math.BigDecimal.valueOf(v).setScale(6, java.math.RoundingMode.HALF_UP))
                .orElse(null);
    }
}
