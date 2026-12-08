package com.feige.v2.social.application;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.domain.Comment;
import com.feige.v2.social.domain.CommentPin;
import com.feige.v2.social.domain.CommentStatus;
import com.feige.v2.social.port.CommentPinRepository;
import com.feige.v2.social.port.CommentRepository;
import com.feige.v2.social.port.CommentPinLifecyclePort;
import com.feige.v2.social.port.ContentAccessQueryPort;
import com.feige.v2.social.port.IdempotentCommandRepository;

/** 自助/管理评论置顶。变更、幂等回执和 append-only 事件共用事务。 */
public final class CommentPinApplicationService implements CommentPinLifecyclePort {
    private final CommentPinRepository pins;
    private final CommentRepository comments;
    private final ContentAccessQueryPort contents;
    private final IdempotentCommandRepository idempotency;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;
    private volatile V2Metrics metrics = V2Metrics.noop();

    public CommentPinApplicationService(CommentPinRepository pins, CommentRepository comments,
            ContentAccessQueryPort contents, IdempotentCommandRepository idempotency,
            UnitOfWork unitOfWork, TimeProvider time) {
        this.pins = Objects.requireNonNull(pins); this.comments = Objects.requireNonNull(comments);
        this.contents = Objects.requireNonNull(contents); this.idempotency = Objects.requireNonNull(idempotency);
        this.unitOfWork = Objects.requireNonNull(unitOfWork); this.time = Objects.requireNonNull(time);
    }
    public void setMetrics(V2Metrics metrics) { this.metrics = metrics == null ? V2Metrics.noop() : metrics; }
    public PinCommandResult pinByAuthor(SocialCommandContext ctx, PublicId contentId, PublicId commentId) {
        return apply(ctx, contentId, commentId, CommentPin.Source.AUTHOR, true);
    }
    public PinCommandResult unpinByAuthor(SocialCommandContext ctx, PublicId contentId, PublicId commentId) {
        return apply(ctx, contentId, commentId, CommentPin.Source.AUTHOR, false);
    }
    public PinCommandResult pinByAdmin(SocialCommandContext ctx, PublicId contentId, PublicId commentId) {
        requireAdmin(ctx); return apply(ctx, contentId, commentId, CommentPin.Source.ADMIN, true);
    }
    public PinCommandResult unpinByAdmin(SocialCommandContext ctx, PublicId contentId, PublicId commentId) {
        requireAdmin(ctx); return apply(ctx, contentId, commentId, CommentPin.Source.ADMIN, false);
    }
    private PinCommandResult apply(SocialCommandContext ctx, PublicId contentId, PublicId commentId,
                                       CommentPin.Source source, boolean pin) {
        String action = "comment-pin:" + source + ':' + (pin ? "pin:" : "unpin:") + contentId.value() + ':' + commentId.value();
        String key = ctx.scopedKey(action);
        try {
            PinCommandResult result = unitOfWork.inTransaction(() -> {
            IdempotentCommandRepository.State state = idempotency.start(key, ctx.actorId(), action);
            idempotency.requireProceed(state);
            if (state == IdempotentCommandRepository.State.REPLAY) {
                String storedResult = idempotency.existingResult(key).orElse("none");
                if (storedResult.equals("none")) return new PinCommandResult(Optional.empty(), true);
                PublicId replayedComment = PublicId.parse(storedResult);
                Optional<CommentPin> replayed = pins.findByContent(ctx.tenantId(), contentId).stream()
                        .filter(p -> p.source() == source && p.commentId().equals(replayedComment)).findFirst();
                return new PinCommandResult(replayed, true);
            }
            try {
                if (!pins.lockThread(ctx.tenantId(), contentId)) throw notFound();
                Comment comment = comments.findById(commentId).orElseThrow(CommentPinApplicationService::notFound);
                if (comment.tenantId() != ctx.tenantId() || !comment.contentId().equals(contentId)) throw notFound();
                if (pin && (comment.status() != CommentStatus.VISIBLE || comment.anonymous()))
                    throw ErrorCode.CONFLICT.of("不可置顶已隐藏或匿名的评论");
                if (source == CommentPin.Source.AUTHOR) {
                    PublicId owner = contents.authorOf(ctx.tenantId(), contentId).orElseThrow(CommentPinApplicationService::notFound);
                    if (!owner.equals(ctx.actorId()) || !comment.authorId().equals(ctx.actorId()))
                        throw ErrorCode.ACCESS_DENIED.of("只有帖子作者可以置顶自己发布的评论");
                }
                CommentPin current = pins.findByContent(ctx.tenantId(), contentId).stream()
                        .filter(p -> p.source() == source).findFirst().orElse(null);
                if (pin && (current == null || !current.commentId().equals(commentId))) {
                    long revision = current == null ? 1 : Math.addExact(current.revision(), 1);
                    CommentPin next = new CommentPin(ctx.tenantId(), contentId, commentId, source,
                            ctx.actorId(), revision, time.now());
                    pins.save(next, current == null ? 0 : current.revision());
                    event(ctx, next, current == null ? "PIN" : "REPLACE");
                    current = next;
                } else if (!pin && current != null && current.commentId().equals(commentId)) {
                    pins.remove(ctx.tenantId(), contentId, source, current.revision());
                    event(ctx, current, "UNPIN"); current = null;
                }
                idempotency.complete(key, current == null ? "none" : current.commentId().value());
                return new PinCommandResult(Optional.ofNullable(current), false);
            } catch (RuntimeException failure) {
                idempotency.abandon(key); throw failure;
            }
            });
            emitMetric(source, pin ? "PIN" : "UNPIN", "success");
            return result;
        } catch (V2Exception failure) {
            String outcome = failure.errorCode() == ErrorCode.OPTIMISTIC_LOCK_CONFLICT
                    || failure.errorCode() == ErrorCode.CONFLICT ? "conflict" : "failure";
            emitMetric(source, pin ? "PIN" : "UNPIN", outcome);
            throw failure;
        } catch (RuntimeException failure) {
            emitMetric(source, pin ? "PIN" : "UNPIN", "failure");
            throw failure;
        }
    }
    public Optional<CommentPin> effectivePin(long tenantId, PublicId contentId) {
        return pins.findByContent(tenantId, contentId).stream()
                .filter(p -> comments.findById(p.commentId()).filter(c -> c.tenantId() == tenantId
                        && c.contentId().equals(contentId) && c.status() == CommentStatus.VISIBLE
                        && !c.anonymous()).isPresent())
                .sorted(java.util.Comparator.comparing(p -> p.source() == CommentPin.Source.ADMIN ? 0 : 1)).findFirst();
    }

    /** 允许交付层区分首次成功与幂等重放，避免为同一个管理命令重复写操作审计。 */
    public record PinCommandResult(Optional<CommentPin> pin, boolean replayed) {
        public PinCommandResult { Objects.requireNonNull(pin, "pin"); }
    }

    private void emitMetric(CommentPin.Source source, String action, String outcome) {
        try { metrics.commentPin(source.name(), action, outcome); }
        catch (RuntimeException ignored) { /* metrics are best-effort and cannot change command outcome */ }
    }
    @Override public void deactivateForComment(long tenantId, PublicId contentId, PublicId commentId,
                                     String cause, PublicId actorId) {
        if (!pins.lockThread(tenantId, contentId)) return;
        for (CommentPin pin : pins.findByContent(tenantId, contentId)) if (pin.commentId().equals(commentId)) {
            pins.remove(tenantId, contentId, pin.source(), pin.revision());
            pins.append(new CommentPinRepository.PinEvent(PublicId.random(), tenantId, contentId, commentId,
                    pin.source(), "DEACTIVATE_" + cause, actorId, time.now()));
            emitMetric(pin.source(), "DEACTIVATE", "success");
        }
    }
    public List<CommentPin> statesByContent(long tenantId, PublicId contentId) { return pins.findByContent(tenantId, contentId); }
    private void event(SocialCommandContext ctx, CommentPin pin, String action) {
        pins.append(new CommentPinRepository.PinEvent(PublicId.random(), ctx.tenantId(), pin.contentId(),
                pin.commentId(), pin.source(), action, ctx.actorId(), time.now()));
    }
    private static void requireAdmin(SocialCommandContext ctx) {
        if (ctx.role() != ActorRole.MODERATOR && !ctx.role().schoolAdministrator()) throw ErrorCode.ACCESS_DENIED.of("需要评论治理权限");
    }
    private static V2Exception notFound() { return ErrorCode.RESOURCE_NOT_FOUND.of("评论或帖子不存在"); }
}

