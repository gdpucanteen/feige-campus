package com.feige.v2.commerce.port;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 平台垫付查询（V172）：卖家包邮时这一趟跑腿费是平台先付给骑手的，
 * 二手订单结算要从卖家净额里扣回——结算方必须能问出"垫了多少"。
 *
 * <p>只认<b>已经真实发生</b>的那一趟：订单已付款/已部分退款、且事实列写明是垫付。
 * 二次呼叫已作废（owner 2026-11-09 拍板），所以一张来源单最多一笔，不需要累加。
 */
public interface ErrandAdvancePort {

    /** 没有垫付（含未配置）时返回 0，绝不返回 null。 */
    Money advanceForSource(long tenantId, PublicId sourceOrderId);
}
