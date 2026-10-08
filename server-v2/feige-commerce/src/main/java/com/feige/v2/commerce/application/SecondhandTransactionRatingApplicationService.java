package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating;
import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating.Dimensions;
import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating.RatedSide;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.port.SecondhandTransactionRatingRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/** Application service for independent ratings on completed secondhand orders. */
public final class SecondhandTransactionRatingApplicationService {

    private final SecondhandTransactionRatingRepository ratings;
    private final TimeProvider time;

    public SecondhandTransactionRatingApplicationService(SecondhandTransactionRatingRepository ratings,
                                                         TimeProvider time) {
        this.ratings = Objects.requireNonNull(ratings, "ratings");
        this.time = Objects.requireNonNull(time, "time");
    }

    public SecondhandTransactionRating rate(ActiveTenant actor, RateCommand command) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        if (actor.role() != ActorRole.STUDENT) {
            throw ErrorCode.ACCESS_DENIED.of("Only student participants may submit secondhand ratings");
        }
        SecondhandTransactionRatingRepository.OrderFacts order = ratings.findOrder(actor.tenantId(), command.orderId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("Order does not exist"));
        if (order.tenantId() != actor.tenantId()) {
            throw ErrorCode.TENANT_MISMATCH.of("Order is outside the active tenant");
        }
        if (order.state() != TradeOrderState.COMPLETED) {
            throw ErrorCode.CONFLICT.of("Only completed orders may be rated");
        }

        PublicId ratee;
        RatedSide side;
        if (order.buyerId().equals(actor.actorId())) {
            ratee = order.sellerId();
            side = RatedSide.BUYER;
        } else if (order.sellerId().equals(actor.actorId())) {
            ratee = order.buyerId();
            side = RatedSide.SELLER;
        } else {
            throw ErrorCode.ACCESS_DENIED.of("Only the buyer or seller may rate this order");
        }

        SecondhandTransactionRating rating = new SecondhandTransactionRating(PublicId.random(), actor.tenantId(),
                order.orderId(), actor.actorId(), ratee, side, command.score(), command.dimensions(), command.comment(),
                time.now());
        if (!ratings.insert(rating)) {
            throw ErrorCode.CONFLICT.of("This participant has already rated the order");
        }
        return rating;
    }

    public List<SecondhandTransactionRating> ratingsForOrder(ActiveTenant actor, PublicId orderId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(orderId, "orderId");
        SecondhandTransactionRatingRepository.OrderFacts order = ratings.findOrder(actor.tenantId(), orderId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("Order does not exist"));
        if (order.tenantId() != actor.tenantId()) {
            throw ErrorCode.TENANT_MISMATCH.of("Order is outside the active tenant");
        }
        if (!order.buyerId().equals(actor.actorId()) && !order.sellerId().equals(actor.actorId())) {
            throw ErrorCode.ACCESS_DENIED.of("Only the buyer or seller may view order ratings");
        }
        return ratings.findForOrder(actor.tenantId(), orderId);
    }

    public record RateCommand(PublicId orderId, int score, Dimensions dimensions, String comment) {
        public RateCommand {
            Objects.requireNonNull(orderId, "orderId");
            Objects.requireNonNull(dimensions, "dimensions");
            if (score < 0 || score > 100) {
                throw ErrorCode.VALIDATION_FAILED.of("score must be within 0..100: " + score);
            }
            if (comment != null) {
                comment = comment.strip();
                if (comment.isEmpty()) {
                    comment = null;
                }
                if (comment != null && comment.length() > SecondhandTransactionRating.COMMENT_MAX_LENGTH) {
                    throw ErrorCode.VALIDATION_FAILED.of("comment must not exceed 500 characters");
                }
            }
        }
    }
}