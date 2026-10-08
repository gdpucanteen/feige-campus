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
import com.feige.v2.social.application.UserRestrictApplicationService;
import com.feige.v2.social.domain.UserRestrict;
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
 * 用户限制（契约 {@code listUserRestricts} / {@code setUserRestricted}，V68，DM 作用域 v1）。
 *
 * <p>状态设置范式（与拉黑同型）：一个 POST 同时表达限制与解除，双向幂等。
 * 执行点全部静默单向（收件方向过滤 / 不自动接受 / 不推送通知，见
 * {@link UserRestrictApplicationService}），对方不会收到任何提示；
 * 本类不做任何判定。
 *
 * <p><b>如实边界</b>：限制的可见性效果当前只有 DM 收件方向——评论需批准、
 * 提及拒绝等站内全域效果不在本批建模，契约 description 与前端都不得宣称。
 */
@RestController
@RequestMapping("/api/v2")
public class V2UserRestrictController {

    private final UserRestrictApplicationService restricts;
    private final StudentVerificationApplicationService profiles;

    public V2UserRestrictController(UserRestrictApplicationService restricts,
                                    StudentVerificationApplicationService profiles) {
        this.restricts = restricts;
        this.profiles = profiles;
    }

    /** 我限制的人（ID 倒序游标分页）。 */
    @GetMapping("/users/restricts")
    public UserRestrictListView listRestricted(@RequestParam(required = false) String cursor,
                                               @RequestParam(defaultValue = "20") int limit,
                                               HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        ViewerAccess viewer = viewer(actor);
        CursorPage<UserRestrict> page = restricts.listMine(viewer, actor.tenantId(), blankToNull(cursor), limit);
        return new UserRestrictListView(page.items().stream().map(V2UserRestrictController::toView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 限制 / 取消限制。契约响应码是 200（不是 201）：本路由表达的是"限制状态被设成什么"，
     * 重复限制返回同一状态，解除同样走这里（幂等，关系不存在也是成功语义）。
     */
    @PostMapping("/users/restricts")
    public UserRestrictStateView setUserRestricted(@RequestBody @Valid UserRestrictRequest body,
                                                   HttpServletRequest request) {
        SocialCommandContext ctx = commandContext(request);
        PublicId target = body.targetUserId();
        if (body.restricted()) {
            UserRestrict restrict = restricts.restrict(ctx, target);
            return new UserRestrictStateView(target.value(), true, restrict.createdAt());
        }
        restricts.unrestrict(ctx, target);
        return new UserRestrictStateView(target.value(), false, null);
    }

    // ------------------------------------------------------------------ 契约形状

    /** 契约 {@code UserRestrictRequest}：两个字段都必填。 */
    public record UserRestrictRequest(@NotNull PublicId targetUserId, @NotNull Boolean restricted) {
    }

    /** 契约 {@code UserRestrictListResponse}。 */
    public record UserRestrictListView(List<UserRestrictView> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code UserRestrict}。handle 不返回：别名解析另有出口，列表页自渲染首字头像。 */
    public record UserRestrictView(String userId, Instant restrictedAt) {
    }

    /** 契约 {@code UserRestrictState}。 */
    public record UserRestrictStateView(String targetUserId, boolean restricted, Instant restrictedAt) {
    }

    // ------------------------------------------------------------------ 私有

    private SocialCommandContext commandContext(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("限制写操作必须携带 Idempotency-Key 头");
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

    private static UserRestrictView toView(UserRestrict restrict) {
        return new UserRestrictView(restrict.restrictedId().value(), restrict.createdAt());
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }
}
