package com.feige.common.event;

/**
 * 跑腿订单创建事件 — 由 Errand 上下文发布
 * <p>
 * 消费方: Social 上下文（通知附近骑手）、Payment 上下文（创建支付订单）
 * </p>
 *
 * @param orderId    订单ID
 * @param userId     发布者ID
 * @param schoolId   学校ID
 * @param deliveryAddress 配送地址
 */
public class ErrandOrderCreatedEvent extends DomainEvent {

    private final String orderId;
    private final String userId;
    private final Integer schoolId;
    private final String deliveryAddress;

    public ErrandOrderCreatedEvent(String orderId, String userId, Integer schoolId, String deliveryAddress) {
        this.orderId = orderId;
        this.userId = userId;
        this.schoolId = schoolId;
        this.deliveryAddress = deliveryAddress;
    }

    public String getOrderId() { return orderId; }
    public String getUserId() { return userId; }
    public Integer getSchoolId() { return schoolId; }
    public String getDeliveryAddress() { return deliveryAddress; }
}
