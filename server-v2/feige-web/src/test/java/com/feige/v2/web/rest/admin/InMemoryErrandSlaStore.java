package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandSlaLayer;
import com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind;
import com.feige.v2.commerce.port.ErrandSlaTaskRepository;
import com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskRow;
import com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskStatus;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * {@link ErrandSlaTaskRepository} 的内存实现（web 测试装配）：语义与生产 jOOQ 适配器一致——
 * (tenant, order, kind) 唯一、row_version CAS、due_at 升序 NULL 最后 + 复合 keyset 翻页。
 */
final class InMemoryErrandSlaStore implements ErrandSlaTaskRepository {

    private final Map<String, SlaTaskRow> store = new LinkedHashMap<>();

    @Override
    public java.util.List<SlaTaskRow> openForOrders(long tenantId, java.util.List<PublicId> orderIds) {
        return store.values().stream().filter(row -> row.tenantId() == tenantId
                && row.status() == SlaTaskStatus.OPEN && orderIds.contains(row.orderId())).toList();
    }

    @Override
    public boolean insert(SlaTaskRow row) {
        if (store.values().stream().anyMatch(existing -> existing.status() == SlaTaskStatus.OPEN && existing.tenantId() == row.tenantId()
                && existing.orderId().equals(row.orderId()) && existing.kind() == row.kind())) {
            return false;
        }
        store.put(row.id().value(), row);
        return true;
    }

    @Override
    public boolean compareAndSet(SlaTaskRow next, long expectRowVersion) {
        SlaTaskRow current = store.get(next.id().value());
        if (current == null || current.rowVersion() != expectRowVersion) {
            return false;
        }
        store.put(next.id().value(), next);
        return true;
    }

    @Override
    public Optional<SlaTaskRow> findSummary(long tenantId, PublicId id) {
        return find(tenantId, id).map(SlaTaskRow::withoutResult);
    }

    @Override
    public Optional<SlaTaskRow> find(long tenantId, PublicId id) {
        return Optional.ofNullable(store.get(id.value())).filter(row -> row.tenantId() == tenantId);
    }

    @Override
    public Optional<SlaTaskRow> findByDedupe(long tenantId, PublicId orderId, ErrandSlaTaskKind kind) {
        return store.values().stream().filter(row -> row.tenantId() == tenantId
                && row.orderId().equals(orderId) && row.kind() == kind).sorted(Comparator.comparing(row -> row.status() != SlaTaskStatus.OPEN)).findFirst();
    }

    @Override
    public CursorPage<SlaTaskRow> history(SlaTaskRow anchor, PublicId before, int limit, boolean includeResult) {
        var rows = store.values().stream()
                .filter(row -> row.tenantId() == anchor.tenantId() && row.orderId().equals(anchor.orderId())
                        && row.kind() == anchor.kind())
                .filter(row -> before == null || row.id().value().compareTo(before.value()) < 0)
                .sorted(java.util.Comparator.comparing((SlaTaskRow row) -> row.id().value()).reversed())
                .limit((long) limit + 1).map(row -> includeResult ? row : row.withoutResult()).toList();
        var items = rows.subList(0, Math.min(rows.size(), limit));
        return CursorPage.of(items, rows.size() > limit ? items.getLast().id().value() : null);
    }

    @Override
    public CursorPage<SlaTaskRow> page(long tenantId, SlaTaskStatus status, ErrandSlaLayer layer,
                                       ErrandSlaTaskKind kind, String cursor, int limit, boolean includeResult) {
        var result = page(tenantId, status, layer, kind, cursor, limit);
        return includeResult ? result : new CursorPage<>(result.items().stream().map(SlaTaskRow::withoutResult).toList(),
                result.nextCursor(), result.hasMore());
    }

    @Override
    public CursorPage<SlaTaskRow> page(long tenantId, SlaTaskStatus status, ErrandSlaLayer layer,
                                       ErrandSlaTaskKind kind, String cursor, int limit) {
        List<SlaTaskRow> rows = store.values().stream()
                .filter(row -> row.tenantId() == tenantId)
                .filter(row -> status == null || row.status() == status)
                .filter(row -> layer == null || row.layer() == layer)
                .filter(row -> kind == null || row.kind() == kind)
                .sorted(Comparator.comparing(SlaTaskRow::dueAt,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(row -> row.id().value()))
                .toList();
        java.util.function.Predicate<SlaTaskRow> after =
                cursor == null || cursor.isBlank() ? row -> true : afterCursor(cursor);
        List<SlaTaskRow> matched = rows.stream().filter(after).toList();
        boolean hasMore = matched.size() > limit;
        List<SlaTaskRow> items = hasMore ? matched.subList(0, limit) : matched;
        String nextCursor = hasMore ? cursorOf(items.get(items.size() - 1)) : null;
        return new CursorPage<>(List.copyOf(items), nextCursor, hasMore);
    }

    /** 与生产 keyset 同语义的"下一页"谓词：先比截止时刻，同刻再比 ID；无截止的落队尾。 */
    private java.util.function.Predicate<SlaTaskRow> afterCursor(String cursor) {
        int separator = cursor.indexOf('|');
        if (separator <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的 SLA 队列游标");
        }
        String duePart = cursor.substring(0, separator);
        PublicId cursorId;
        try {
            cursorId = PublicId.parse(cursor.substring(separator + 1));
        } catch (IllegalArgumentException malformed) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的 SLA 队列游标");
        }
        if ("n".equals(duePart)) {
            return row -> row.dueAt() == null && row.id().value().compareTo(cursorId.value()) > 0;
        }
        Instant cursorDue;
        try {
            cursorDue = Instant.ofEpochMilli(Long.parseLong(duePart));
        } catch (NumberFormatException malformed) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的 SLA 队列游标");
        }
        return row -> {
            if (row.dueAt() == null) {
                return true;
            }
            if (row.dueAt().isAfter(cursorDue)) {
                return true;
            }
            return row.dueAt().equals(cursorDue) && row.id().value().compareTo(cursorId.value()) > 0;
        };
    }

    private static String cursorOf(SlaTaskRow row) {
        return (row.dueAt() == null ? "n" : String.valueOf(row.dueAt().toEpochMilli()))
                + "|" + row.id().value();
    }

    /** 测试辅助：按（租户, 订单, 类型）取行，断言"两次同 kind 同单 → 同一 id"用。 */
    SlaTaskRow byDedupe(long tenantId, PublicId orderId, ErrandSlaTaskKind kind) {
        return findByDedupe(tenantId, orderId, kind).orElseThrow();
    }
}
