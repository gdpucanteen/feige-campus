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
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.application.UserBlockApplicationService;
import com.feige.v2.social.domain.UserBlock;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户拉黑（契约 {@code listBlockedUsers} / {@code setUserBlocked}，V55）。
 *
 * <p>状态设置范式（与 {@code followUser} 同型）：一个 POST 同时表达拉黑与解除，
 * 重复拉黑/解除都是幂等语义。守卫的执行点：私信链 {@code DirectMessageApplicationService}
 * 与评论链 {@code CommentApplicationService}（论坛审查 P2-10）开头（双向静默，
 * 65_006 USER_BLOCKED，文案区分是谁拉的）；本类不做任何判定。
 *
 * <p><b>如实边界</b>：拉黑的可见性效果当前覆盖 DM 禁发与评论面禁言——内容 feed 的
 * 互相不可见不在建模范围，契约 description 与前端都不得宣称"看不到对方帖子"。
 */
@RestController
@RequestMapping("/api/v2")
public class V2UserBlockController {

    private final UserBlockApplicationService blocks;
    private final StudentVerificationApplicationService profiles;

    public V2UserBlockController(UserBlockApplicationService blocks,
                                 StudentVerificationApplicationService profiles) {
        this.blocks = blocks;
        this.profiles = profiles;
    }

    /** 我拉黑的人（ID 倒序游标分页）。 */
    @GetMapping("/users/blocks")
    public UserBlockListView listBlocked(@RequestParam(required = false) String cursor,
                                         @RequestParam(defaultValue = "20") int limit,
                                         HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        ViewerAccess viewer = viewer(actor);
        CursorPage<UserBlock> page = blocks.listMine(viewer, actor.tenantId(), blankToNull(cursor), limit);
        return new UserBlockListView(page.items().stream().map(V2UserBlockController::toView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 拉黑 / 解除拉黑。契约响应码是 200（不是 201）：本路由表达的是"拉黑状态被设成什么"，
     * 重复拉黑返回同一状态，解除同样走这里（幂等，关系不存在也是成功语义）。
     */
    @PostMapping("/users/blocks")
    public UserBlockStateView setUserBlocked(@RequestBody @Valid UserBlockRequest body,
                                             HttpServletRequest request) {
        SocialCommandContext ctx = commandContext(request);
        PublicId target = body.targetUserId();
        if (body.blocked()) {
            UserBlock block = blocks.block(ctx, target);
            return new UserBlockStateView(target.value(), true, block.createdAt());
        }
        blocks.unblock(ctx, target);
        return new UserBlockStateView(target.value(), false, null);
    }

    // ------------------------------------------------------------------ 契约形状

    /** 契约 {@code UserBlockRequest}：两个字段都必填。 */
    public record UserBlockRequest(@NotNull PublicId targetUserId, @NotNull Boolean blocked) {
    }

    /** 契约 {@code UserBlockListResponse}。 */
    public record UserBlockListView(List<UserBlockView> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code UserBlock}。{@code handle} 不返回：别名解析另有出口，列表页自渲染首字头像。 */
    public record UserBlockView(String userId, Instant blockedAt) {
    }

    /** 契约 {@code UserBlockState}。 */
    public record UserBlockStateView(String targetUserId, boolean blocked, Instant blockedAt) {
    }

    // ------------------------------------------------------------------ 私有

    private SocialCommandContext commandContext(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("拉黑写操作必须携带 Idempotency-Key 头");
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

    private static UserBlockView toView(UserBlock block) {
        return new UserBlockView(block.blockedId().value(), block.createdAt());
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }
}
