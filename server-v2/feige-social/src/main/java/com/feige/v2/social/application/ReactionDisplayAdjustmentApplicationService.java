package com.feige.v2.social.application;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.domain.ReactionDisplayAdjustment;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.port.CommentRepository;
import com.feige.v2.social.port.ContentAccessQueryPort;
import com.feige.v2.social.port.ReactionDisplayAdjustmentRepository;
import com.feige.v2.social.port.ReactionRepository;

/** 管理端展示修正：只写运营修正表，不触碰 reaction、通知或积分事实。 */
public final class ReactionDisplayAdjustmentApplicationService {
    private final ReactionDisplayAdjustmentRepository adjustments;
    private final ReactionRepository reactions;
    private final CommentRepository comments;
    private final ContentAccessQueryPort contents;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;
    private volatile V2Metrics metrics = V2Metrics.noop();

    public ReactionDisplayAdjustmentApplicationService(ReactionDisplayAdjustmentRepository adjustments,
            ReactionRepository reactions, CommentRepository comments, ContentAccessQueryPort contents,
            UnitOfWork unitOfWork, TimeProvider time) {
        this.adjustments = Objects.requireNonNull(adjustments); this.reactions = Objects.requireNonNull(reactions);
        this.comments = Objects.requireNonNull(comments); this.contents = Objects.requireNonNull(contents);
        this.unitOfWork = Objects.requireNonNull(unitOfWork); this.time = Objects.requireNonNull(time);
    }

    public void setMetrics(V2Metrics metrics) {
        this.metrics = metrics == null ? V2Metrics.noop() : metrics;
    }

    public AdjustmentView get(long tenantId, ReactionTargetType type, PublicId targetId) {
        requireTarget(tenantId, type, targetId);
        long actual = reactions.publicCount(tenantId, targetId, type);
        ReactionDisplayAdjustment current = adjustments.find(tenantId, type, targetId).orElse(null);
        long delta = current == null ? 0 : current.adjustment();
        long revision = current == null ? 0 : current.revision();
        return new AdjustmentView(actual, delta, display(actual, delta), revision);
    }

    public AdjustmentView adjust(SocialCommandContext ctx, ReactionTargetType type, PublicId targetId,
                                 long adjustment, long expectedRevision) {
        try {
            requireAdmin(ctx);
            AdjustmentView result = unitOfWork.inTransaction(() -> {
                long tenantId = ctx.tenantId();
                requireTarget(tenantId, type, targetId);
                ReactionDisplayAdjustment current = adjustments.find(tenantId, type, targetId).orElse(null);
                long actualRevision = current == null ? 0 : current.revision();
                if (actualRevision != expectedRevision) {
                    throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("展示数已变化，请刷新后重试");
                }
                long actual = reactions.publicCount(tenantId, targetId, type);
                long revision = Math.addExact(expectedRevision, 1);
                ReactionDisplayAdjustment next = new ReactionDisplayAdjustment(tenantId, type, targetId, adjustment,
                        revision, ctx.actorId(), time.now());
                next.displayCount(actual); // range check before persisting
                adjustments.save(next, expectedRevision);
                return new AdjustmentView(actual, adjustment, next.displayCount(actual), revision);
            });
            emitMetric(type, "success");
            return result;
        } catch (V2Exception failure) {
            String outcome = failure.errorCode() == ErrorCode.OPTIMISTIC_LOCK_CONFLICT
                    || failure.errorCode() == ErrorCode.CONFLICT ? "conflict" : "failure";
            emitMetric(type, outcome);
            throw failure;
        } catch (RuntimeException failure) {
            emitMetric(type, "failure");
            throw failure;
        }
    }

    private void emitMetric(ReactionTargetType type, String outcome) {
        try { metrics.reactionDisplayAdjustment(type.name(), outcome); }
        catch (RuntimeException ignored) { /* observability must not turn a committed command into a failed response */ }
    }

    private void requireTarget(long tenantId, ReactionTargetType type, PublicId targetId) {
        boolean belongs = switch (type) {
            case CONTENT -> contents.tenantOf(targetId).filter(id -> id == tenantId).isPresent();
            case COMMENT -> comments.findById(targetId).filter(comment -> comment.tenantId() == tenantId).isPresent();
            case LISTING, COURSE, USER, DIRECT_MESSAGE -> false;
        };
        if (!belongs) throw ErrorCode.RESOURCE_NOT_FOUND.of("互动目标不存在或不属于当前学校");
    }

    private static long display(long actual, long adjustment) {
        try { return Math.max(0, Math.addExact(actual, adjustment)); }
        catch (ArithmeticException ex) { throw ErrorCode.VALIDATION_FAILED.of("调整后的点赞数超出范围"); }
    }
    private static void requireAdmin(SocialCommandContext ctx) {
        if (ctx.role() != ActorRole.MODERATOR && !ctx.role().schoolAdministrator())
            throw ErrorCode.ACCESS_DENIED.of("需要论坛治理权限");
    }
    public record AdjustmentView(long actualReactionCount, long adjustment, long reactionCount, long revision) { }
}
