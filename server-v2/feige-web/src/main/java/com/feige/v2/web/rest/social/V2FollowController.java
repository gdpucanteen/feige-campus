package com.feige.v2.web.rest.social;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.application.FollowApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 关注关系（契约 {@code listFollows} / {@code followUser}）。
 *
 * <p>主页是否可见、 follower 自己的隐私是否允许被列出、"不允许关注该用户"、重复关注的幂等语义
 * 全部在 {@link FollowApplicationService} 与 {@code UserProfilePrivacyPort} 内裁决。
 * 本类<b>不</b>捕获这些异常再翻成空列表：关注列表本身就是被隐私策略保护的信息，
 * "看不见"与"没有"必须区分得开，唯一出口是 {@code RestErrorHandler}。
 *
 * <p><b>策略版本口径</b>：与 {@code V2CommentController} 一致，{@code ViewerAccess} 的
 * {@code policyVersion} 取 {@code StudentVerificationApplicationService#snapshotFor} 的快照版本
 * （与内容侧 {@code ContentAccessPolicy.policyOf} 读同一行 {@code school_access_policy}）。
 *
 * <p>{@code SocialCommandContext} 的构造需要它，读者快照也需要它，两者必须同源，否则
 * "写时用 v7 判定、读时用 v5 展示"会让关注列表与关注按钮的状态互相矛盾。
 */
@RestController
@RequestMapping("/api/v2")
public class V2FollowController {

    private final FollowApplicationService follows;
    private final StudentVerificationApplicationService profiles;

    public V2FollowController(FollowApplicationService follows, StudentVerificationApplicationService profiles) {
        this.follows = follows;
        this.profiles = profiles;
    }

    /**
     * 关注 / 粉丝列表。
     *
     * <p>{@code userId} 缺省时按契约语义取"当前用户"——这里只是补一个查询参数的默认值，
     * 真正的隐私判定仍以服务端签发的读者身份为准（{@code entries} 内部对 target 与每个候选者各判一次）。
     */
    @GetMapping("/follows")
    public FollowListView listFollows(@RequestParam(required = false) String cursor,
                                      @RequestParam(defaultValue = "20") int limit,
                                      @RequestParam(defaultValue = "FOLLOWING") Relation relation,
                                      @RequestParam(required = false) String userId,
                                      HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        ViewerAccess viewer = viewer(actor);
        PublicId target = userId == null || userId.isBlank() ? actor.actorId() : requireId(userId, "userId");
        FollowApplicationService.FollowListResult page =
                follows.entries(viewer, target, relation == Relation.FOLLOWERS, blankToNull(cursor), limit);
        return new FollowListView(page.items().stream().map(V2FollowController::toView).toList(),
                page.nextCursor(), page.hasMore(), page.total());
    }

    /**
     * 关注或取消关注。契约响应码是 200（不是 201）：本路由表达的是"关系状态被设成什么"，
     * 重复关注返回同一状态，取关同样走这里。
     */
    @PostMapping("/follows")
    public FollowStateView followUser(@RequestBody @Valid FollowRequest body, HttpServletRequest request) {
        FollowApplicationService.FollowStateView state =
                follows.setFollow(commandContext(request), body.targetUserId(), body.follow());
        return new FollowStateView(state.targetUserId().value(), state.following(), state.followedAt());
    }

    /**
     * 契约 {@code getUserRelationship}：读者 → 目标用户的关注聚合
     * （通知行/会话名片卡"关注"按钮初始态、互关文案与真实粉丝数）。无副作用读。
     */
    @GetMapping("/users/{id}/relationship")
    public RelationshipView relationship(@PathVariable("id") String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        ViewerAccess viewer = viewer(actor);
        PublicId target = requireId(id, "id");
        FollowApplicationService.RelationshipView relationship = follows.relationship(viewer, target);
        return new RelationshipView(relationship.targetUserId().value(), relationship.following(),
                relationship.followedBy(), relationship.mutualFollow(), relationship.followersCount());
    }

    // ------------------------------------------------------------------ 契约形状

    /** 契约 {@code FollowRequest}：两个字段都必填。 */
    public record FollowRequest(@NotNull PublicId targetUserId, @NotNull Boolean follow) {
    }

    /**
     * 契约 {@code FollowListResponse}。{@code total} 是关系的真实总数（论坛 P3-8），
     * 与 {@code items.size()} 不同：隐私不可见的人不进 items，但关系存在、仍计入 total。
     */
    public record FollowListView(List<FollowView> items, String nextCursor, boolean hasMore, long total) {
    }

    /**
     * 契约 {@code Follow}。{@code avatarUrl} 不返回：{@code FollowEntry} 只有 handle 与认证状态，
     * 账号聚合不持有头像，与其在出口处拼一个占位 URL，不如等头像事实落地。
     * {@code viewerFollows} 是查看者的真实关注态（粉丝列表「回关/已关注」初始状态），
     * 由 {@code entries} 在领域层随列表批量判定，出口不补查。
     */
    public record FollowView(String userId, String handle, String verification, Instant followedAt,
                             boolean viewerFollows) {
    }

    /** 契约 {@code FollowState}。 */
    public record FollowStateView(String targetUserId, boolean following, Instant followedAt) {
    }

    /** 契约 {@code UserRelationship}。 */
    public record RelationshipView(String targetUserId, boolean following, boolean followedBy,
                                   boolean mutualFollow, long followersCount) {
    }

    /** 契约 {@code relation} 查询参数：FOLLOWING=我关注的人，FOLLOWERS=关注我的人。 */
    public enum Relation {
        FOLLOWING, FOLLOWERS
    }

    // ------------------------------------------------------------------ 私有

    private SocialCommandContext commandContext(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("关注写操作必须携带 Idempotency-Key 头");
        }
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        return new SocialCommandContext(actor, snapshot.status(), snapshot.verificationSchoolId(), key,
                snapshot.policyVersion(), TraceIdFilter.of(request));
    }

    private ViewerAccess viewer(ActiveTenant actor) {
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        return new ViewerAccess(actor.actorId(), actor.role(), actor.tenantId(), snapshot.status(),
                snapshot.verificationSchoolId(), snapshot.policyVersion(), actor.viewScope());
    }

    private static FollowView toView(FollowApplicationService.FollowEntry entry) {
        return new FollowView(entry.userId().value(), entry.handle(), entry.verification().name(),
                entry.followedAt(), entry.viewerFollows());
    }

    private static PublicId requireId(String raw, String field) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of(field + " 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }
}
