package com.feige.v2.commerce.port;

import com.feige.v2.kernel.id.PublicId;

/**
 * "这笔二手单叫的跑腿，货还没被骑手取走"——买家未收货前取消窗口的唯一外部判据。
 *
 * <p>owner 2026-11-10 口径：*"没收到货之前还是能够反悔的、还能取消订单的"*；
 * 一旦骑手取货，*"取消订单就取消不了了，只能等到跑腿订单取消"*。
 */
public interface SecondhandErrandPickupPort {

    /**
     * 该二手订单最近一张跑腿单是否<b>还没取货</b>（含"已叫但没人接/已接单未取货/跑腿单已取消"）。
     *
     * <p>没有叫过跑腿（含快递发货）一律返回 {@code false}——快递发货仍按"已发货不得直接退款"处理，
     * 这个口子只为跑腿开。
     */
    boolean notYetHandedOver(long tenantId, PublicId secondhandOrderId);

    /**
     * 货是否已交到骑手手上（取货及之后，含骑行途中）。
     *
     * <p>与 {@link #notYetHandedOver} 的区别只在"没叫过跑腿"这一档：那个返回 false 表示"不适用",
     * 这里返回 false 表示"没有取货事实"。退款按取货线切（owner 2026-11-14）靠这一条判定运费不退：
     * <ul>
     *   <li>未取货：退款含运费，整票全退；</li>
     *   <li>已取货：运费已变成骑手的跑腿成本，退款上限只含商品款与服务费，运费留在担保里付给骑手。</li>
     * </ul>
     *
     * <p>默认 false 只服务未接线的装配与旧单测；生产装配 {@code SecondhandErrandPickupAdapter} 必须给真值。
     */
    default boolean handedOverToRider(long tenantId, PublicId secondhandOrderId) {
        return false;
    }
}
