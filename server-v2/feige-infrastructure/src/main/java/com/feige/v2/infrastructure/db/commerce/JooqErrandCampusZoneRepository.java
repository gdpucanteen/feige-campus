package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.pageOf;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.port.ErrandCampusZoneRepository;
import com.feige.v2.commerce.port.ErrandCampusZoneRepository.ZoneRow;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code errand_campus_zone} 的 jOOQ 仓储（6.1 校园服务区域）。
 *
 * <p>租户谓词进每一条查询；同校同区的唯一裁决是 {@code uk_zone}——insert 冲突按 1062 → false，
 * 语义由服务层翻译成 CONFLICT；配置改动带 {@code row_version} CAS。列表按 {@code (campus_id, id)}
 * 升序 keyset，游标由本页最后一条还原为 {@code <campusId>|<id>}。
 */
public final class JooqErrandCampusZoneRepository implements ErrandCampusZoneRepository {

    private static final Table<?> ZONES = table(name("errand_campus_zone"));

    private static final Field<byte[]> ID = field(name("errand_campus_zone", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("errand_campus_zone", "tenant_id"), Long.class);
    private static final Field<byte[]> CAMPUS_ID = field(name("errand_campus_zone", "campus_id"), byte[].class);
    private static final Field<String> NAME = field(name("errand_campus_zone", "name"), String.class);
    private static final Field<Integer> OPEN_MINUTE = field(name("errand_campus_zone", "open_minute"),
            Integer.class);
    private static final Field<Integer> CLOSE_MINUTE = field(name("errand_campus_zone", "close_minute"),
            Integer.class);
    private static final Field<Boolean> SERVICEABLE = field(name("errand_campus_zone", "serviceable"),
            Boolean.class);
    private static final Field<byte[]> CREATED_BY = field(name("errand_campus_zone", "created_by"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("errand_campus_zone", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT =
            field(name("errand_campus_zone", "updated_at"), LocalDateTime.class);
    private static final Field<Long> ROW_VERSION = field(name("errand_campus_zone", "row_version"), Long.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, CAMPUS_ID, NAME, OPEN_MINUTE, CLOSE_MINUTE,
            SERVICEABLE, CREATED_BY, CREATED_AT, UPDATED_AT, ROW_VERSION};

    private final DSLContext dsl;

    public JooqErrandCampusZoneRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean insert(ZoneRow row) {
        Objects.requireNonNull(row, "row");
        try {
            dsl.insertInto(ZONES)
                    .set(ID, UuidBytes.toBytes(row.id().uuid()))
                    .set(TENANT_ID, row.tenantId())
                    .set(CAMPUS_ID, UuidBytes.toBytes(row.campusId().uuid()))
                    .set(NAME, row.name())
                    .set(OPEN_MINUTE, row.openMinute())
                    .set(CLOSE_MINUTE, row.closeMinute())
                    .set(SERVICEABLE, row.serviceable())
                    .set(CREATED_BY, UuidBytes.toBytes(row.createdBy().uuid()))
                    .set(CREATED_AT, utc(row.createdAt()))
                    .set(UPDATED_AT, utc(row.updatedAt()))
                    .set(ROW_VERSION, row.rowVersion())
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
        return true;
    }

    @Override
    public boolean compareAndSet(ZoneRow next, long expectRowVersion) {
        Objects.requireNonNull(next, "next");
        return dsl.update(ZONES)
                .set(NAME, next.name())
                .set(OPEN_MINUTE, next.openMinute())
                .set(CLOSE_MINUTE, next.closeMinute())
                .set(SERVICEABLE, next.serviceable())
                .set(UPDATED_AT, utc(next.updatedAt()))
                .set(ROW_VERSION, expectRowVersion + 1)
                .where(ID.eq(UuidBytes.toBytes(next.id().uuid())))
                .and(TENANT_ID.eq(next.tenantId()))
                .and(ROW_VERSION.eq(expectRowVersion))
                .execute() > 0;
    }

    @Override
    public Optional<ZoneRow> find(long tenantId, PublicId id) {
        return fetchOne(TENANT_ID.eq(tenantId).and(ID.eq(UuidBytes.toBytes(id.uuid()))));
    }

    @Override
    public List<ZoneRow> findByCampus(long tenantId, PublicId campusId) {
        return dsl.select(COLUMNS)
                .from(ZONES)
                .where(TENANT_ID.eq(tenantId).and(CAMPUS_ID.eq(UuidBytes.toBytes(campusId.uuid()))))
                .orderBy(NAME.asc(), ID.asc())
                .fetch(this::map);
    }

    @Override
    public List<ZoneRow> findAllByTenant(long tenantId, int limit) {
        if (limit < 1 || limit > 1001) throw ErrorCode.VALIDATION_FAILED.of("区域预览尺寸必须落在 1~1001");
        return dsl.select(COLUMNS)
                .from(ZONES)
                .where(TENANT_ID.eq(tenantId))
                .orderBy(CAMPUS_ID.asc(), ID.asc())
                .limit(limit)
                .fetch(this::map);
    }

    @Override
    public CursorPage<ZoneRow> page(long tenantId, PublicId campusId, String cursor, int limit) {
        Condition predicate = TENANT_ID.eq(tenantId);
        if (campusId != null) {
            predicate = predicate.and(CAMPUS_ID.eq(UuidBytes.toBytes(campusId.uuid())));
        }
        Condition condition = cursor == null || cursor.isBlank()
                ? predicate
                : predicate.and(afterCursor(cursor));
        // limit+1 探测式翻页：排序在库里完成，截断与 hasMore 判定交给 pageOf。
        return pageOf(dsl.select(COLUMNS)
                .from(ZONES)
                .where(condition)
                .orderBy(CAMPUS_ID.asc(), ID.asc())
                .limit(limit + 1)
                .fetch(this::map), limit, JooqErrandCampusZoneRepository::cursorOf);
    }

    @Override
    public boolean existsByName(long tenantId, String name) {
        Objects.requireNonNull(name, "name");
        // EXISTS 谓词：不取行、不分页。名字在 uk_zone (tenant_id, campus_id, name) 里不是唯一键，
        // 同一租户多个校园可以有同名区域，所以这里只按 (tenant_id, name) 判存在。
        return dsl.fetchExists(dsl.selectOne()
                .from(ZONES)
                .where(TENANT_ID.eq(tenantId))
                .and(NAME.eq(name)));
    }

    // ---------------------------------------------------------------- 内部

    /** 复合 keyset"下一页"条件：先比 campus_id，同校再比 ID。 */
    private Condition afterCursor(String cursor) {
        int separator = cursor.indexOf('|');
        if (separator <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的服务区域游标");
        }
        PublicId cursorCampus;
        PublicId cursorId;
        try {
            cursorCampus = PublicId.parse(cursor.substring(0, separator));
            cursorId = PublicId.parse(cursor.substring(separator + 1));
        } catch (IllegalArgumentException malformed) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的服务区域游标");
        }
        byte[] cursorCampusBytes = UuidBytes.toBytes(cursorCampus.uuid());
        byte[] cursorBytes = UuidBytes.toBytes(cursorId.uuid());
        return CAMPUS_ID.gt(cursorCampusBytes).or(CAMPUS_ID.eq(cursorCampusBytes).and(ID.gt(cursorBytes)));
    }

    private static String cursorOf(ZoneRow row) {
        return row.campusId().value() + "|" + row.id().value();
    }

    private Optional<ZoneRow> fetchOne(Condition condition) {
        return dsl.select(COLUMNS)
                .from(ZONES)
                .where(condition)
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    private ZoneRow map(Record row) {
        PublicId zoneId = requireColumn(id(row.get(ID)), "id", "服务区域", null);
        return new ZoneRow(
                zoneId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "服务区域", zoneId),
                requireColumn(id(row.get(CAMPUS_ID)), "campus_id", "服务区域", zoneId),
                requireColumn(row.get(NAME), "name", "服务区域", zoneId),
                requireColumn(row.get(OPEN_MINUTE), "open_minute", "服务区域", zoneId),
                requireColumn(row.get(CLOSE_MINUTE), "close_minute", "服务区域", zoneId),
                Boolean.TRUE.equals(row.get(SERVICEABLE)),
                requireColumn(id(row.get(CREATED_BY)), "created_by", "服务区域", zoneId),
                requireInstant(row.get(CREATED_AT), "created_at", "服务区域", zoneId),
                requireInstant(row.get(UPDATED_AT), "updated_at", "服务区域", zoneId),
                requireColumn(row.get(ROW_VERSION), "row_version", "服务区域", zoneId));
    }
}
