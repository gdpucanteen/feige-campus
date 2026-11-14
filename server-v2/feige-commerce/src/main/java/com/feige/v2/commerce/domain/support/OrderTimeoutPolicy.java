package com.feige.v2.commerce.domain.support;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 交易超时窗口配置（值来自 {@code CommercePolicy}，不在领域内硬编码）。
 *
 * <p>所有判定都以注入的 {@link TimeProvider} 为唯一时间源：扫描任务与状态机必须看到同一个"现在"，
 * 否则一次时钟跳变就会把未到期订单自动确认收货并放款。
 */
public record OrderTimeoutPolicy(
        Duration reservationWindow,
        Duration paymentWindow,
        Duration shipmentWindow,
        Duration riderAcceptanceWindow,
        Duration autoConfirmAfterShipment,
        Duration evidenceWindow,
        Duration riderPickupWindow,
        Duration riderDeliveryWindow) {

    public OrderTimeoutPolicy {
        Invariant.checkPositive(reservationWindow, "reservationWindow");
        Invariant.checkPositive(paymentWindow, "paymentWindow");
        Invariant.checkPositive(shipmentWindow, "shipmentWindow");
        Invariant.checkPositive(riderAcceptanceWindow, "riderAcceptanceWindow");
        Invariant.checkPositive(autoConfirmAfterShipment, "autoConfirmAfterShipment");
        Invariant.checkPositive(evidenceWindow, "evidenceWindow");
        Invariant.checkPositive(riderPickupWindow, "riderPickupWindow");
        Invariant.checkPositive(riderDeliveryWindow, "riderDeliveryWindow");
    }

    /** 未付款订单可被扫描关闭的最早时刻。 */
    public Instant paymentDeadline(Instant createdAt) {
        return Objects.requireNonNull(createdAt, "createdAt").plus(paymentWindow);
    }

    /**
     * 只替换支付超时窗口（V184，管理端 {@code commerce.trade.paymentWindowMinutes}）；其余七项原样保留。
     *
     * <p>0 不在这里表达"不关单"：构造器统一要求正值，0 由扫描入口返回空页，见
     * {@code SecondhandListingReadService#dueTimeouts}。
     */
    public OrderTimeoutPolicy withPaymentWindow(Duration window) {
        return new OrderTimeoutPolicy(reservationWindow, window, shipmentWindow, riderAcceptanceWindow,
                autoConfirmAfterShipment, evidenceWindow, riderPickupWindow, riderDeliveryWindow);
    }

    /**
     * 只替换发货窗口，其余七项原样保留。
     *
     * <p>管理端 {@code commerce.trade.shipDeadlineHours} 是热设置：扫描任务每轮按当前值构造一份
     * 临时策略，不把启动期快照写回 {@code CommercePolicy}。{@code Duration.ZERO} 不在这里表达
     * “关闭”——构造器统一要求正值，0 必须由扫描入口返回空页，见
     * {@code SecondhandListingReadService#dueTimeouts}。
     */
    public OrderTimeoutPolicy withShipmentWindow(Duration window) {
        return new OrderTimeoutPolicy(reservationWindow, paymentWindow, window, riderAcceptanceWindow,
                autoConfirmAfterShipment, evidenceWindow, riderPickupWindow, riderDeliveryWindow);
    }

    /** 只替换买家自动确认窗口；0 的处理同 {@link #withShipmentWindow(Duration)}。 */
    public OrderTimeoutPolicy withAutoConfirmAfterShipment(Duration window) {
        return new OrderTimeoutPolicy(reservationWindow, paymentWindow, shipmentWindow, riderAcceptanceWindow,
                window, evidenceWindow, riderPickupWindow, riderDeliveryWindow);
    }

    /**
     * 只替换仲裁举证窗（V183，租户可配）；其余七项原样保留。
     *
     * <p>只在立案那一刻用于算 {@code ArbitrationCase.evidenceDeadline}——案件一旦落库，截止时刻就定死，
     * 后台后来改小时数不回改已开案件的举证期限。构造器要求正值，0 由配置层拦下（{@code 1~168}）。
     */
    public OrderTimeoutPolicy withEvidenceWindow(Duration window) {
        return new OrderTimeoutPolicy(reservationWindow, paymentWindow, shipmentWindow, riderAcceptanceWindow,
                autoConfirmAfterShipment, window, riderPickupWindow, riderDeliveryWindow);
    }

    public boolean paymentExpired(Instant createdAt, TimeProvider time) {
        return !time.now().isBefore(paymentDeadline(createdAt));
    }

    public boolean reservationExpired(Instant createdAt, TimeProvider time) {
        return !time.now().isBefore(Objects.requireNonNull(createdAt, "createdAt").plus(reservationWindow));
    }

    /** 卖家发货义务超时：买家可无责取消并全额退款。 */
    public Instant shipmentDeadline(Instant paidAt) {
        return Objects.requireNonNull(paidAt, "paidAt").plus(shipmentWindow);
    }

    public boolean shipmentOverdue(Instant paidAt, TimeProvider time) {
        return paidAt != null && !time.now().isBefore(shipmentDeadline(paidAt));
    }

    /** 无人接单超时：订单过期并退款，不得留在 PAID 悬空。 */
    public Instant acceptanceDeadline(Instant paidAt) {
        return Objects.requireNonNull(paidAt, "paidAt").plus(riderAcceptanceWindow);
    }

    public boolean acceptanceExpired(Instant paidAt, TimeProvider time) {
        return paidAt != null && !time.now().isBefore(acceptanceDeadline(paidAt));
    }

    public Instant autoConfirmDeadline(Instant shippedAt) {
        return Objects.requireNonNull(shippedAt, "shippedAt").plus(autoConfirmAfterShipment);
    }

    /**
     * 骑手取货义务超时（P1-15）：接单后必须在 {@code riderPickupWindow} 内取货，否则视同不履约。
     * 基准是 {@code acceptedAt} 而不是 {@code paidAt}——接单时刻才是骑手义务的起点，
     * 拿付款时刻当基准会把"发布者等了两小时才有人接"算到骑手头上。
     */
    public Instant pickupDeadline(Instant acceptedAt) {
        return Objects.requireNonNull(acceptedAt, "acceptedAt").plus(riderPickupWindow);
    }

    public boolean pickupOverdue(Instant acceptedAt, TimeProvider time) {
        return acceptedAt != null && !time.now().isBefore(pickupDeadline(acceptedAt));
    }

    /** 骑手送达义务超时（P1-15）：取货后必须在 {@code riderDeliveryWindow} 内送达。 */
    public Instant deliveryDeadline(Instant pickedUpAt) {
        return Objects.requireNonNull(pickedUpAt, "pickedUpAt").plus(riderDeliveryWindow);
    }

    public boolean deliveryOverdue(Instant pickedUpAt, TimeProvider time) {
        return pickedUpAt != null && !time.now().isBefore(deliveryDeadline(pickedUpAt));
    }

    /** 买家沉默到期后自动确认收货；与买家主动确认走同一状态机入口，只是执行者是系统。 */
    public boolean autoConfirmDue(Instant shippedAt, TimeProvider time) {
        return shippedAt != null && !time.now().isBefore(autoConfirmDeadline(shippedAt));
    }

    public Instant evidenceDeadline(Instant filedAt) {
        return Objects.requireNonNull(filedAt, "filedAt").plus(evidenceWindow);
    }
}
