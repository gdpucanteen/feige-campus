package com.feige.v2.commerce.application;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandRating;
import com.feige.v2.commerce.domain.errand.ErrandRating.RaterRole;
import com.feige.v2.commerce.port.ErrandRatingRepository;
import com.feige.v2.commerce.port.ErrandRatingRepository.OrderFacts;
import com.feige.v2.commerce.port.ErrandRatingRepository.RateeSummary;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.commerce.port.SensitiveWordScanPort;

/**
 * 跑腿订单双向评价应用服务（P0-1）。
 *
 * <p>规则：
 * <ul>
 *   <li>只有订单参与方（发单人/接单骑手）可评；仅完结态（COMPLETED_*）可评；
 *       评价窗口 = 完结后 7 天，越窗 409；</li>
 *   <li>一人一单一次：唯一键 (order_id, rater_account_id)，重复 409；幂等键回放由幂等表语义兜底；</li>
 *   <li>comment 过租户敏感词词表（复用 DM R-82 端口；fail-safe 方向=少过滤，端口缺席不阻断）；</li>
 *   <li>互不可见：对方评价在"自己也提交"或"窗口关闭"之前不下发（防报复差评）；管理端不受限。</li>
 * </ul>
 */
public class ErrandRatingService {

    private com.feige.v2.contracts.access.ActionDecisionPort actionDecisions;

    public void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        this.actionDecisions = Objects.requireNonNull(actionDecisions, "actionDecisions");
    }

    /** 评价窗口：完结后 7 天（与自动完结/售后期衔接；拍板项 PM-7，调整走常量+配置中心后续批次）。 */
    public static final Duration RATING_WINDOW = Duration.ofDays(7);

    /** 评价读视图：mine 恒可见；counterpart 受互不可见策略（hidden=true 时为 null）。 */
    public record RatingView(ErrandRating mine, ErrandRating counterpart, boolean counterpartHidden,
                             Instant windowEndsAt, boolean windowClosed) {
    }

    private final ErrandRatingRepository ratings;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;
    private final SensitiveWordScanPort sensitiveWords;

    public ErrandRatingService(ErrandRatingRepository ratings, TimeProvider time, UnitOfWork unitOfWork,
                               SensitiveWordScanPort sensitiveWords) {
        this.ratings = Objects.requireNonNull(ratings, "ratings");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.sensitiveWords = sensitiveWords; // 可选端口：缺席 = 不扫（与 DM R-82 同语义）
    }

    /** 提交评价：完结态 + 窗口内 + 参与方身份；一人一单一次。 */
    public ErrandRating submit(ActiveTenant actor, PublicId orderId, int stars, List<String> tags, String comment) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(orderId, "orderId");
        OrderFacts facts = orderFacts(actor.tenantId(), orderId);
        requireParticipant(actor, facts);
        Instant now = time.now();
        if (!facts.completed()) {
            throw ErrorCode.CONFLICT.of("只有完结订单可以评价");
        }
        if (facts.completedAt() == null) {
            throw ErrorCode.CONFLICT.of("订单缺少完成时间，暂不可评价");
        }
        // 窗口基准是完成时刻，不是 updated_at：后者会被争议/救援扫描刷新而无限续期。
        Instant windowEnd = facts.completedAt().plus(RATING_WINDOW);
        if (now.isAfter(windowEnd)) {
            throw ErrorCode.CONFLICT.of("评价窗口已关闭（完结后 7 天）");
        }
        if (comment != null && sensitiveWords != null) {
            if (sensitiveWords.firstHit(actor.tenantId(), comment).isPresent()) {
                throw ErrorCode.VALIDATION_FAILED.of("评价内容包含违规词汇，请修改后重试");
            }
        }
        RaterRole role;
        PublicId ratee;
        if (facts.requesterId().equals(actor.actorId())) {
            if (facts.riderId() == null) {
                throw ErrorCode.CONFLICT.of("该订单没有接单骑手，无法评价");
            }
            role = RaterRole.POSTER;
            ratee = facts.riderId();
        } else {
            role = RaterRole.RIDER;
            ratee = facts.requesterId();
        }
        if (actionDecisions != null) actionDecisions.require(actor, orderId, ratee,
                com.feige.v2.contracts.access.BusinessAction.ERRAND_RATING_CREATE);
        ErrandRating rating = new ErrandRating(PublicId.random(), actor.tenantId(), orderId,
                actor.actorId(), ratee, role, stars, tags, comment, now);
        boolean inserted = unitOfWork.inTransaction(() -> ratings.insert(rating));
        if (!inserted) {
            throw ErrorCode.CONFLICT.of("该订单已评价过，不能重复提交");
        }
        return rating;
    }

    /** 参与方读：自己的评价恒可见；对方的评价受互不可见策略。 */
    public RatingView viewForParticipant(ActiveTenant actor, PublicId orderId) {
        Objects.requireNonNull(actor, "actor");
        OrderFacts facts = orderFacts(actor.tenantId(), orderId);
        requireParticipant(actor, facts);
        List<ErrandRating> all = ratings.findForOrder(actor.tenantId(), orderId);
        ErrandRating mine = all.stream()
                .filter(r -> r.raterAccountId().equals(actor.actorId())).findFirst().orElse(null);
        ErrandRating counterpart = all.stream()
                .filter(r -> !r.raterAccountId().equals(actor.actorId())).findFirst().orElse(null);
        Instant windowEnd = facts.completedAt() == null ? null : facts.completedAt().plus(RATING_WINDOW);
        boolean windowClosed = windowEnd == null || time.now().isAfter(windowEnd);
        // 互不可见：对方评价只有在"我也已提交"或"窗口关闭"后才可见（防报复差评）
        boolean counterpartHidden = counterpart != null && mine == null && !windowClosed;
        return new RatingView(mine, counterpartHidden ? null : counterpart, counterpartHidden, windowEnd,
                windowClosed);
    }

    /** 管理端读：双方评价恒可见（裁决与客诉依据），不受互不可见限制。 */
    public List<ErrandRating> adminView(long tenantId, PublicId orderId) {
        return ratings.findForOrder(tenantId, orderId);
    }

    public List<ErrandRating> adminView(long tenantId, PublicId orderId, boolean includeComment) {
        return ratings.adminView(tenantId, orderId, includeComment);
    }

    /** 骑手/发单人聚合分（万分比）：抢单广场展示与后续排序的数据源。 */
    public RateeSummary rateeSummary(long tenantId, PublicId rateeAccountId) {
        return Optional.ofNullable(rateeAccountId)
                .map(id -> ratings.rateeSummary(tenantId, id))
                .orElse(RateeSummary.empty());
    }

    // ------------------------------------------------------------------ 内部

    private OrderFacts orderFacts(long tenantId, PublicId orderId) {
        return ratings.findOrderFacts(tenantId, orderId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("订单不存在: " + orderId));
    }

    private void requireParticipant(ActiveTenant actor, OrderFacts facts) {
        if (actor.tenantId() != facts.tenantId()) {
            throw ErrorCode.TENANT_MISMATCH.of("订单不在当前学校租户内");
        }
        boolean poster = facts.requesterId().equals(actor.actorId());
        boolean rider = facts.riderId() != null && facts.riderId().equals(actor.actorId());
        if (!poster && !rider) {
            throw ErrorCode.ACCESS_DENIED.of("只有发单人或接单骑手可以访问该订单的评价");
        }
    }
}
