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
    RIDER_DEFAULT
}
