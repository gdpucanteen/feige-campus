package com.feige.v2.commerce.domain.errand;

/**
 * 分层 SLA 救援任务类型（6.2）：同单同类型唯一（uk_sla_task_dedupe）——
 * "重复告警不重复建任务"的裁决键一半落在这里。落库的就是 {@code name()}。
 */
public enum ErrandSlaTaskKind {
    /** 接单超时（骑手迟迟不接） */
    ACCEPT_OVERDUE,
    ACCEPT_DUE_SOON,
    PICKUP_OVERDUE,
    PAYMENT_UNCONFIRMED,
    REFUND_UNCONFIRMED,
    HANDOFF_INTERRUPTED,
    SOURCE_ABNORMAL,
    DISPUTE_OPEN,
    /**
     * 取货后超时未送达（P1-15）：货已在骑手手上、钱在担保户，
     * 自动退款会与"其实已经送到"冲突，所以由本条把单交给人工裁决。
     */
    DELIVERY_OVERDUE,
    /** 被自动完结阻断卡住的单（block_reason != NONE 的救援面） */
    AUTO_COMPLETE_BLOCK,
    /** 定位长时间未更新（轨迹停滞） */
    LOCATION_STALE,
    /** 收货码被锁死（尝试次数耗尽，发布者拿不到码） */
    RECEIPT_LOCKED,
    /** 争议长期无人处置 */
    DISPUTE_IDLE,
    /** 以上都不是的人工/兜底任务 */
    CUSTOM
}
