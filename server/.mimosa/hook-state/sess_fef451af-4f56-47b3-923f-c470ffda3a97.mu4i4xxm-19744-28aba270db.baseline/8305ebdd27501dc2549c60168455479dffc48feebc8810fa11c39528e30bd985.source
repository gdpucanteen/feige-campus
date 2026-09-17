package com.feige.common.event;

import java.math.BigDecimal;

/**
 * 支付完成事件 — 由 Payment 上下文发布
 * <p>
 * 消费方: Errand 上下文（履约跑腿订单）、Social 上下文（打卡活动激活）、User 上下文（VIP激活）
 * </p>
 *
 * @param orderNum   支付订单号
 * @param userId     用户ID
 * @param amount     支付金额（元）
 * @param orderType  订单类型（errand=跑腿, clockin=打卡, vip=会员等）
 */
public class PaymentCompletedEvent extends DomainEvent {

    private final String orderNum;
    private final String userId;
    private final BigDecimal amount;
    private final String orderType;

    public PaymentCompletedEvent(String orderNum, String userId, BigDecimal amount, String orderType) {
        this.orderNum = orderNum;
        this.userId = userId;
        this.amount = amount;
        this.orderType = orderType;
    }

    public String getOrderNum() { return orderNum; }
    public String getUserId() { return userId; }
    public BigDecimal getAmount() { return amount; }
    public String getOrderType() { return orderType; }
}
