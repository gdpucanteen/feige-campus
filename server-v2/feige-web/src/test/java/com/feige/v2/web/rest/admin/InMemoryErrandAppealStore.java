package com.feige.v2.web.rest.admin;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.commerce.port.ErrandRiskAppealRepository;
import com.feige.v2.commerce.port.ErrandRiskAppealRepository.AppealRow;
import com.feige.v2.commerce.port.ErrandRiskAppealRepository.AppealStatus;
import com.feige.v2.kernel.id.PublicId;

/**
 * {@link ErrandRiskAppealRepository} 的内存实现（web 测试装配）：语义与生产 jOOQ 适配器一致——
 * (tenant, order) 唯一、裁决 CAS 带 status='PENDING' 谓词（并发裁决单胜）、提交时间升序。
 */
final class InMemoryErrandAppealStore implements ErrandRiskAppealRepository {

    private final Map<String, AppealRow> store = new LinkedHashMap<>();

    @Override
    public boolean insert(AppealRow row) {
        if (store.values().stream().anyMatch(existing -> existing.tenantId() == row.tenantId()
                && existing.orderId().equals(row.orderId()))) {
            return false;
        }
        store.put(row.id().value(), row);
        return true;
    }

    @Override
    public boolean compareAndSet(AppealRow next, long expectRowVersion) {
        AppealRow current = store.get(next.id().value());
        if (current == null || current.rowVersion() != expectRowVersion
                || current.status() != AppealStatus.PENDING) {
            return false;
        }
        store.put(next.id().value(), next);
        return true;
    }

    @Override
    public Optional<AppealRow> find(long tenantId, PublicId appealId) {
        return Optional.ofNullable(store.get(appealId.value()))
                .filter(row -> row.tenantId() == tenantId);
    }

    @Override
    public Optional<AppealRow> findByOrder(long tenantId, PublicId orderId) {
        return store.values().stream().filter(row -> row.tenantId() == tenantId
                && row.orderId().equals(orderId)).findFirst();
    }

    @Override
    public List<AppealSummary> summaries(long tenantId, AppealStatus status) {
        return list(tenantId, status).stream().map(row -> new AppealSummary(row.id(), row.orderId(),
                row.appealedBy(), row.status(), row.resolvedBy(), row.resolvedAt(),
                row.createdAt(), row.updatedAt(), row.rowVersion())).toList();
    }

    @Override
    public List<AppealRow> list(long tenantId, AppealStatus status) {
        return store.values().stream()
                .filter(row -> row.tenantId() == tenantId)
                .filter(row -> status == null || row.status() == status)
                .sorted(Comparator.comparing(AppealRow::createdAt)
                        .thenComparing(row -> row.id().value()))
                .toList();
    }

    /** 测试辅助：按（租户, 订单）取行。 */
    AppealRow byOrder(long tenantId, PublicId orderId) {
        return findByOrder(tenantId, orderId).orElseThrow();
    }
}
