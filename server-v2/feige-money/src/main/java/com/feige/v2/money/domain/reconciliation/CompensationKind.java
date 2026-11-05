package com.feige.v2.money.domain.reconciliation;

/**
 * 补偿工单类别：每一类都对应"机器无法安全自动完成"的具体情形。
 *
 * <p>分类存在的意义是对账口径可统计、可分派；新增类别必须同时给出判定条件与处理 SOP，
 * 不允许出现兜底的 {@code OTHER}（否则差异会被塞进无人认领的桶里）。
 */
public enum CompensationKind {

    /** 渠道已收款但本地订单已关单：需要人工决定补单或原路退款。 */
    LATE_CALLBACK_AFTER_CLOSE,
    /** 渠道退款号与本地绑定的不一致：同一笔款可能被两个退款单声称处理。 */
    DUPLICATE_CHANNEL_TRANSACTION,
    /** 渠道查询超时/结果未知：资金状态不可知，禁止猜测式落账。 */
    GATEWAY_RESULT_UNKNOWN,
    /** 退款重试耗尽：资金仍挂在待退科目。 */
    REFUND_RETRIES_EXHAUSTED,
    /** 退款出款时来源账户余额不足（用户已消费）：需要追偿科目或人工裁决。 */
    REFUND_FUNDING_SHORTFALL,
    /** 每日四方对账差异。 */
    RECONCILIATION_DIFFERENCE,
    /** 钱包读模型投影与账本推导余额不一致。 */
    LEDGER_BALANCE_DRIFT,
    /** 同一业务事实在账本出现重复资金分录。 */
    LEDGER_DUPLICATE_CAPTURE,
    /** 出款渠道已受理但本地长期无法自动收敛终态（P0-04）：冻结保持，人工凭渠道单号核实。 */
    SETTLEMENT_STUCK
}
