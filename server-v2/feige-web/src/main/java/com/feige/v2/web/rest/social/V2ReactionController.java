package com.feige.v2.web.rest.social;

import java.time.Instant;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.ReactionApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 表态（契约 {@code createReaction} / {@code deleteReaction}）。
 *
 * <p>"读得到才做得到"、租户一致性、幂等重放、通知扇出全部由 {@link ReactionApplicationService} 裁决；
 * 本类只组装服务端上下文并把事实翻成契约形状。
 *
 * <p><b>策略版本口径</b>：与 {@code V2CommentController} 同一处——{@code ViewerAccess} /
 * {@code SocialCommandContext} 的 {@code policyVersion} 取
 * {@code StudentVerificationApplicationService#snapshotFor} 返回的快照版本。它与内容侧
 * {@code ContentAccessPolicy.policyOf(tenantId).policyVersion()} 读的是同一行
 * {@code school_access_policy}，因此表态与读取用的是同一个策略版本。
 *
 * <p><b>枚举取值域收窄到契约</b>：领域 {@code ReactionKind} 还有 THANKS / FAVORITE / REPOST / REPORT，
 * {@code ReactionTargetType} 还有 USER，而契约的 {@code Reaction.kind} 只有五个公开计数档位、
 * {@code targetType} 只有 CONTENT / COMMENT。直接把领域枚举放进 DTO 会让本路由变成
 * "绕过收藏夹入口去写 FAVORITE 事实"的后门（FAVORITE 需要 folderId，{@code react(..., null)}
 * 会在构造期被 {@code ReactionKind#requireFolderConsistency} 拒掉，但报出来的是 400 而不是"入口不对"）。
 * 因此这里按契约声明本路由自己的枚举并 1:1 映射，收藏请走 {@code /api/v2/favorites/folders/{id}/items}。
 */
@RestController
@RequestMapping("/api/v2")
public class V2ReactionController {

    private final ReactionApplicationService reactions;
    private final com.feige.v2.social.application.ReactionDisplayAdjustmentApplicationService adjustments;
    private final StudentVerificationApplicationService profiles;

    public V2ReactionController(ReactionApplicationService reactions,
            com.feige.v2.social.application.ReactionDisplayAdjustmentApplicationService adjustments,
            StudentVerificationApplicationService profiles) {
        this.reactions = reactions;
        this.adjustments = adjustments;
        this.profiles = profiles;
    }

    @PostMapping("/reactions")
    @ResponseStatus(HttpStatus.CREATED)
    public ReactionView createReaction(@RequestBody @Valid ReactionCreateRequest body, HttpServletRequest request) {
        SocialCommandContext ctx = commandContext(request);
        ReactionApplicationService.ReactionFactView fact = reactions.apply(ctx, body.targetId(),
                body.targetType().toDomain(), body.kind().toDomain());
        var aggregate = adjustments.get(ctx.tenantId(), body.targetType().toDomain(), body.targetId());
        return new ReactionView(fact.reactionId().value(), fact.targetType().name(), fact.targetId().value(),
                fact.kind().name(), fact.totalCounter(), aggregate.actualReactionCount(), aggregate.reactionCount(),
                fact.createdAt());
    }

    /**
     * 撤回表态。契约响应是 204 且没有错误分支里的 409：撤回的<em>后置条件</em>是"该事实上不再有我的
     * 生效表态"，领域侧对"事实不存在/不属于你"抛 404，对"并发撤完了"返回 false——两者都不需要交付层
     * 再判一次，一律 204 才符合幂等语义（客户端重试同一个 Idempotency-Key 不会看到状态漂移）。
     */
    @DeleteMapping("/reactions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteReaction(@PathVariable String id, HttpServletRequest request) {
        SocialCommandContext ctx = commandContext(request);
        reactions.cancelById(ctx, requireId(id));
    }

    /**
     * 互动明细（契约 {@code listReactionActors}）：目标作者查看"谁赞过"。
     *
     * <p>授权裁决（作者可见、403/404 分口、租户一致）在服务内；本出口只投影。
     * {@code kind} 缺席 = 不分档全量；handle 是身份快照当时值，注销为 null（客户端渲染"已注销"）。
     * GET 不要求幂等头，读取用现造键（与通知列表同口径）。
     */
    @GetMapping("/reactions/{targetType}/{targetId}/actors")
    public ReactionActorPage listReactionActors(@PathVariable TargetType targetType,
                                                @PathVariable String targetId,
                                                @RequestParam(required = false) Kind kind,
                                                @RequestParam(required = false) String cursor,
                                                @RequestParam(defaultValue = "20") int limit,
                                                HttpServletRequest request) {
        SocialCommandContext ctx = readContext(request);
        int bounded = Math.max(1, Math.min(limit, 100));
        var page = reactions.pageOfActors(ctx, targetType.toDomain(), requireId(targetId),
                kind == null ? null : kind.toDomain(), cursor, bounded);
        return new ReactionActorPage(page.items().stream().map(V2ReactionController::toActorWire).toList(),
                page.nextCursor(), page.hasMore());
    }

    private static ReactionActor toActorWire(ReactionApplicationService.ReactionActorView view) {
        return new ReactionActor(view.actorId().value(), view.kind().name(), view.handle(), view.createdAt());
    }

    /** 契约 {@code ReactionActor}：操作者 + 档位 + 展示名（注销/缺失为 null）+ 时刻。 */
    public record ReactionActor(String actorId, String kind, String handle, Instant createdAt) {
    }

    /** 契约 {@code ReactionActorPage}：游标分页三元组。 */
    public record ReactionActorPage(java.util.List<ReactionActor> items, String nextCursor, boolean hasMore) {
    }

    // ------------------------------------------------------------------ 契约形状

    /** 契约 {@code ReactionCreateRequest}：三个字段全部必填，未声明字段被 fail-on-unknown-properties 拒收。 */
    public record ReactionCreateRequest(@NotNull TargetType targetType, @NotNull PublicId targetId,
                                        @NotNull Kind kind) {
    }

    /** 契约 {@code Reaction}。{@code created}（幂等重放标志）是领域内部事实，契约里没有它。 */
    public record ReactionView(String id, String targetType, String targetId, String kind, Long totalCounter,
                               Long actualReactionCount, Long reactionCount, Instant createdAt) {
    }

    /** 契约 {@code Reaction.targetType} 取值域。 */
    public enum TargetType {
        CONTENT, COMMENT;

        ReactionTargetType toDomain() {
            return ReactionTargetType.valueOf(name());
        }
    }

    /** 契约 {@code Reaction.kind} 取值域（五个公开计数档位）。 */
    public enum Kind {
        LIKE, AGREE, INSIGHTFUL, FUNNY, SAD;

        ReactionKind toDomain() {
            return ReactionKind.valueOf(name());
        }
    }

    // ------------------------------------------------------------------ 私有

    private SocialCommandContext commandContext(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("表态写操作必须携带 Idempotency-Key 头");
        }
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        return new SocialCommandContext(actor, snapshot.status(), snapshot.verificationSchoolId(), key,
                snapshot.policyVersion(), TraceIdFilter.of(request));
    }

    /** GET 读上下文：幂等键缺失时现造（读路径无写事实，与通知列表同口径）。 */
    private SocialCommandContext readContext(HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        IdempotencyKey effective = key == null
                ? IdempotencyKey.of(com.feige.v2.kernel.id.PublicId.random().value())
                : key;
        ActiveTenant actor = V2Requests.tenant(request);
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        return new SocialCommandContext(actor, snapshot.status(), snapshot.verificationSchoolId(), effective,
                snapshot.policyVersion(), TraceIdFilter.of(request));
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
