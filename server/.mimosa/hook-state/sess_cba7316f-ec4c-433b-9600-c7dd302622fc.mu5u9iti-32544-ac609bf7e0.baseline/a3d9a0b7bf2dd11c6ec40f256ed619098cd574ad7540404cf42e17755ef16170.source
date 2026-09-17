package com.feige.common.event;

import java.math.BigDecimal;

/**
 * 打卡支付事件 — 由 Payment 上下文发布，由 Social 上下文(ClockIn)监听
 * <p>
 * 协调点2: 解决 PaymentServiceImpl ↔ ClockInService 循环依赖
 * Payment 完成后发布此事件，ClockIn 监听此事件完成打卡确认
 * </p>
 *
 * @param orderNum   支付订单号
 * @param userId     用户ID
 * @param amount     支付金额（元）
 * @param clockInId  打卡记录ID
 */
public class ClockInPaymentEvent extends DomainEvent {

    private final String orderNum;
    private final String userId;
    private final BigDecimal amount;
    private final String clockInId;

    public ClockInPaymentEvent(String orderNum, String userId, BigDecimal amount, String clockInId) {
        this.orderNum = orderNum;
        this.userId = userId;
        this.amount = amount;
        this.clockInId = clockInId;
    }

    public String getOrderNum() { return orderNum; }
    public String getUserId() { return userId; }
    public BigDecimal getAmount() { return amount; }
    public String getClockInId() { return clockInId; }
}
