package com.feige.v2.commerce.application;

import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import java.util.Objects;

/** 管理处置读与持锁读共用的本校订单入口。 */
public final class ErrandAdminOrderAccess {
    private final ErrandOrderRepository orders;

    public ErrandAdminOrderAccess(ErrandOrderRepository orders) {
        this.orders = Objects.requireNonNull(orders);
    }

    public ErrandOrder require(long tenantId, PublicId id) {
        return orders.findByIdInTenant(id, tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("跑腿订单不存在"));
    }

    public ErrandOrder requireForUpdate(long tenantId, PublicId id) {
        return orders.findByIdInTenantForUpdate(id, tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("跑腿订单不存在"));
    }
}
