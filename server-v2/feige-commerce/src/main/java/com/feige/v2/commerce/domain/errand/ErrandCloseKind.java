package com.feige.v2.commerce.domain.errand;

/**
 * 订单关闭原因（V4 事实列）：原 EXPIRED 折叠为 CANCELLED + 本事实，
 * 使"谁关的、为什么关"不需要第二套状态词表即可区分。
 */
public enum ErrandCloseKind {
    USER_CANCEL,
    ADMIN_CANCEL,
    EXPIRED_NO_PAYMENT,
    EXPIRED_NO_RIDER,
    RIDER_DEFAULT,
    /**
     * 来源失效（V155）：来源二手交易已**全额退款**，这张跑腿单的货不必再送了。
     *
     * <p>只有"还没开始跑"的单会被这样关掉（未支付 / 已付未接单）——已接单的单
     * 不能替骑手决定"白跑一趟"，那需要人工处置与补偿口径（见审查报告 §6.3）。
     */
    SOURCE_INVALIDATED
}
