package com.feige.v2.contracts.money;

/**
 * 支付的业务归属（契约 {@code PaymentOrder.bizType} 的枚举镜像）。
 *
 * <p>支付订单"为哪笔业务而发起"：充值归属钱包本身，其余归属对应业务实体
 * （{@code bizId} 携带该实体的 PublicId）。枚举名与 openapi.yaml 的
 * {@code PaymentBizType} 定义一一对应——改名必须先改契约。
 */
public enum PaymentBizType {
    WALLET_TOP_UP,
    VIP,
    AI_TOKEN,
    SCORE_REDEEM,
    TIP,
    ERRAND,
    SECONDHAND,
    ACTIVITY
}
