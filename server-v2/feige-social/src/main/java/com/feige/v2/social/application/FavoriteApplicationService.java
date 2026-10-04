package com.feige.v2.social.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.config.SocialOperationSettings;
import com.feige.v2.social.domain.Comment;
import com.feige.v2.social.domain.CommentStatus;
import com.feige.v2.social.domain.ContentSummary;
import com.feige.v2.social.domain.FavoriteFolder;
import com.feige.v2.social.domain.Reaction;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.port.CommentRepository;
import com.feige.v2.social.port.ContentAccessQueryPort;
import com.feige.v2.social.port.ContentSummaryQueryPort;
import com.feige.v2.social.port.FavoriteRepository;
import com.feige.v2.social.port.ReactionRepository;

/**
 * 收藏夹用例。
 *
 * <p>收藏夹是"指向内容的指针集合"，不是内容副本：列条目时每条都要按当前读者的策略重新解析摘要，
 * 否则 PUBLIC 收藏夹就成了绕过认证闸门的目录页。PRIVATE 收藏夹只有所有者可读，
 * 管理员也不例外（收藏行为本身是隐私）。
 */
public final class FavoriteApplicationService {

    private final FavoriteRepository folders;
    private final ReactionRepository reactions;
    private final CommentRepository comments;
    private final ContentAccessQueryPort contentAccess;
    private final ContentSummaryQueryPort contentSummaries;
    private final ReactionApplicationService reactionService;
    private final java.util.function.Supplier<SocialOperationSettings> settings;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;

    public FavoriteApplicationService(FavoriteRepository folders, ReactionRepository reactions,
                                      CommentRepository comments, ContentAccessQueryPort contentAccess,
                                      ContentSummaryQueryPort contentSummaries,
                                      ReactionApplicationService reactionService,
                                      java.util.function.Supplier<SocialOperationSettings> settings, TimeProvider time,
                                      UnitOfWork unitOfWork) {
        this.folders = Objects.requireNonNull(folders, "folders");
        this.reactions = Objects.requireNonNull(reactions, "reactions");
        this.comments = Objects.requireNonNull(comments, "comments");
        this.contentAccess = Objects.requireNonNull(contentAccess, "contentAccess");
        this.contentSummaries = Objects.requireNonNull(contentSummaries, "contentSummaries");
        this.reactionService = Objects.requireNonNull(reactionService, "reactionService");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    public record FolderView(PublicId folderId, String name, FavoriteFolder.Visibility visibility, int itemCount,
                             java.time.Instant createdAt) {
    }

    public FavoriteFolder create(SocialCommandContext ctx, String name) {
        if (folders.ownedBy(ctx.actorId(), ctx.tenantId()).size() >= settings.get().maxFoldersPerUser()) {
            throw ErrorCode.QUOTA_EXCEEDED.of("收藏夹数量已达上限");
        }
        FavoriteFolder folder = FavoriteFolder.create(PublicId.random(), ctx.tenant(), ctx.actorId(), name,
                time.now());
        folders.insert(folder);
        return folder;
    }

    public FavoriteFolder rename(SocialCommandContext ctx, PublicId folderId, String name) {
        FavoriteFolder folder = load(folderId);
        folder.requireOwner(ctx.actorId());
        long expected = folder.lockVersion();
        folder.rename(name, ctx.actorId(), time.now());
        folders.update(folder, expected);
        return folder;
    }

    public FavoriteFolder changeVisibility(SocialCommandContext ctx, PublicId folderId,
                                           FavoriteFolder.Visibility visibility) {
        FavoriteFolder folder = load(folderId);
        folder.requireOwner(ctx.actorId());
        long expected = folder.lockVersion();
        folder.changeVisibility(visibility, ctx.actorId(), time.now());
        folders.update(folder, expected);
        return folder;
    }

    public ReactionApplicationService.Result favorite(SocialCommandContext ctx, PublicId contentId,
                                                      PublicId folderId) {
        // react 内部的边界按 REQUIRED 语义并入本边界：反应事实与文件夹计数同提交。
        return unitOfWork.inTransaction(() -> favoriteInTx(ctx, contentId, folderId));
    }

    private ReactionApplicationService.Result favoriteInTx(SocialCommandContext ctx, PublicId contentId,
                                                           PublicId folderId) {
        FavoriteFolder folder = load(folderId);
        folder.requireOwner(ctx.actorId());
        ReactionApplicationService.Result result = reactionService.react(ctx, contentId,
                ReactionTargetType.CONTENT, ReactionKind.FAVORITE, folderId);
        if (result.created()) {
            folder.addItem(time.now());
            folders.update(folder, folder.lockVersion() - 1);
        }
        return result;
    }

    /** 契约 {@code FavoriteItem} 视图（POST /api/v2/favorites/folders/{id}/items 的响应面）。 */
    public record FavoriteItemView(PublicId favoriteItemId, PublicId folderId, ReactionTargetType targetType,
                                   PublicId targetId, java.time.Instant createdAt, boolean created) {
    }

    /**
     * 收藏任意支持的目标到指定文件夹（契约 {@code FavoriteItemCreateRequest.targetType}）。
     *
     * <p>契约枚举包含 LISTING / COURSE，但当前反应事实表只建模了 CONTENT / COMMENT 两类目标；
     * 商品与课程收藏要等交易/课程上下文提供幂等事实表后再放开——静默映射到 CONTENT
     * 会让"取消收藏商品"误删内容事实，宁可显式 400。
     *
     * @param created false = 幂等重放：返回既有收藏事实
     */
    public FavoriteItemView favoriteItem(SocialCommandContext ctx, PublicId folderId,
                                         ReactionTargetType targetType, PublicId targetId) {
        if (targetType != ReactionTargetType.CONTENT && targetType != ReactionTargetType.COMMENT) {
            throw ErrorCode.VALIDATION_FAILED.of("暂只支持收藏内容与评论，商品/课程收藏待相应上下文接入");
        }
        return unitOfWork.inTransaction(() -> favoriteItemInTx(ctx, folderId, targetType, targetId));
    }

    private FavoriteItemView favoriteItemInTx(SocialCommandContext ctx, PublicId folderId,
                                              ReactionTargetType targetType, PublicId targetId) {
        FavoriteFolder folder = load(folderId);
        folder.requireOwner(ctx.actorId());
        ReactionApplicationService.Result result = reactionService.react(ctx, targetId, targetType,
                ReactionKind.FAVORITE, folderId);
        if (result.created()) {
            folder.addItem(time.now());
            folders.update(folder, folder.lockVersion() - 1);
        }
        Reaction fact = reactions.findByTargetAndActorInFolder(targetId, targetType, ctx.actorId(),
                        ReactionKind.FAVORITE, folderId)
                .orElseThrow(() -> ErrorCode.CONFLICT.of("收藏事实在写入后不可追溯"));
        return new FavoriteItemView(fact.reactionId(), folderId, targetType, targetId, fact.createdAt(),
                result.created());
    }

    public List<FavoriteFolder> foldersOf(ViewerAccess viewer) {
        if (viewer.anonymous()) {
            throw new V2Exception(ErrorCode.TENANT_CONTEXT_MISSING, "未登录不能查看收藏夹列表");
        }
        // 只返回该读者自己可见的：PUBLIC 收藏夹需要显式分享链接才单条可读，列表仍只给本人。
        return folders.ownedBy(viewer.actorId(), viewer.activeTenantId());
    }

    /**
     * 收藏夹条目分页（契约 {@code GET /api/v2/favorites/folders/{id}/items}）。
     *
     * <p><b>只列本人的收藏夹</b>：他人（哪怕 PUBLIC）与不存在的收藏夹同答 404——403 会替探针确认
     * "这个收藏夹 ID 存在"，收藏行为本身是隐私，存在性一样是。原实现的
     * {@code readableBy}（PUBLIC 对所有人放行）是给"公开收藏夹分享页"预备的语义，而 V2 契约
     * 根本没有那条路由，留着它只会让条目清单变成一个可被枚举的目录页。
     *
     * <p>无权读取（已删除/被策略挡住）的条目不占位也不计数解释：返回条数可以少于 {@code limit}。
     * 条目形状是契约 {@code FavoriteItem}（收藏事实本身），不再携带按读者解析的摘要文本。
     */
    public CursorPage<FavoriteItemView> items(ViewerAccess viewer, PublicId folderId, String cursor, int limit) {
        if (viewer.anonymous()) {
            throw new V2Exception(ErrorCode.TENANT_CONTEXT_MISSING, "未登录不能查看收藏夹条目");
        }
        FavoriteFolder folder = load(folderId);
        if (!folder.ownerId().equals(viewer.actorId())) {
            throw new V2Exception(ErrorCode.RESOURCE_NOT_FOUND, "收藏夹不存在");
        }
        CursorPage<Reaction> page = reactions.pageOfFolder(folderId, folder.ownerId(), cursor,
                settings.get().clamp(limit, 100));
        List<FavoriteItemView> items = new ArrayList<>();
        for (Reaction reaction : page.items()) {
            // 可见性闸门按目标类型分流（论坛审查 2026-10-01 P1-N4③）：评论条目 = 评论本体可见
            // （删除/举报折叠在仓储层已过滤，这里兜底）且其承载内容对夹主可读；内容条目 = 内容直读。
            PublicId contentGateId = reaction.targetId();
            if (reaction.targetType() == ReactionTargetType.COMMENT) {
                Comment comment = comments.findById(reaction.targetId())
                        .filter(candidate -> candidate.status() == CommentStatus.VISIBLE)
                        .orElse(null);
                if (comment == null) {
                    continue;
                }
                contentGateId = comment.contentId();
            }
            if (!folderOwnerCanRead(viewer, contentGateId)) {
                continue;
            }
            ContentSummary summary = contentSummaries.summaryFor(viewer, contentGateId);
            if (summary.gated() || summary.deleted()) {
                continue;
            }
            items.add(new FavoriteItemView(reaction.reactionId(), folderId, reaction.targetType(),
                    reaction.targetId(), reaction.createdAt(), true));
        }
        return new CursorPage<>(List.copyOf(items), page.nextCursor(), page.hasMore());
    }

    public void delete(SocialCommandContext ctx, PublicId folderId) {
        FavoriteFolder folder = load(folderId);
        folder.requireOwner(ctx.actorId());
        folders.delete(folderId);
    }

    private boolean folderOwnerCanRead(ViewerAccess viewer, PublicId contentId) {
        return contentAccess.decideRead(viewer, contentId).allowed();
    }

    private FavoriteFolder load(PublicId folderId) {
        return folders.findById(folderId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("收藏夹不存在"));
    }
}
