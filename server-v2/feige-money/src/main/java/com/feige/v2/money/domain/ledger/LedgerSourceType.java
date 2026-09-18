package com.feige.v2.money.domain.ledger;

/**
 * 分录的资金来源类型：说明"这条分录是因为什么业务动作产生的"，用于对账归类与反向分录。
 * 它不是状态字段，也不参与余额计算。
 */
public enum LedgerSourceType {

    /** 一次性历史导入的期初余额，只允许 ETL 写入。 */
    OPENING,
    /** 渠道充值入账。 */
    TOP_UP,
    /** 支付订单确认收款（渠道资金进入平台侧科目）。 */
    PAYMENT_CAPTURE,
    /** 退款出账。 */
    REFUND,
    /** 跨上下文结算（放款、骑手收益、VIP、额度、积分、赞赏、活动费）。 */
    SETTLEMENT,
    /** 提现出账。 */
    WITHDRAWAL,
    /** 冻结：AVAILABLE -> FROZEN。 */
    FREEZE,
    /** 解冻：FROZEN -> AVAILABLE。 */
    UNFREEZE,
    /** 红冲反向分录：唯一允许的"修正"手段。 */
    REVERSAL,
    /** 渠道与本地事实不一致时进入的待处理科目（补偿工单驱动）。 */
    CHANNEL_DISPUTE;

    /** 反向分录与被冲分录必须能互相识别，且校验时必须排除反向分录自身。 */
    public boolean isCorrection() {
        return this == REVERSAL;
    }
}
