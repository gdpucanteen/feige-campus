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
import com.feige.v2.social.port.SecondhandListingVisibilityPort;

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
    private final SecondhandListingVisibilityPort listingVisibility;
    private final ReactionApplicationService reactionService;
    private final java.util.function.Supplier<SocialOperationSettings> settings;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;

    public FavoriteApplicationService(FavoriteRepository folders, ReactionRepository reactions,
                                      CommentRepository comments, ContentAccessQueryPort contentAccess,
                                      ContentSummaryQueryPort contentSummaries,
                                      SecondhandListingVisibilityPort listingVisibility,
                                      ReactionApplicationService reactionService,
                                      java.util.function.Supplier<SocialOperationSettings> settings, TimeProvider time,
                                      UnitOfWork unitOfWork) {
        this.folders = Objects.requireNonNull(folders, "folders");
        this.reactions = Objects.requireNonNull(reactions, "reactions");
        this.comments = Objects.requireNonNull(comments, "comments");
        this.contentAccess = Objects.requireNonNull(contentAccess, "contentAccess");
        this.contentSummaries = Objects.requireNonNull(contentSummaries, "contentSummaries");
        this.listingVisibility = Objects.requireNonNull(listingVisibility, "listingVisibility");
        this.reactionService = Objects.requireNonNull(reactionService, "reactionService");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    public record FolderView(PublicId folderId, String name, FavoriteFolder.Visibility visibility, int itemCount,
                             java.time.Instant createdAt) {
    }

    public FavoriteFolder create(SocialCommandContext ctx, String name) {
        List<FavoriteFolder> owned = folders.ownedBy(ctx.actorId(), ctx.tenantId());
        // 同名重放（F0 基线 P0：收藏夹创建无去重 → 重试/双击建出两个夹；与话题侧
        // createIfActiveAbsent「同名 ACTIVE 重放」同口径）：先判重、再判配额——一次幂等重试
        // 不能因为"夹已满"被退化成 QUOTA_EXCEEDED，那会让客户端的重试链路把一次已生效的
        // 创建当成失败，进而诱导用户手动再建一个。
        // 判重口径与聚合 requireName 一致：trim 后逐字相等（'a b' 与 'a  b' 是不同名字，
        // 不做空白折叠）。ownedBy 已按 tenant + 未删过滤，故软删夹不挡同名重建。
        String normalized = name == null ? "" : name.trim();
        for (FavoriteFolder existing : owned) {
            if (existing.name().equals(normalized)) {
                return existing;
            }
        }
        if (owned.size() >= settings.get().maxFoldersPerUser()) {
            throw ErrorCode.QUOTA_EXCEEDED.of("收藏夹数量已达上限");
        }
        FavoriteFolder folder = FavoriteFolder.create(PublicId.random(), ctx.tenant(), ctx.actorId(), name,
                time.now());
        try {
            folders.insert(folder);
        } catch (V2Exception conflict) {
            // P2（收藏夹同名竞态收口，V152 uk_folder_active_name）：并发同名创建被唯一键压成
            // 1062——create 的语义是"同名重放"，读回已有夹返回（与上方顺序判重路径同语义）。
            // 读不回同名（主键碰撞等罕见形态）时原样上抛，不吞真冲突。
            FavoriteFolder existing = folders.ownedBy(ctx.actorId(), ctx.tenantId()).stream()
                    .filter(f -> f.name().equals(normalized))
                    .findFirst()
                    .orElseThrow(() -> conflict);
            return existing;
        }
        return folder;
    }

    public FavoriteFolder rename(SocialCommandContext ctx, PublicId folderId, String name) {
        FavoriteFolder folder = load(folderId);
        folder.requireOwner(ctx.actorId());
        // 改名到同名夹：409 明确拒绝（F0 基线 P2-11 残余，2026-10-13 拍板）。rename 是用户的
        // 显式动作而非重试，"重放语义"在这里不成立——没有可重放的动作；静默改成已存在的名字
        // 会造出两个同名夹（正是 create 同名重放要防的事），而调用方无从知道改没改成。
        String normalized = name == null ? "" : name.trim();
        for (FavoriteFolder existing : folders.ownedBy(ctx.actorId(), ctx.tenantId())) {
            if (!existing.folderId().equals(folderId) && existing.name().equals(normalized)) {
                throw ErrorCode.CONFLICT.of("已存在同名收藏夹：" + normalized);
            }
        }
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
        // 收藏只落反应事实：夹计数是条目实时 COUNT，任何针对夹行的写都平白推进乐观锁版本，
        // 与同一夹上的并发收藏/改名互相撞 409（FavoriteFolderCountTest 钉住的不变式）。
        return reactionService.react(ctx, contentId,
                ReactionTargetType.CONTENT, ReactionKind.FAVORITE, folderId);
    }

    /** 契约 {@code FavoriteItem} 视图（POST /api/v2/favorites/folders/{id}/items 的响应面）。 */
    public record FavoriteItemView(PublicId favoriteItemId, PublicId folderId, ReactionTargetType targetType,
                                   PublicId targetId, java.time.Instant createdAt, boolean created) {
    }

    /**
     * 收藏任意支持的目标到指定文件夹（契约 {@code FavoriteItemCreateRequest.targetType}）。
     *
     * <p>LISTING（V65 批次）经 {@link SecondhandListingVisibilityPort} 走同一"读得到才做得到"
     * 闸门（同租户 + ON_SALE + 未软删，不可见 404）；课程目标仍无事实可落（课程上下文尚未提供
     * 幂等事实），显式 503 而不是假装成功——静默映射到 CONTENT 会让"取消收藏"误删他人事实。
     *
     * @param created false = 幂等重放：返回既有收藏事实
     */
    public FavoriteItemView favoriteItem(SocialCommandContext ctx, PublicId folderId,
                                         ReactionTargetType targetType, PublicId targetId) {
        // COURSE 在交付层已 503（契约值仍在）；USER 是账号维度事实，不属于收藏夹语义，同样显式拒绝
        if (targetType == ReactionTargetType.USER) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("用户目标不支持收藏：账号事实不属于收藏夹语义");
        }
        return unitOfWork.inTransaction(() -> favoriteItemInTx(ctx, folderId, targetType, targetId));
    }

    private FavoriteItemView favoriteItemInTx(SocialCommandContext ctx, PublicId folderId,
                                              ReactionTargetType targetType, PublicId targetId) {
        FavoriteFolder folder = load(folderId);
        folder.requireOwner(ctx.actorId());
        // 同 favoriteInTx：收藏不推进夹版本，计数由条目实时 COUNT 派生。
        ReactionApplicationService.Result result = reactionService.react(ctx, targetId, targetType,
                ReactionKind.FAVORITE, folderId);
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
        var reader = reactionService.readerFor(viewer);
        for (Reaction reaction : page.items()) {
            // 可见性闸门按目标类型分流（V65 批次扩到 LISTING）：评论条目 = 评论本体可见
            // （删除/举报折叠在仓储层已过滤，这里兜底）且其承载内容对夹主可读；内容条目 = 内容直读；
            // 商品条目 = 商品仍同租户且 ON_SALE 且未软删（已下架/已售出/跨校的条目不占位）。
            if (reaction.targetType() == ReactionTargetType.LISTING) {
                if (!listingVisibility.visibleInTenant(viewer.activeTenantId(), reaction.targetId())) {
                    continue;
                }
                items.add(new FavoriteItemView(reaction.reactionId(), folderId, reaction.targetType(),
                        reaction.targetId(), reaction.createdAt(), true));
                continue;
            }
            PublicId contentGateId = reaction.targetId();
            Comment comment = null;
            if (reaction.targetType() == ReactionTargetType.COMMENT) {
                comment = comments.findById(reaction.targetId())
                        .filter(candidate -> candidate.status() == CommentStatus.VISIBLE && !candidate.anonymous())
                        .orElse(null);
                if (comment == null) {
                    continue;
                }
                if (comment.parentId() != null && comments.findById(comment.rootId())
                        .filter(root -> root.status() != CommentStatus.DELETED && !root.anonymous()).isEmpty()) continue;
                contentGateId = comment.contentId();
            }
            try {
                ReactionApplicationService.requireReadTarget(reader, contentGateId, comment);
            } catch (com.feige.v2.contracts.access.SchoolActionDenied denied) {
                items.add(new FavoriteItemView(reaction.reactionId(), folderId, reaction.targetType(),
                        null, reaction.createdAt(), true));
                continue;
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
        // P2-11a：删夹是"先清条目指针、再软删夹"两步写——包裹进同一工作单元。旧实现裸调，
        // 第二步失败/进程中断时夹仍在而条目已被物理清空（favorite_item 无回收路径，不可恢复）。
        unitOfWork.inTransaction(() -> {
            folders.delete(folderId);
            return null;
        });
    }

    private boolean folderOwnerCanRead(ViewerAccess viewer, PublicId contentId) {
        return contentAccess.decideRead(viewer, contentId).allowed();
    }

    private FavoriteFolder load(PublicId folderId) {
        return folders.findById(folderId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("收藏夹不存在"));
    }
}
