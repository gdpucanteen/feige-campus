package com.feige.v2.commerce.application;

import java.util.Objects;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.SecondhandErrandPickupPort;
import com.feige.v2.kernel.id.PublicId;

/**
 * 按"来源单反查最近一张跑腿单"判断货有没有被取走。
 *
 * <p>用 {@code findLatestBySource} 而不是"未终态的在途单"：买家可能先取消一张、再重叫一张，
 * 判定必须看最新的那张；最新一张已取消（没人跑）也属于"还没取货"。
 */
public final class SecondhandErrandPickupAdapter implements SecondhandErrandPickupPort {

    private final ErrandOrderRepository errands;

    public SecondhandErrandPickupAdapter(ErrandOrderRepository errands) {
        this.errands = Objects.requireNonNull(errands, "errands");
    }

    @Override
    public boolean notYetHandedOver(long tenantId, PublicId secondhandOrderId) {
        return errands.findLatestBySource(tenantId, ErrandOrder.ErrandSource.SECONDHAND_ORDER, secondhandOrderId)
                .map(order -> !order.orderState().pickedUpOrLater())
                .orElse(false);
    }

    @Override
    public boolean handedOverToRider(long tenantId, PublicId secondhandOrderId) {
        return errands.findLatestBySource(tenantId, ErrandOrder.ErrandSource.SECONDHAND_ORDER, secondhandOrderId)
                .map(order -> order.orderState().pickedUpOrLater())
                .orElse(false);
    }
}
