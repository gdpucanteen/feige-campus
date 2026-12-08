package com.feige.v2.social.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

/**
 * 评论聚合（含楼中楼）。
 *
 * <p>指向内容时<b>只存 contentId</b>：评论内容属于内容上下文的可见性事实，
 * 社交侧任何"顺手带出正文/作者状态"的写法都会在内容策略变更后读到旧口径。
 * 判定一律通过 {@code ContentAccessQueryPort} 现问现答。
 *
 * <p>安全约束与内容侧一致：不提供裸 {@code body()} getter，正文只能经
 * {@link #visibleBody(AccessDecision)} 输出；持久化走 {@link #persistedBodyForStorage()}。
 *
 * @param authorVerification 写入时固化的作者认证状态，之后作者状态变化不回写（与内容快照同规则）
 * @param rootId             顶层评论 ID（顶层评论指向自身），楼中楼按它分组
 */
public final class Comment {

    /** 状态类占位文案：与"策略拒绝"区分，读者知道这条讨论没了但不披露原文。 */
    public static final String DELETED_PLACEHOLDER = "[评论已删除]";
    public static final String FOLDED_PLACEHOLDER = "[评论因举报暂时折叠]";

    private final PublicId id;
    private final PublicId contentId;
    private final long tenantId;
    private final PublicId authorId;
    private final boolean anonymous;
    private final PublicId pseudonymId;
    /** 匿名展示昵称（V138）：NULL = 未分配（能力未装配的测试切片；生产读侧经仓储 legacy 兜底派生）。 */
    private final String anonAlias;
    /** 匿名预设头像 key（V138 16 枚举）：与 {@link #anonAlias} 同空同非空。 */
    private final String anonAvatarKey;
    private final VerificationStatus authorVerification;
    private final PublicId parentId;
    private final PublicId rootId;
    /**
     * 被@的回复作者（P0-3，2026-11-06）：回复一条回复时记录目标回复的作者——通知发给他
     * 而不是楼层作者；直接回复顶层楼层时为 null（REPLY 通知回退楼层作者，历史口径）。
     * 列 {@code content_comment.reply_to_account_id} 从建表起就存在，此前恒写 NULL。
     */
    private final PublicId replyToAccountId;
    private final PublicId replyToCommentId;
    private final Instant createdAt;

    private String body;
    private CommentStatus status;
    private Instant updatedAt;
    private Instant deletedAt;
    private int replyCount;
    private long lockVersion;
    /** 配图引用（构造期冻结）：顺序即展示顺序；空表 = 无配图。 */
    private final List<PublicId> mediaIds;

    private Comment(PublicId id, PublicId contentId, long tenantId, PublicId authorId, boolean anonymous,
                    PublicId pseudonymId, String anonAlias, String anonAvatarKey,
                    VerificationStatus authorVerification, PublicId parentId,
                    PublicId rootId, PublicId replyToAccountId, PublicId replyToCommentId, String body, CommentStatus status,
                    Instant createdAt, Instant updatedAt,
                    Instant deletedAt, int replyCount, long lockVersion, List<PublicId> mediaIds) {
        this.id = Objects.requireNonNull(id, "id");
        this.contentId = Objects.requireNonNull(contentId, "contentId");
        this.authorId = Objects.requireNonNull(authorId, "authorId");
        this.authorVerification = Objects.requireNonNull(authorVerification, "authorVerification");
        this.parentId = parentId;
        this.rootId = Objects.requireNonNull(rootId, "rootId");
        this.replyToAccountId = replyToAccountId;
        this.replyToCommentId = replyToCommentId;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        if (tenantId < 0) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "评论租户非法");
        }
        if (anonymous && pseudonymId == null) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "匿名评论必须由服务端签发稳定别名");
        }
        // persona 两列（V138）必须同空或同非空，非空时头像 key 必须在目录内——半残身份在
        // 读侧会渲染出"有名字没头像"或未知头像，属于聚合完整性事故而不是展示层兜底问题。
        if ((anonAlias == null) != (anonAvatarKey == null)) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "匿名昵称与头像必须同时给出或同时缺席");
        }
        if (anonAlias != null
                && (anonAlias.isBlank() || !com.feige.v2.kernel.anon.AnonymousPersonaCatalog.isKnownAvatar(anonAvatarKey))) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "匿名昵称不能为空且头像必须是预设 key");
        }
        this.tenantId = tenantId;
        this.anonymous = anonymous;
        this.pseudonymId = pseudonymId;
        this.anonAlias = anonAlias;
        this.anonAvatarKey = anonAvatarKey;
        this.body = requireBody(body);
        this.status = Objects.requireNonNull(status, "status");
        this.updatedAt = updatedAt == null ? createdAt : updatedAt;
        this.deletedAt = deletedAt;
        this.replyCount = Math.max(0, replyCount);
        this.lockVersion = lockVersion;
        // 配图（契约 Comment.mediaIds）：构造期冻结、不可变。存在/归属/AVAILABLE/仅图片校验在
        // 应用服务经媒体端口裁决，聚合只守住自己的不变式：去重、≤9。
        if (mediaIds != null && mediaIds.size() > 9) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "一条评论最多携带 9 个媒体");
        }
        if (mediaIds != null && mediaIds.stream().distinct().count() != mediaIds.size()) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "同一媒体在一条评论里重复引用");
        }
        this.mediaIds = mediaIds == null || mediaIds.isEmpty() ? List.of() : List.copyOf(mediaIds);
    }

    /** 顶层评论（无匿名 persona：仅限非匿名或能力未装配的伪匿名切片）。 */
    public static Comment post(PublicId id, PublicId contentId, long tenantId, PublicId authorId, boolean anonymous,
                               PublicId pseudonymId, VerificationStatus authorVerification, String body,
                               Instant createdAt) {
        return post(id, contentId, tenantId, authorId, anonymous, pseudonymId, authorVerification, body,
                createdAt, null, null, null);
    }

    /** 顶层评论（带配图，无匿名 persona）。 */
    public static Comment post(PublicId id, PublicId contentId, long tenantId, PublicId authorId, boolean anonymous,
                               PublicId pseudonymId, VerificationStatus authorVerification, String body,
                               Instant createdAt, List<PublicId> mediaIds) {
        return post(id, contentId, tenantId, authorId, anonymous, pseudonymId, authorVerification, body,
                createdAt, mediaIds, null, null);
    }

    /**
     * 顶层评论（带匿名 persona，V138）。
     *
     * @param anonAlias     匿名展示昵称；非匿名评论传 null
     * @param anonAvatarKey 匿名预设头像 key；与 {@code anonAlias} 同空同非空
     */
    public static Comment post(PublicId id, PublicId contentId, long tenantId, PublicId authorId, boolean anonymous,
                               PublicId pseudonymId, VerificationStatus authorVerification, String body,
                               Instant createdAt, List<PublicId> mediaIds, String anonAlias, String anonAvatarKey) {
        return new Comment(id, contentId, tenantId, authorId, anonymous, pseudonymId, anonAlias, anonAvatarKey,
                authorVerification, null, id, null, null, body, CommentStatus.VISIBLE, createdAt, createdAt, null, 0,
                1L, mediaIds);
    }

    /**
     * 楼中楼回复。
     *
     * <p>只允许两层（顶层 + 回复）：更深的嵌套会让"回复谁"在移动端不可读，
     * 也让游标分页的分片键不稳定。
     */
    public static Comment reply(Comment parent, PublicId id, PublicId authorId, boolean anonymous,
                                PublicId pseudonymId, VerificationStatus authorVerification, String body,
                                Instant createdAt) {
        return reply(parent, id, authorId, anonymous, pseudonymId, authorVerification, body, createdAt, null,
                null, null);
    }

    /** 楼中楼回复（带配图，无匿名 persona）。 */
    public static Comment reply(Comment parent, PublicId id, PublicId authorId, boolean anonymous,
                                PublicId pseudonymId, VerificationStatus authorVerification, String body,
                                Instant createdAt, List<PublicId> mediaIds) {
        return reply(parent, id, authorId, anonymous, pseudonymId, authorVerification, body, createdAt, mediaIds,
                null, null);
    }

    /** 楼中楼回复（带配图与匿名 persona，V138；persona 口径与 {@link #post} 一致）。 */
    public static Comment reply(Comment parent, PublicId id, PublicId authorId, boolean anonymous,
                                PublicId pseudonymId, VerificationStatus authorVerification, String body,
                                Instant createdAt, List<PublicId> mediaIds, String anonAlias, String anonAvatarKey) {
        return reply(parent, id, authorId, anonymous, pseudonymId, authorVerification, body, createdAt,
                mediaIds, anonAlias, anonAvatarKey, null);
    }

    /**
     * 楼中楼回复（P0-3 全参）：{@code replyToAccountId} 是被@回复的作者——回复一条回复时
     * 记录他（通知发给他）；回复顶层楼层本身传 null。目标必须在该楼层下，由应用服务校验。
     */
    public static Comment reply(Comment parent, PublicId id, PublicId authorId, boolean anonymous,
                                PublicId pseudonymId, VerificationStatus authorVerification, String body,
                                Instant createdAt, List<PublicId> mediaIds, String anonAlias, String anonAvatarKey,
                                PublicId replyToAccountId) {
        return reply(parent, id, authorId, anonymous, pseudonymId, authorVerification, body, createdAt,
                mediaIds, anonAlias, anonAvatarKey, replyToAccountId, null);
    }

    public static Comment reply(Comment parent, PublicId id, PublicId authorId, boolean anonymous,
                                PublicId pseudonymId, VerificationStatus authorVerification, String body,
                                Instant createdAt, List<PublicId> mediaIds, String anonAlias, String anonAvatarKey,
                                PublicId replyToAccountId, PublicId replyToCommentId) {
        Objects.requireNonNull(parent, "parent");
        if (parent.parentId() != null) {
            throw ErrorCode.VALIDATION_FAILED.of("楼中楼只支持两层，请回复顶层评论");
        }
        return new Comment(id, parent.contentId, parent.tenantId, authorId, anonymous, pseudonymId, anonAlias,
                anonAvatarKey, authorVerification, parent.id, parent.rootId, replyToAccountId, replyToCommentId, body,
                CommentStatus.VISIBLE, createdAt,
                createdAt, null, 0, 1L, mediaIds);
    }

    /** 仓储重建（无 persona 列：仅测试/诊断兼容，生产映射走带 persona 重载）。 */
    public static Comment restore(PublicId id, PublicId contentId, long tenantId, PublicId authorId,
                                  boolean anonymous, PublicId pseudonymId, VerificationStatus authorVerification,
                                  PublicId parentId, PublicId rootId, String body, CommentStatus status,
                                  Instant createdAt, Instant updatedAt, Instant deletedAt, int replyCount,
                                  long lockVersion) {
        return restore(id, contentId, tenantId, authorId, anonymous, pseudonymId, authorVerification, parentId,
                rootId, body, status, createdAt, updatedAt, deletedAt, replyCount, lockVersion, null);
    }

    /** 仓储重建（带配图引用，无 persona 列）。 */
    public static Comment restore(PublicId id, PublicId contentId, long tenantId, PublicId authorId,
                                  boolean anonymous, PublicId pseudonymId, VerificationStatus authorVerification,
                                  PublicId parentId, PublicId rootId, String body, CommentStatus status,
                                  Instant createdAt, Instant updatedAt, Instant deletedAt, int replyCount,
                                  long lockVersion, List<PublicId> mediaIds) {
        return restore(id, contentId, tenantId, authorId, anonymous, pseudonymId, null, null, authorVerification,
                parentId, rootId, body, status, createdAt, updatedAt, deletedAt, replyCount, lockVersion, mediaIds);
    }

    /**
     * 仓储重建（带 persona 列 + 配图引用）：persona 两列由仓储映射层填充——存量行在列 NULL
     * 时按 pseudonymId 派生兜底（D10），本工厂不重复派生。
     */
    public static Comment restore(PublicId id, PublicId contentId, long tenantId, PublicId authorId,
                                  boolean anonymous, PublicId pseudonymId, String anonAlias, String anonAvatarKey,
                                  VerificationStatus authorVerification, PublicId parentId, PublicId rootId,
                                  String body, CommentStatus status, Instant createdAt, Instant updatedAt,
                                  Instant deletedAt, int replyCount, long lockVersion, List<PublicId> mediaIds) {
        return restore(id, contentId, tenantId, authorId, anonymous, pseudonymId, anonAlias, anonAvatarKey,
                authorVerification, parentId, rootId, null, body, status, createdAt, updatedAt, deletedAt,
                replyCount, lockVersion, mediaIds);
    }

    /** 仓储重建（P0-3 全参，2026-11-06）：历史行 replyToAccountId=NULL 如实还原。 */
    public static Comment restore(PublicId id, PublicId contentId, long tenantId, PublicId authorId,
                                  boolean anonymous, PublicId pseudonymId, String anonAlias, String anonAvatarKey,
                                  VerificationStatus authorVerification, PublicId parentId, PublicId rootId,
                                  PublicId replyToAccountId, String body, CommentStatus status, Instant createdAt,
                                  Instant updatedAt, Instant deletedAt, int replyCount, long lockVersion,
                                  List<PublicId> mediaIds) {
        return restore(id, contentId, tenantId, authorId, anonymous, pseudonymId, anonAlias, anonAvatarKey,
                authorVerification, parentId, rootId, replyToAccountId, null, body, status, createdAt,
                updatedAt, deletedAt, replyCount, lockVersion, mediaIds);
    }

    public static Comment restore(PublicId id, PublicId contentId, long tenantId, PublicId authorId,
                                  boolean anonymous, PublicId pseudonymId, String anonAlias, String anonAvatarKey,
                                  VerificationStatus authorVerification, PublicId parentId, PublicId rootId,
                                  PublicId replyToAccountId, PublicId replyToCommentId, String body, CommentStatus status, Instant createdAt,
                                  Instant updatedAt, Instant deletedAt, int replyCount, long lockVersion,
                                  List<PublicId> mediaIds) {
        return new Comment(id, contentId, tenantId, authorId, anonymous, pseudonymId, anonAlias, anonAvatarKey,
                authorVerification, parentId, rootId, replyToAccountId, replyToCommentId, body, status, createdAt, updatedAt,
                deletedAt, replyCount, lockVersion, mediaIds);
    }

    public PublicId replyToCommentId() {
        return replyToCommentId;
    }

    /** 被@的回复作者（P0-3）；null = 直接回复顶层楼层。 */
    public PublicId replyToAccountId() {
        return replyToAccountId;
    }

    /** 配图引用（只读，顺序即展示顺序；空表 = 无配图）。 */
    public List<PublicId> mediaIds() {
        return mediaIds;
    }

    public Comment visible(Instant now) {
        transitionTo(CommentStatus.VISIBLE, now);
        return this;
    }

    /**
     * 作者删评论是软删事实：原文保留（读者侧只见 {@link #DELETED_PLACEHOLDER} 占位）。
     * 楼中楼计数按 B2 口径<b>不计已删</b>（读侧 {@code JooqCommentRepository.REPLY_COUNT} 排除
     * {@code deleted_at}/{@code state=DELETED}），与详情出口 {@code JooqCommentThreadQueryAdapter} 同值。
     */
    public Comment softDelete(PublicId actorId, Instant now) {
        if (!actorId.equals(authorId)) {
            throw new V2Exception(ErrorCode.ACCESS_DENIED, "只能删除自己的评论");
        }
        transitionTo(CommentStatus.DELETED, now);
        deletedAt = now;
        return this;
    }

    public Comment hideByModeration(Instant now) {
        transitionTo(CommentStatus.DELETED, now);
        deletedAt = now;
        return this;
    }

    /** 举报联动折叠：评论仍在（可审计、可申诉），但对普通读者不可见。 */
    public Comment hideByReport(Instant now) {
        transitionTo(CommentStatus.HIDDEN_BY_REPORT, now);
        return this;
    }

    public Comment restoreVisibility(Instant now) {
        transitionTo(CommentStatus.VISIBLE, now);
        return this;
    }

    public Comment editBody(String newBody, Instant now) {
        if (status != CommentStatus.VISIBLE) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("当前状态 " + status + " 的评论不可编辑");
        }
        this.body = requireBody(newBody);
        this.updatedAt = now;
        this.lockVersion++;
        return this;
    }

    // 刻意没有 recordReply：reply_count 由读侧按 root_id 子查询推导（JooqCommentRepository.REPLY_COUNT），
    // 父行没有任何需要持久化的状态；领域方法只会诱导调用方对父行做无谓的 CAS 写（论坛 P1-13 的 409 风暴）。

    private void transitionTo(CommentStatus target, Instant now) {
        if (!status.canTransitionTo(target)) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("评论状态不允许从 " + status + " 迁移到 " + target);
        }
        this.status = target;
        this.updatedAt = now;
        this.lockVersion++;
    }

    private static String requireBody(String body) {
        if (body == null || body.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("评论正文不能为空");
        }
        if (body.codePointCount(0, body.length()) > 1_000) {
            throw ErrorCode.VALIDATION_FAILED.of("评论正文超过 1000 字");
        }
        return body;
    }

    /**
     * 对外呈现的正文。
     *
     * <p>三层语义不能混：策略拒绝（内容闸门）→ 占位文案由决策给出；
     * 作者自删 / 举报折叠 → 状态占位文案，读者知道"这里发生过什么"但拿不到原文。
     */
    public String visibleBody(AccessDecision decision) {
        if (decision == null || !decision.allowed()) {
            return decision != null && decision.excerpt() != null ? decision.excerpt()
                    : AccessDecision.MASKED_EXCERPT;
        }
        return switch (status) {
            case VISIBLE -> body;
            case DELETED -> DELETED_PLACEHOLDER;
            case HIDDEN_BY_REPORT -> FOLDED_PLACEHOLDER;
            case POLICY_HIDDEN -> DELETED_PLACEHOLDER;
        };
    }

    public boolean readableByReaders() {
        return status.visibleToReaders();
    }

    public PublicId id() {
        return id;
    }

    public PublicId contentId() {
        return contentId;
    }

    public long tenantId() {
        return tenantId;
    }

    public PublicId authorId() {
        return authorId;
    }

    public boolean anonymous() {
        return anonymous;
    }

    public PublicId pseudonymId() {
        return pseudonymId;
    }

    /** 匿名展示昵称（V138）：null = 未分配（读侧经仓储 legacy 兜底派生，不落库）。 */
    public String anonAlias() {
        return anonAlias;
    }

    /** 匿名预设头像 key（V138 16 枚举）：与 {@link #anonAlias()} 同空同非空。 */
    public String anonAvatarKey() {
        return anonAvatarKey;
    }

    public VerificationStatus authorVerification() {
        return authorVerification;
    }

    public PublicId parentId() {
        return parentId;
    }

    public PublicId rootId() {
        return rootId;
    }

    public CommentStatus status() {
        return status;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public Instant deletedAt() {
        return deletedAt;
    }

    public int replyCount() {
        return replyCount;
    }

    public long lockVersion() {
        return lockVersion;
    }

    public boolean isTopLevel() {
        return parentId == null;
    }

    /** 对外公开的作者标识：匿名评论永远是别名。 */
    public PublicId exposedAuthorId() {
        return anonymous ? pseudonymId : authorId;
    }

    public String persistedBodyForStorage() {
        return body;
    }

    /** 本人私有管理列表读取正文；调用方必须先通过作者与租户范围查询授权。 */
    public String authorManagedBody() {
        return body;
    }
}
