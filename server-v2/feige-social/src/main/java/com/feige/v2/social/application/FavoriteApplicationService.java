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
import com.feige.v2.social.domain.ContentSummary;
import com.feige.v2.social.domain.FavoriteFolder;
import com.feige.v2.social.domain.Reaction;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.domain.ReactionTargetType;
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
    private final ContentAccessQueryPort contentAccess;
    private final ContentSummaryQueryPort contentSummaries;
    private final ReactionApplicationService reactionService;
    private final SocialOperationSettings settings;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;

    public FavoriteApplicationService(FavoriteRepository folders, ReactionRepository reactions,
                                      ContentAccessQueryPort contentAccess,
                                      ContentSummaryQueryPort contentSummaries,
                                      ReactionApplicationService reactionService,
SocialOperationSettings settings, TimeProvider time,
                                      UnitOfWork unitOfWork) {
        this.folders = Objects.requireNonNull(folders, "folders");
        this.reactions = Objects.requireNonNull(reactions, "reactions");
        this.contentAccess = Objects.requireNonNull(contentAccess, "contentAccess");
        this.contentSummaries = Objects.requireNonNull(contentSummaries, "contentSummaries");
        this.reactionService = Objects.requireNonNull(reactionService, "reactionService");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    /** 条目视图：{@code summary} 一定是按读者脱敏后的文本。 */
    public record FolderItem(PublicId contentId, String summary, PublicId exposedAuthorId, boolean gated,
                             java.time.Instant addedAt) {
    }

    public record FolderView(PublicId folderId, String name, FavoriteFolder.Visibility visibility, int itemCount,
                             java.time.Instant createdAt) {
    }

    public FavoriteFolder create(SocialCommandContext ctx, String name) {
        if (folders.ownedBy(ctx.actorId(), ctx.tenantId()).size() >= settings.maxFoldersPerUser()) {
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
        Reaction fact = reactions.findByTargetAndActor(targetId, targetType, ctx.actorId(), ReactionKind.FAVORITE)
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
     * 收藏夹条目分页。
     *
     * <p>无权读取的条目不会占位显示：一个"某同学收藏了 3 条内容"的清单，
     * 即便每条都是占位文案，也已经泄露了作者与数量。
     */
    public CursorPage<FolderItem> items(ViewerAccess viewer, PublicId folderId, String cursor, int limit) {
        FavoriteFolder folder = load(folderId);
        if (!folder.readableBy(viewer.actorId())) {
            throw new V2Exception(ErrorCode.ACCESS_DENIED, "收藏夹不公开");
        }
        CursorPage<Reaction> page = reactions.pageOfFolder(folderId, folder.ownerId(), cursor,
                settings.clamp(limit, 100));
        List<FolderItem> items = new ArrayList<>();
        for (Reaction reaction : page.items()) {
            if (!folderOwnerCanRead(viewer, reaction.targetId())) {
                continue;
            }
            ContentSummary summary = contentSummaries.summaryFor(viewer, reaction.targetId());
            if (summary.gated() || summary.deleted()) {
                continue;
            }
            items.add(new FolderItem(reaction.targetId(), summary.text(), summary.exposedAuthorId(),
                    summary.gated(), reaction.createdAt()));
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
