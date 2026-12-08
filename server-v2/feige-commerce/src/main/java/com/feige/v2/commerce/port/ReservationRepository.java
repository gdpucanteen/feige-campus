package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.List;
import java.util.Map;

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

    /**
     * 发布时初始化库存行（available 即发布库存数）：缺行在 {@link #hold}
     * 与"库存不足"同样返回空，因此发布链路必须落初值。幂等：已有行原样保留，
     * 重放发布/自愈补种都不得改写并发扣减后的余量。每个商品最多 1000 件。
     */
    void ensureStock(PublicId listingId, long tenantId, int available);

    int availableStock(PublicId listingId, long tenantId);

    /** 只调整可售余量，保留已有的预约。原余量不同或库存行不存在时返回 false。 */
    boolean compareAndSetAvailable(PublicId listingId, long tenantId, int expectedAvailable, int available);

    Map<PublicId, Integer> availableStock(long tenantId, List<PublicId> listingIds);

    int activeReservations(PublicId listingId, long tenantId);

    /** 归还预约（取消、超时、订单关闭）。只作用于 ACTIVE 行。 */
    boolean release(PublicId listingId, PublicId orderId, String reason);

    /**
     * 退款终态归还已消费的库存（付款成功后预约已被 {@link #consume} 置为 CONSUMED）。
     * 只作用于 CONSUMED 行：ACTIVE 走 {@link #release}，两条 CAS 互斥，重复调用不会重复加库存。
     */
    boolean restoreConsumed(PublicId listingId, PublicId orderId, String reason);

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
