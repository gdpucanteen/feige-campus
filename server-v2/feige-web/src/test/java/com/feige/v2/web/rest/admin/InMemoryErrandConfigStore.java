package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository;
import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository.ConfigRow;
import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository.ConfigStatus;

/**
 * {@link ErrandFulfillmentConfigRepository} 的内存实现（web 测试装配；语义与生产适配器一致：
 * row_version CAS、(tenant, version) 唯一、历史降序；V98 含 SCHEDULED 行与到期扫描）。
 */
final class InMemoryErrandConfigStore implements ErrandFulfillmentConfigRepository {

    private final Map<String, ConfigRow> store = new LinkedHashMap<>();

    @Override
    public boolean insert(ConfigRow row) {
        if (row.version() > 0 && store.values().stream().anyMatch(existing ->
                existing.tenantId() == row.tenantId() && existing.version() == row.version())) {
            return false;
        }
        store.put(row.id().value(), row);
        return true;
    }

    @Override
    public boolean compareAndSet(ConfigRow next, long expectRowVersion) {
        ConfigRow current = store.get(next.id().value());
        if (current == null || current.rowVersion() != expectRowVersion) {
            return false;
        }
        store.put(next.id().value(), next);
        return true;
    }

    @Override
    public Optional<ConfigRow> find(long tenantId, com.feige.v2.kernel.id.PublicId id) {
        return Optional.ofNullable(store.get(id.value())).filter(row -> row.tenantId() == tenantId);
    }

    @Override
    public Optional<ConfigRow> findPublished(long tenantId) {
        return store.values().stream().filter(row -> row.tenantId() == tenantId
                && row.status() == ConfigStatus.PUBLISHED).findFirst();
    }

    @Override
    public List<ConfigRow> findByStatus(long tenantId, ConfigStatus status) {
        return store.values().stream().filter(row -> row.tenantId() == tenantId && row.status() == status)
                .toList();
    }

    @Override
    public List<ConfigRow> findDueScheduled(Instant now) {
        return store.values().stream()
                .filter(row -> row.status() == ConfigStatus.SCHEDULED)
                .filter(row -> row.effectiveAt() != null && !row.effectiveAt().isAfter(now))
                .sorted(Comparator.comparing(ConfigRow::effectiveAt))
                .toList();
    }

    @Override
    public List<ConfigRow> history(long tenantId, int limit) {
        List<ConfigRow> rows = new ArrayList<>(store.values().stream()
                .filter(row -> row.tenantId() == tenantId && row.status() != ConfigStatus.DRAFT).toList());
        rows.sort(Comparator.comparingInt(ConfigRow::version).reversed());
        return rows.stream().limit(limit).toList();
    }

    /** 测试辅助：首条草稿 id（配置测试用它把 publish 打到正确的 path 上）。 */
    String idOfFirst() {
        return store.values().stream().filter(row -> row.status() == ConfigStatus.DRAFT).findFirst()
                .map(row -> row.id().value()).orElseThrow();
    }

    @Override
    public int maxPublishedVersion(long tenantId) {
        return store.values().stream().filter(row -> row.tenantId() == tenantId
                && row.status() != ConfigStatus.DRAFT).mapToInt(ConfigRow::version).max().orElse(0);
    }
}
