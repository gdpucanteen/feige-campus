package com.feige.v2.commerce.domain.errand;

/**
 * 自动完结阻断原因（V4 词表）。任一资格条件失败都写明原因并进入后台救援队列；
 * 原因随订单事实持久化，后台配置不能覆盖（尤其 USER_DISPUTE）。
 */
public enum ErrandAutoCompletionBlockReason {
    NONE,
    HIGH_RISK,
    EVIDENCE_INCOMPLETE,
    LOCATION_ANOMALY,
    USER_DISPUTE,
    REFUND_PENDING,
    ARBITRATION_PENDING,
    LOST_OR_DAMAGED,
    RESPONSIBILITY_UNRESOLVED,
    CONTACT_FAILURE,
    MANUAL_HOLD;

    public boolean blocking() {
        return this != NONE;
    }
}
