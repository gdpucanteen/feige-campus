package com.feige.v2.commerce.application;

import java.util.Objects;
import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.port.SecondhandOrderOpenCasePort;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.kernel.id.PublicId;

/**
 * 读二手订单聚合里的仲裁值列表，判断是否还有 {@code FILED}（未裁决）的一件。
 *
 * <p>仲裁案在库里是 {@code secondhand_order_arbitration} 的加密 JSON，SQL 侧判不了"结没结"，
 * 所以这个判据必须走聚合读模型；退款执行、裁决落库都改不了这条链的结论来源。
 */
public final class SecondhandOrderOpenCaseAdapter implements SecondhandOrderOpenCasePort {

    private final SecondhandOrderRepository orders;

    public SecondhandOrderOpenCaseAdapter(SecondhandOrderRepository orders) {
        this.orders = Objects.requireNonNull(orders, "orders");
    }

    @Override
    public boolean hasOpenCase(long tenantId, PublicId orderId) {
        return orders.findByIdInTenant(orderId, tenantId)
                .map(order -> order.arbitrations().stream().anyMatch(c -> c.state().open()))
                .orElse(false);
    }
}
