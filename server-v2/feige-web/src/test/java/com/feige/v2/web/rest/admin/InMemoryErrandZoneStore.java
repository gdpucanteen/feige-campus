package com.feige.v2.web.rest.admin;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.commerce.port.ErrandCampusZoneRepository;
import com.feige.v2.commerce.port.ErrandCampusZoneRepository.ZoneRow;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * {@link ErrandCampusZoneRepository} 的内存实现（web 测试装配）：语义与生产 jOOQ 适配器一致——
 * (tenant, campus, name) 唯一、row_version CAS、（campus, id）升序 + 复合 keyset 翻页。
 */
final class InMemoryErrandZoneStore implements ErrandCampusZoneRepository {

    private final Map<String, ZoneRow> store = new LinkedHashMap<>();

    @Override
    public boolean insert(ZoneRow row) {
        if (store.values().stream().anyMatch(existing -> existing.tenantId() == row.tenantId()
                && existing.campusId().equals(row.campusId()) && existing.name().equals(row.name()))) {
            return false;
        }
        store.put(row.id().value(), row);
        return true;
    }

    @Override
    public boolean compareAndSet(ZoneRow next, long expectRowVersion) {
        ZoneRow current = store.get(next.id().value());
        if (current == null || current.rowVersion() != expectRowVersion) {
            return false;
        }
        store.put(next.id().value(), next);
        return true;
    }

    @Override
    public Optional<ZoneRow> find(long tenantId, PublicId id) {
        return Optional.ofNullable(store.get(id.value())).filter(row -> row.tenantId() == tenantId);
    }

    @Override
    public List<ZoneRow> findByCampus(long tenantId, PublicId campusId) {
        return store.values().stream()
                .filter(row -> row.tenantId() == tenantId && row.campusId().equals(campusId))
                .sorted(Comparator.comparing(ZoneRow::name)).toList();
    }

    @Override
    public List<ZoneRow> findAllByTenant(long tenantId, int limit) {
        return store.values().stream().filter(row -> row.tenantId() == tenantId)
                .sorted(Comparator.comparing((ZoneRow row) -> row.campusId().value())
                        .thenComparing(row -> row.id().value())).limit(limit).toList();
    }

    /**
     * P3-29 的存在性校验：与生产 SQL {@code EXISTS} 谓词同口径——按"本租户任一校园"判名字，
     * <b>不</b>要求该名字在某个特定校园也存在（骑手档案没有校园列，跨校园同名区域是常见形态）。
     */
    @Override
    public boolean existsByName(long tenantId, String name) {
        return store.values().stream()
                .anyMatch(row -> row.tenantId() == tenantId && row.name().equals(name));
    }

    @Override
    public CursorPage<ZoneRow> page(long tenantId, PublicId campusId, String cursor, int limit) {
        List<ZoneRow> rows = store.values().stream()
                .filter(row -> row.tenantId() == tenantId)
                .filter(row -> campusId == null || row.campusId().equals(campusId))
                .sorted(Comparator.comparing((ZoneRow row) -> row.campusId().value())
                        .thenComparing(row -> row.id().value()))
                .toList();
        java.util.function.Predicate<ZoneRow> after =
                cursor == null || cursor.isBlank() ? row -> true : afterCursor(cursor);
        List<ZoneRow> matched = rows.stream().filter(after).toList();
        boolean hasMore = matched.size() > limit;
        List<ZoneRow> items = hasMore ? matched.subList(0, limit) : matched;
        String nextCursor = hasMore ? cursorOf(items.get(items.size() - 1)) : null;
        return new CursorPage<>(List.copyOf(items), nextCursor, hasMore);
    }

    /** 与生产 keyset 同语义的"下一页"谓词：先比 campus，同校再比 ID。 */
    private java.util.function.Predicate<ZoneRow> afterCursor(String cursor) {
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
        return row -> {
            int byCampus = row.campusId().value().compareTo(cursorCampus.value());
            if (byCampus > 0) {
                return true;
            }
            return byCampus == 0 && row.id().value().compareTo(cursorId.value()) > 0;
        };
    }

    private static String cursorOf(ZoneRow row) {
        return row.campusId().value() + "|" + row.id().value();
    }
}
