package com.feige.v2.commerce.application;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.TradeDeadlineSource;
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
    /**
     * 评价窗口热供值（2026-11-14）。未接线（单测/纯领域上下文）时回落
     * {@link TradeDeadlineSource#DEFAULT_RATING_WINDOW}（15 天），与键默认同值；空表示不设限。
     */
    private final TradeDeadlineSource deadlines;
    private volatile com.feige.v2.contracts.access.ActionDecisionPort actionDecisions;

    public void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        this.actionDecisions = Objects.requireNonNull(actionDecisions, "actionDecisions");
    }
    private java.util.function.LongFunction<Integer> commentLimit = tenantId -> SecondhandTransactionRating.COMMENT_MAX_LENGTH;

    public void setCommentLimit(java.util.function.LongFunction<Integer> commentLimit) {
        this.commentLimit = java.util.Objects.requireNonNull(commentLimit, "commentLimit");
    }

    public SecondhandTransactionRatingApplicationService(SecondhandTransactionRatingRepository ratings,
                                                         TimeProvider time) {
        this(ratings, time, null);
    }

    public SecondhandTransactionRatingApplicationService(SecondhandTransactionRatingRepository ratings,
                                                         TimeProvider time,
                                                         TradeDeadlineSource deadlines) {
        this.ratings = Objects.requireNonNull(ratings, "ratings");
        this.time = Objects.requireNonNull(time, "time");
        this.deadlines = deadlines;
    }

    /** 本单的评价截止时刻：完结时刻 + 当前窗口；未完结点或窗口关闭（0=不限）时为空。 */
    public java.util.Optional<Instant> ratingDeadline(PublicId orderId, Instant completedAt) {
        if (completedAt == null) {
            return java.util.Optional.empty();
        }
        java.util.Optional<Duration> window = deadlines == null
                ? java.util.Optional.of(TradeDeadlineSource.DEFAULT_RATING_WINDOW)
                : deadlines.ratingWindow();
        return window.map(completedAt::plus);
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
        // 评价窗口（2026-11-14）：完结 N 天内可评，0 天 = 不设限。窗口空值时**不能**当成"立即禁止"，
        // 那是本口唯一一个反义用法——空表示放开。已过点由端点明确拒绝，不靠前端藏入口。
        java.util.Optional<Instant> deadline = ratingDeadline(order.orderId(), order.completedAt());
        if (deadline.isPresent() && !time.now().isBefore(deadline.get())) {
            throw ErrorCode.CONFLICT.of("Rating window has closed at " + deadline.get());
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

        if (actionDecisions != null) {
            actionDecisions.require(actor, order.orderId(), ratee,
                    com.feige.v2.contracts.access.BusinessAction.SECONDHAND_RATING_CREATE);
        }

        int maxComment = commentLimit.apply(actor.tenantId());
        Invariant.check(command.comment() == null || command.comment().strip().length() <= maxComment,
                ErrorCode.VALIDATION_FAILED, "评价内容最多 " + maxComment + " 个字符");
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
