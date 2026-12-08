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
import com.feige.v2.social.application.FavoriteApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.FavoriteFolder;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 收藏夹（契约 {@code listFavoriteFolders} / {@code createFavoriteFolder} / {@code addFavoriteItem}）。
 *
 * <p>所有者校验、PRIVATE 收藏夹不可被他人（含管理员）读取、条目数量配额、"读得到内容才收藏得了"
 * 全部在 {@link FavoriteApplicationService} 与 {@code FavoriteFolder} 聚合内裁决，本类不重复判断。
 *
 * <p><b>策略版本口径</b>：与 {@code V2CommentController} 一致，{@code ViewerAccess} 与
 * {@code SocialCommandContext} 的 {@code policyVersion} 都取
 * {@code StudentVerificationApplicationService#snapshotFor} 的快照版本（同一张
 * {@code school_access_policy} 的同一行），保证"列收藏夹"和"往里塞一条"看到的是同一个策略版本。
 *
 * <p>本组路由都要求登录（契约全局 {@code security: bearerAuth}）：{@code foldersOf} 对匿名读者抛
 * {@code TENANT_CONTEXT_MISSING}，而 {@link V2Requests#tenant} 在更早的组装阶段就以同一错误码拒绝，
 * 因此交付层不需要（也不应该）再写一条匿名分支。
 */
@RestController
@RequestMapping("/api/v2/favorites")
public class V2FavoriteController {

    private final FavoriteApplicationService favorites;
    private final StudentVerificationApplicationService profiles;

    public V2FavoriteController(FavoriteApplicationService favorites, StudentVerificationApplicationService profiles) {
        this.favorites = favorites;
        this.profiles = profiles;
    }

    /**
     * 我的收藏夹列表。
     *
     * <p>契约按集合路由统一声明了 {@code cursor}/{@code limit}，但领域侧
     * {@link FavoriteApplicationService#foldersOf} 返回的是<b>本人完整集合</b>（数量上限由
     * {@code SocialOperationSettings#maxFoldersPerUser} 在创建时挡住，收藏夹本身不分页）。
     * 因此响应恒为 {@code nextCursor=null, hasMore=false}；两个参数在此不产生分页语义，
     * 交付层也不自行截断列表——截多截少都是替领域决定"用户能看到自己几个收藏夹"。
     */
    @GetMapping("/folders")
    public FolderListView listFavoriteFolders(@RequestParam(required = false) String cursor,
                                              @RequestParam(defaultValue = "20") int limit,
                                              HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        List<FavoriteFolder> folders = favorites.foldersOf(viewer(actor));
        return new FolderListView(folders.stream().map(V2FavoriteController::toView).toList(), null, false);
    }

    @PostMapping("/folders")
    @ResponseStatus(HttpStatus.CREATED)
    public FolderView createFavoriteFolder(@RequestBody @Valid FolderCreateRequest body, HttpServletRequest request) {
        FavoriteFolder folder = favorites.create(commandContext(request), body.name());
        return toView(folder);
    }

    /**
     * 改名/改可见性（契约 {@code updateFavoriteFolder}，PATCH 语义）。
     *
     * <p>两个字段都缺省 400：PATCH 的"不改"必须显式缺席，而不是用空请求体静默成功——
     * 那会让客户端把"什么都没改"当成"改成功了"。可见性可选值的展示语义见
     * {@code FavoriteFolder} 聚合；条目列表本身仍仅本人可读（404 口径不因 PUBLIC 改变）。
     */
    @PatchMapping("/folders/{id}")
    public FolderView updateFavoriteFolder(@PathVariable String id,
                                           @RequestBody @Valid FolderUpdateRequest body,
                                           HttpServletRequest request) {
        if (body.name() == null && body.visibility() == null) {
            throw ErrorCode.VALIDATION_FAILED.of("name 与 visibility 至少携带一项");
        }
        SocialCommandContext ctx = commandContext(request);
        FavoriteFolder folder = requireFolder(ctx, id);
        if (body.name() != null) {
            folder = favorites.rename(ctx, requireId(id), body.name());
        }
        if (body.visibility() != null) {
            folder = favorites.changeVisibility(ctx, requireId(id), visibilityOf(body.visibility()));
        }
        return toView(folder);
    }

    /** 删除收藏夹（契约 {@code deleteFavoriteFolder}）：软删，仅所有者（他人与不存在同答 404）。 */
    @DeleteMapping("/folders/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteFavoriteFolder(@PathVariable String id, HttpServletRequest request) {
        favorites.delete(commandContext(request), requireId(id));
    }

    private FavoriteFolder requireFolder(SocialCommandContext ctx, String raw) {
        return favorites.foldersOf(ctx.viewerAccess()).stream()
                .filter(folder -> folder.folderId().equals(requireId(raw)))
                .findFirst()
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("收藏夹不存在"));
    }

    private static FavoriteFolder.Visibility visibilityOf(String raw) {
        try {
            return FavoriteFolder.Visibility.valueOf(raw);
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("visibility 只接受 PRIVATE/PUBLIC");
        }
    }

    /**
     * 收藏夹条目分页（契约 {@code GET /api/v2/favorites/folders/{id}/items}）。
     *
     * <p>只能列自己的收藏夹：他人（哪怕 PUBLIC）与不存在的 ID 同答 404，判定在
     * {@link FavoriteApplicationService#items} 里（存在性与所有权都是隐私，不用 403 去确认前者）。
     * 过滤掉的条目（目标内容已删除/读者失去可读性）不占位，返回条数可以少于 {@code limit}。
     */
    @GetMapping("/folders/{id}/items")
    public FavoriteItemListResponse listFavoriteItems(@PathVariable String id,
                                                      @RequestParam(required = false) String cursor,
                                                      @RequestParam(defaultValue = "20") int limit,
                                                      HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        CursorPage<FavoriteApplicationService.FavoriteItemView> page =
                favorites.items(viewer(actor), requireId(id), blankToNull(cursor), limit);
        return new FavoriteItemListResponse(page.items().stream()
                .map(V2FavoriteController::toItemView).toList(), page.nextCursor(), page.hasMore());
    }

    /**
     * 收藏到指定文件夹（契约 {@code FavoriteItemCreateRequest.targetType} 允许 CONTENT / COMMENT /
     * LISTING / COURSE）。
     *
     * <p>LISTING（V65 批次）是合法目标：可读性闸在应用服务（商品同租户且 ON_SALE 且未软删，
     * 不可见 404）。COURSE 尚无事实可落，显式 503，而不是静默写成 CONTENT——"取消收藏"会误删他人事实。
     */
    @PostMapping("/folders/{id}/items")
    @ResponseStatus(HttpStatus.CREATED)
    public FavoriteItemView addFavoriteItem(@PathVariable String id, @RequestBody @Valid FavoriteItemCreateRequest body,
                                            HttpServletRequest request) {
        SocialCommandContext ctx = commandContext(request);
        FavoriteApplicationService.FavoriteItemView item =
                favorites.favoriteItem(ctx, requireId(id), targetType(body.targetType()), body.targetId());
        return new FavoriteItemView(item.favoriteItemId().value(), item.folderId().value(),
                item.targetType().name(), item.targetId().value(), item.createdAt());
    }

    // ------------------------------------------------------------------ 契约形状

    /** 契约 {@code FavoriteFolderCreateRequest}。 */
    public record FolderCreateRequest(@NotBlank @Size(max = 32) String name) {
    }

    /** 契约 {@code FavoriteItemCreateRequest}。 */
    public record FavoriteItemCreateRequest(@NotNull ItemTargetType targetType, @NotNull PublicId targetId) {
    }

    /** 契约 {@code FavoriteFolderUpdateRequest}（PATCH 语义：null 不改；全空由用例 400）。 */
    public record FolderUpdateRequest(@Size(max = 32) String name, String visibility) {
    }

    /** 契约 {@code FavoriteFolderListResponse}。 */
    public record FolderListView(List<FolderView> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code FavoriteItemListResponse}（条目列表游标分页）。 */
    public record FavoriteItemListResponse(List<FavoriteItemView> items, String nextCursor, boolean hasMore) {
    }

    /**
     * 契约 {@code FavoriteFolder}：{@code id/name/visibility/itemCount/createdAt}。
     *
     * <p>{@code isDefault} 不出现在响应里——收藏聚合没有"默认文件夹"概念（每条收藏都必须显式指明
     * 目标文件夹），填 {@code false} 是在编造领域里没有的事实。
     * {@code visibility} 自 updateFavoriteFolder 起投影（契约已声明，可选字段）；
     * {@code ownerId / updatedAt} 仍属领域事实且契约未声明，不外泄。
     * 注意条目列表本身仍仅本人可读（{@code items} 的 404 口径不因 PUBLIC 改变）。
     */
    public record FolderView(String id, String name, String visibility, long itemCount, Instant createdAt) {
    }

    /** 契约 {@code FavoriteItem}：收藏事实本身（{@code created} 幂等重放标志不在契约里）。 */
    public record FavoriteItemView(String id, String folderId, String targetType, String targetId,
                                   Instant createdAt) {
    }

    /** 契约 {@code FavoriteItemCreateRequest.targetType} 取值域（比表态路由宽两档）。 */
    public enum ItemTargetType {
        CONTENT, COMMENT, LISTING, COURSE
    }

    // ------------------------------------------------------------------ 私有

    /** 应用服务条目视图（带 {@code created} 重放标志）→ 契约 {@code FavoriteItem}：列表没有重放语义，丢弃该位。 */
    private static FavoriteItemView toItemView(FavoriteApplicationService.FavoriteItemView item) {
        return new FavoriteItemView(item.favoriteItemId().value(), item.folderId().value(),
                item.targetType().name(), item.targetId() == null ? null : item.targetId().value(), item.createdAt());
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }

    private static ReactionTargetType targetType(ItemTargetType declared) {
        return switch (declared) {
            case CONTENT -> ReactionTargetType.CONTENT;
            case COMMENT -> ReactionTargetType.COMMENT;
            // 商品收藏（V65）：LISTING 是合法目标，可读性闸与课程外所有目标同口径
            // （SecondhandListingVisibilityPort：同租户 + ON_SALE + 未软删，不可见 404）。
            case LISTING -> ReactionTargetType.LISTING;
            case COURSE -> throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                    "课程收藏未接入：需课程上下文提供各自的幂等事实，不接受静默映射");
        };
    }

    /**
     * {@link FavoriteFolder} 是可变聚合（访问器而非 record 分量），因此逐字段显式映射，
     * 不做整体拷贝：聚合新增字段不会自动出现在响应里，{@code ownerId} 这类事实也就漏不出去。
     */
    private static FolderView toView(FavoriteFolder folder) {
        return new FolderView(folder.folderId().value(), folder.name(),
                folder.visibility() == null ? null : folder.visibility().name(),
                folder.itemCount(), folder.createdAt());
    }

    private SocialCommandContext commandContext(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("收藏夹写操作必须携带 Idempotency-Key 头");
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

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
