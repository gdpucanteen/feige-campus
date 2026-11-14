package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing;
import com.feige.v2.commerce.port.SecondhandErrandPricingRepository;
import com.feige.v2.kernel.id.PublicId;

/**
 * V164 价目表的测试仓储：与真实现同一语义（缺行 = 用缺省价目表，不是"未启用"），
 * 把 revision 留在内存里供控制器用例断言"每次保存 +1"。
 */
final class InMemorySecondhandErrandPricingRepository implements SecondhandErrandPricingRepository {

    private final Map<Long, Stored> rows = new HashMap<>();

    @Override
    public Optional<Stored> find(long tenantId) {
        return Optional.ofNullable(rows.get(tenantId));
    }

    @Override
    public void upsert(long tenantId, Stored stored) {
        rows.put(tenantId, stored);
    }

    /** 直接播种一条（模拟"历史上配过价目表"的状态）。 */
    void seed(long tenantId, SecondhandErrandPricing pricing, int revision, Instant updatedAt, PublicId updatedBy) {
        rows.put(tenantId, new Stored(pricing, revision, updatedAt, updatedBy));
    }
}
