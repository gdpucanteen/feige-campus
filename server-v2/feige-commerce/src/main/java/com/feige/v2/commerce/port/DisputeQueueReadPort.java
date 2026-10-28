package com.feige.v2.commerce.port;

import java.util.List;

import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 仲裁队列读端口（V117 批次，P2-7）。
 *
 * <p>只负责拉出"存在仲裁案"的订单行；是否"仍待裁决"由应用层解出仲裁明细后判定，
 * 不在 SQL 里解密文。游标按订单 ID 倒序（最新申诉在前）。
 */
public interface DisputeQueueReadPort {

    /** 本校视角：有仲裁行的订单分页。租户谓词由调用方从可信身份上下文传入。 */
    CursorPage<SecondhandOrder> pageWithArbitrations(long tenantId, String cursor, int limit);

    /** 单订单读取（裁决前加载完整聚合）。 */
    java.util.Optional<SecondhandOrder> findOrder(com.feige.v2.kernel.id.PublicId orderId);
}
