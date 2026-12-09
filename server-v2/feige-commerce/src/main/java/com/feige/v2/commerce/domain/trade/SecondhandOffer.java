package com.feige.v2.commerce.domain.trade;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 二手议价报价聚合（V131）：买家对在售商品发起还价，卖家接受/拒绝，接受后的报价可在下单时抵扣商品价。
 *
 * <p>三条不可让渡的规则：
 * <ol>
 *   <li><b>一人一商品同时只有一张有效报价</b>（PENDING/ACCEPTED）：由 {@code uk_offer_active}
 *       生成列唯一键兜底，服务层"先查后插"只用于生成错误消息。</li>
 *   <li><b>只有卖家能接受/拒绝，只有买家能撤销</b>；接受后有效期重设为接受时刻 + 接受窗口
 *       （`ACCEPTED_TTL` 默认 2h；V182 起生产路径按租户后台配置传入），给买家留出下单窗口。</li>
 *   <li><b>单次消费</b>：下单时按版本 CAS 把 ACCEPTED 推进到 CONSUMED 并写入 orderId，
 *       与订单落库同一事务；动作失败回滚，报价不被烧掉。</li>
 * </ol>
 */
public record SecondhandOffer(PublicId id, long tenantId, PublicId listingId, PublicId buyerId,
                              PublicId sellerId, Money amount, String message, State state, Instant createdAt,
                              Instant updatedAt, Instant expiresAt, Instant respondedAt, PublicId orderId,
                              long version, boolean exclusiveReservation, Long listingVersion) {

    public static final Duration TTL = Duration.ofHours(24);
    public static final Duration ACCEPTED_TTL = Duration.ofHours(2);
    public static final int MAX_MESSAGE_LENGTH = 200;

    public enum State {
        PENDING, ACCEPTED, REJECTED, CANCELLED, EXPIRED, CONSUMED
    }

    public SecondhandOffer {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(listingId, "listingId");
        Objects.requireNonNull(buyerId, "buyerId");
        Objects.requireNonNull(sellerId, "sellerId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (tenantId <= 0) {
            throw new IllegalArgumentException("议价租户必须为正: " + tenantId);
        }
        if (!amount.isPositive()) {
            throw ErrorCode.VALIDATION_FAILED.of("还价金额必须为正");
        }
        if (message != null && message.length() > MAX_MESSAGE_LENGTH) {
            throw ErrorCode.VALIDATION_FAILED.of("还价留言最长 " + MAX_MESSAGE_LENGTH + " 字");
        }
    }

    public SecondhandOffer(PublicId id, long tenantId, PublicId listingId, PublicId buyerId,
                           PublicId sellerId, Money amount, String message, State state, Instant createdAt,
                           Instant updatedAt, Instant expiresAt, Instant respondedAt, PublicId orderId, long version) {
        this(id, tenantId, listingId, buyerId, sellerId, amount, message, state, createdAt, updatedAt,
                expiresAt, respondedAt, orderId, version, false, null);
    }

    public static SecondhandOffer request(PublicId id, long tenantId, PublicId listingId, PublicId buyerId,
                                          PublicId sellerId, Money amount, String message, Instant now) {
        return request(id, tenantId, listingId, buyerId, sellerId, amount, message, TTL, now);
    }

    /**
     * 按租户配置的有效期建报价（V182）：小时数来自后台"议价时限"设置，{@code expiresAt} 在此刻算死落库，
     * 之后运营改配置不会回改这张报价。
     */
    public static SecondhandOffer request(PublicId id, long tenantId, PublicId listingId, PublicId buyerId,
                                          PublicId sellerId, Money amount, String message, Duration ttl,
                                          Instant now) {
        return request(id, tenantId, listingId, buyerId, sellerId, amount, message, ttl, now, null);
    }

    public static SecondhandOffer request(PublicId id, long tenantId, PublicId listingId, PublicId buyerId,
                                          PublicId sellerId, Money amount, String message, Duration ttl,
                                          Instant now, Long listingVersion) {
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(ttl, "ttl");
        String normalized = message == null || message.isBlank() ? null : message.trim();
        return new SecondhandOffer(id, tenantId, listingId, buyerId, sellerId, amount, normalized,
                State.PENDING, now, now, now.plus(ttl), null, null, 1L, false, listingVersion);
    }

    public void requireListingVersion(long currentVersion) {
        if (listingVersion == null || listingVersion != currentVersion) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("商品信息已更新，请查看当前披露并重新还价");
        }
    }

    public boolean active() {
        return state == State.PENDING || state == State.ACCEPTED;
    }

    public boolean expired(Instant now) {
        return active() && !now.isBefore(expiresAt);
    }

    /** 卖家接受：PENDING → ACCEPTED，有效期延长到接受时刻 + 2h（默认口径）。 */
    public SecondhandOffer accept(PublicId actorId, Instant now) {
        return accept(actorId, now, ACCEPTED_TTL);
    }

    /**
     * 按租户配置的下单窗口接受（V182）：买家必须在 {@code acceptedTtl} 内下单，过期后报价自动失效、
     * 商品回到可买；同 {@link #request}，接受时刻算死，改配置不回改。
     */
    public SecondhandOffer accept(PublicId actorId, Instant now, Duration acceptedTtl) {
        return accept(actorId, now, acceptedTtl, false);
    }

    public SecondhandOffer accept(PublicId actorId, Instant now, Duration acceptedTtl, boolean exclusive) {
        Objects.requireNonNull(acceptedTtl, "acceptedTtl");
        requirePending(actorId, now);
        return new SecondhandOffer(id, tenantId, listingId, buyerId, sellerId, amount, message, State.ACCEPTED,
                createdAt, now, now.plus(acceptedTtl), now, null, version + 1, exclusive, listingVersion);
    }

    public SecondhandOffer reject(PublicId actorId, Instant now) {
        requirePending(actorId, now);
        return with(State.REJECTED, now, expiresAt, orderId, version + 1, now);
    }

    /** 买家撤销待处理报价，或主动释放已接受的独占窗口。 */
    public SecondhandOffer cancel(PublicId actorId, Instant now) {
        Objects.requireNonNull(now, "now");
        if (!buyerId.equals(actorId)) {
            throw ErrorCode.ACCESS_DENIED.of("只有买家可以撤销还价");
        }
        if (expired(now)) {
            throw ErrorCode.CONFLICT.of("还价已过期");
        }
        if (state != State.PENDING && !(state == State.ACCEPTED && exclusiveReservation)) {
            throw ErrorCode.CONFLICT.of("当前还价状态为 " + state + "，不可撤销");
        }
        return with(State.CANCELLED, now, expiresAt, orderId, version + 1, now);
    }

    /** 下单消费：ACCEPTED 且未过期，由订单服务在同一事务内调用。 */
    public SecondhandOffer consume(PublicId orderId, Instant now) {
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(now, "now");
        if (expired(now)) {
            throw ErrorCode.CONFLICT.of("还价已过期，请重新还价");
        }
        if (state != State.ACCEPTED) {
            throw ErrorCode.CONFLICT.of("还价尚未被卖家接受，不能用于下单");
        }
        if (this.orderId != null) {
            throw ErrorCode.CONFLICT.of("该还价已被订单 " + this.orderId.value() + " 使用");
        }
        return with(State.CONSUMED, now, expiresAt, orderId, version + 1, now);
    }

    public SecondhandOffer expire(Instant now) {
        Objects.requireNonNull(now, "now");
        if (!expired(now)) {
            return this;
        }
        return with(State.EXPIRED, now, expiresAt, orderId, version + 1, respondedAt);
    }

    public SecondhandOffer expireForListingChange(Instant now) {
        if (!active()) throw ErrorCode.CONFLICT.of("只有有效还价可因商品变更而过期");
        return with(State.EXPIRED, now, now, orderId, version + 1, respondedAt);
    }

    private void requirePending(PublicId actorId, Instant now) {
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(now, "now");
        if (!sellerId.equals(actorId)) {
            throw ErrorCode.ACCESS_DENIED.of("只有卖家可以处理还价");
        }
        if (expired(now)) {
            throw ErrorCode.CONFLICT.of("还价已过期");
        }
        if (state != State.PENDING) {
            throw ErrorCode.CONFLICT.of("当前还价状态为 " + state + "，不可重复处理");
        }
    }

    private SecondhandOffer with(State nextState, Instant now, Instant nextExpiresAt, PublicId nextOrderId,
                                 long nextVersion, Instant nextRespondedAt) {
        return new SecondhandOffer(id, tenantId, listingId, buyerId, sellerId, amount, message, nextState,
                createdAt, now, nextExpiresAt, nextRespondedAt, nextOrderId, nextVersion, exclusiveReservation, listingVersion);
    }


}
