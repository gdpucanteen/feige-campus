package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 二手商品库存预约（防超卖）。
 *
 * <p>库存必须在"下单到付款"之间被显式预约，而不是等下单成功后再检查：V1 的并发下单可以同时通过库存判断。
 * 预约带 TTL，超时未付款由 {@link #release} 归还；预约必须是持久化事实，Redis 只能作为热点加速。
 */
public interface ReservationRepository {

    /** 幂等预占：同一 (商品, 订单) 重复调用返回首次预约结果；库存不足时返回空。 */
    Optional<Reservation> hold(Ticket ticket);

    /** 归还预约（取消、超时、订单关闭）。 */
    boolean release(PublicId listingId, PublicId orderId, String reason);

    /** 预约转实占（付款成功后调用）；返回 false 表示预约已失效，订单必须走退款。 */
    boolean consume(PublicId listingId, PublicId orderId);

    Optional<Reservation> find(PublicId listingId, PublicId orderId);

    record Ticket(PublicId listingId, PublicId orderId, long tenantId, int quantity, String idempotencyKey) {

        public Ticket {
            listingId = Objects.requireNonNull(listingId, "listingId");
            orderId = Objects.requireNonNull(orderId, "orderId");
            Invariant.requireText(idempotencyKey, ErrorCode.VALIDATION_FAILED, "预约必须携带幂等键");
            if (tenantId <= 0 || quantity <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("预约参数非法: tenant=" + tenantId + " qty=" + quantity);
            }
        }
    }

    record Reservation(PublicId reservationId, PublicId listingId, PublicId orderId, int quantity,
                       Instant expiresAt, boolean consumed) {

        public Reservation {
            reservationId = Objects.requireNonNull(reservationId, "reservationId");
            if (expiresAt == null) {
                throw ErrorCode.VALIDATION_FAILED.of("预约记录缺少到期时间: " + reservationId);
            }
            if (quantity <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("预约数量非法: " + quantity);
            }
        }
    }
}
