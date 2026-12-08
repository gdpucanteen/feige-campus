package com.feige.v2.social.application;

import com.feige.v2.contracts.access.BusinessAction;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.kernel.anon.AnonymousPersona;
import com.feige.v2.kernel.anon.AnonymousPersonaGenerator;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.config.SocialOperationSettings;
import com.feige.v2.social.domain.Comment;
import com.feige.v2.social.domain.CommentMention;
import com.feige.v2.social.domain.CommentStatus;
import com.feige.v2.social.domain.CommentPin;
import com.feige.v2.social.domain.ContentInteractionVerb;
import com.feige.v2.social.domain.Notification;
import com.feige.v2.social.port.CommentMediaPort;
import com.feige.v2.social.port.CommentRepository;
import com.feige.v2.social.port.ContentAccessQueryPort;
import com.feige.v2.social.port.IdempotentCommandRepository;
import com.feige.v2.social.port.SensitiveWordScanPort;
import com.feige.v2.social.port.SocialActorQueryPort;

/**
 * 评论与楼中楼用例。
 *
 * <p>评论内容是"内容正文的延伸"，因此它的可见性与写权限都问 {@link ContentAccessQueryPort}：
 * 未认证用户既读不到认证用户内容下的评论，也发不出评论、回复不出通知正文。
 * 社交侧不复制一份判定逻辑（也不允许 import feige-content），这是跨上下文唯一的协作方式。
 */
public final class CommentApplicationService {
    private com.feige.v2.contracts.access.ActionDecisionPort actionDecisions;

    public void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort port) {
        this.actionDecisions = java.util.Objects.requireNonNull(port);
    }

    private void requireReadActions(ViewerAccess viewer, PublicId id, BusinessAction... actions) {
        if (actionDecisions != null) actionDecisions.require(viewer.actionActor(), id, null, actions);
    }

    private boolean canReadReplyPreview(ViewerAccess viewer, PublicId id) {
        try {
            requireReadActions(viewer, id, BusinessAction.FORUM_REPLIES_READ);
            return true;
        } catch (com.feige.v2.contracts.access.SchoolActionDenied denied) {
            return false;
        }
    }
    private com.feige.v2.social.port.FollowRepository mentionFollows;

    public void setMentionFollows(com.feige.v2.social.port.FollowRepository follows) {
        this.mentionFollows = java.util.Objects.requireNonNull(follows);
    }

    /** 楼中楼回复者预览上限（契约 {@code Comment.replyAuthors} maxItems 同源）。 */
    private static final int REPLY_PREVIEW_LIMIT = 3;

    /** 校园业务自然日口径（与签到/评论限额一致）：日界按 Asia/Shanghai 切。 */
    private static final java.time.ZoneId CAMPUS_ZONE = java.time.ZoneId.of("Asia/Shanghai");

    private final CommentRepository comments;
    private final ContentAccessQueryPort contentAccess;
    private final SocialActorQueryPort actors;
    private final IdempotentCommandRepository idempotency;
    private final NotificationApplicationService notifications;
    private final CommentMediaPort commentMedia;
    private final java.util.function.Supplier<SocialOperationSettings> settings;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;
    private final UserBlockApplicationService userBlocks;

    // 可选（评论发表结果埋点）：默认 noop，纯社交单测环境零感知；生产装配期由 bootstrap 注入。
    private volatile com.feige.v2.kernel.observability.V2Metrics metrics =
            com.feige.v2.kernel.observability.V2Metrics.noop();

    /** 业务指标端口：装配期由 bootstrap 在 compose 后注入。 */
    public void setMetrics(com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.metrics = metrics == null ? com.feige.v2.kernel.observability.V2Metrics.noop() : metrics;
    }

    // 可选（成长体系积分接线 2026-10-25）：评论成功 +2。默认 noop；bootstrap 注入吞异常适配器。
    private volatile com.feige.v2.kernel.growth.GrowthEventPort growth =
            com.feige.v2.kernel.growth.GrowthEventPort.NOOP;

    /** 成长体系接线端口：装配期由 bootstrap 注入。 */
    public void setGrowthEventPort(com.feige.v2.kernel.growth.GrowthEventPort growth) {
        this.growth = growth == null ? com.feige.v2.kernel.growth.GrowthEventPort.NOOP : growth;
    }

    /**
     * 可选（评论机审，2026-10-24 防注水）：本地敏感词扫描端口——与私信发送链（R-82）同一只
     * {@code JooqSensitiveWordRepository} Bean、同一张 {@code sensitive_word} 表。装配不到
     * （词表能力缺失）时跳过扫描，与内容链/私信链的降级语义一致：fail-safe 方向是"少过滤"，
     * 绝不因词表缺失而无法评论。开关 {@code social.commentMachineReviewEnabled} 在设置中心。
     */
    private volatile SensitiveWordScanPort sensitiveWords;

    public void setSensitiveWordScanPort(SensitiveWordScanPort sensitiveWords) {
        this.sensitiveWords = sensitiveWords;
    }

    /**
     * 可选（评论匿名 persona，V138 执行文档 §4.3/§4.5）：只注入密钥字节供给器，派生全走
     * {@link AnonymousPersonaGenerator} 静态口径——与内容侧 {@code ContentApplicationService}
     * 同一约定（kernel 生成器是纯静态工具，装配层无法也无需持有生成器实例）。
     *
     * <p>未装配（null，纯社交单测切片）：匿名评论按既有 pseudonym-only 行为继续，
     * anon_alias/anon_avatar_key 列保持 NULL（读侧由仓储按 pseudonymId 派生兜底）；
     * 已装配但密钥为空 → 匿名评论显式 {@code CAPABILITY_NOT_CONFIGURED} 拒绝（fail-closed），
     * 绝不发出无 persona 的匿名评论。非匿名评论完全不触碰本链路（零开销）。
     */
    private volatile java.util.function.Supplier<byte[]> personaSecrets;

    /** 匿名 persona 派生密钥供给器：装配期由 bootstrap 注入（与内容侧同一配置键同源）。 */
    public void setAnonymousPersonaSecretSupplier(java.util.function.Supplier<byte[]> personaSecrets) {
        this.personaSecrets = personaSecrets;
    }

    private volatile com.feige.v2.social.port.CommentPinLifecyclePort commentPins;
    private volatile CommentPinApplicationService commentPinQueries;
    private volatile com.feige.v2.social.port.CommentReactionStatsQueryPort reactionStats;

    public void setCommentReactionStatsQuery(com.feige.v2.social.port.CommentReactionStatsQueryPort query) {
        reactionStats = Objects.requireNonNull(query, "query");
    }

    public void setCommentPinLifecycle(com.feige.v2.social.port.CommentPinLifecyclePort commentPins) {
        this.commentPins = Objects.requireNonNull(commentPins, "commentPins");
        if (commentPins instanceof CommentPinApplicationService service) this.commentPinQueries = service;
    }

    public record PinnedCommentView(CommentView comment, CommentPin.Source source) { }

    public Optional<PinnedCommentView> pinnedComment(ViewerAccess viewer, PublicId contentId) {
        requireReadActions(viewer, contentId, BusinessAction.FORUM_DETAIL, BusinessAction.FORUM_COMMENTS_READ);
        AccessDecision decision = contentAccess.decideRead(viewer, contentId);
        if (!decision.allowed()) return Optional.empty();
        CommentPinApplicationService pinQueries = commentPinQueries;
        if (pinQueries == null) return Optional.empty();
        return pinQueries.effectivePin(viewer.activeTenantId(), contentId).flatMap(pin ->
                comments.findById(pin.commentId()).filter(c -> c.tenantId() == viewer.activeTenantId()
                        && c.contentId().equals(contentId) && c.status() == CommentStatus.VISIBLE)
                        .map(comment -> {
                            var handles = resolveHandles(List.of(comment), List.of());
                            return new PinnedCommentView(view(comment, decision, handles.get(comment.authorId()),
                                    null, viewer.actorId()), pin.source());
                        }));
    }

    public CommentApplicationService(CommentRepository comments, ContentAccessQueryPort contentAccess,
                                     SocialActorQueryPort actors, IdempotentCommandRepository idempotency,
                                     NotificationApplicationService notifications, CommentMediaPort commentMedia,
                                     java.util.function.Supplier<SocialOperationSettings> settings, TimeProvider time,
                                     UnitOfWork unitOfWork,
                                     UserBlockApplicationService userBlocks) {
        this.comments = Objects.requireNonNull(comments, "comments");
        this.contentAccess = Objects.requireNonNull(contentAccess, "contentAccess");
        this.actors = Objects.requireNonNull(actors, "actors");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.commentMedia = Objects.requireNonNull(commentMedia, "commentMedia");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.userBlocks = Objects.requireNonNull(userBlocks, "userBlocks");
    }

    /**
     * 评论视图。
     *
     * @param body 已按"内容决策 + 评论状态"三层语义处理过的文本
     * @param denied 该条评论是否因内容策略被丢弃（列表里通常整条不出现）
     * @param mediaIds 配图引用（契约 {@code Comment.mediaIds}，构造期经媒体闸校验后冻结；
     *                 空表序列化为缺席）
     * @param replyAuthors 楼中楼回复者预览（契约 {@code Comment.replyAuthors}，≤3 位可见回复作者，
     *                     与评论作者同一套匿名别名/脱敏口径）。只在一级评论列表（{@link #thread}）
     *                     填充：客户端折叠态头像堆叠无需先展开楼层；其余路径为 {@code null}（序列化缺席）。
     * @param authorPersona 匿名评论的 persona（G4 读侧统一，V138）：昵称 + 预设头像 key；
     *                      非匿名或 persona 不可得（能力未装配切片）为 {@code null}（序列化缺席）
     */
    public record CommentView(PublicId commentId, PublicId contentId, PublicId parentId, PublicId rootId,
                              String body, PublicId exposedAuthorId, String authorHandle, boolean maskedAuthor,
                              CommentStatus status, boolean denied, ErrorCode denial, int replyCount,
                              List<PublicId> mediaIds, List<ReplyAuthor> replyAuthors,
                              java.time.Instant createdAt, AnonymousPersona authorPersona,
                              Boolean ownedByViewer, ReplyTarget replyTarget,
                              Long actualReactionCount, Long reactionCount) {

        public CommentView(PublicId commentId, PublicId contentId, PublicId parentId, PublicId rootId,
                           String body, PublicId exposedAuthorId, String authorHandle, boolean maskedAuthor,
                           CommentStatus status, boolean denied, ErrorCode denial, int replyCount,
                           List<PublicId> mediaIds, List<ReplyAuthor> replyAuthors, java.time.Instant createdAt,
                           AnonymousPersona authorPersona, Boolean ownedByViewer, ReplyTarget replyTarget) {
            this(commentId, contentId, parentId, rootId, body, exposedAuthorId, authorHandle, maskedAuthor,
                    status, denied, denial, replyCount, mediaIds, replyAuthors, createdAt, authorPersona,
                    ownedByViewer, replyTarget, null, null);
        }

        public CommentView(PublicId commentId, PublicId contentId, PublicId parentId, PublicId rootId,
                           String body, PublicId exposedAuthorId, String authorHandle, boolean maskedAuthor,
                           CommentStatus status, boolean denied, ErrorCode denial, int replyCount,
                           List<PublicId> mediaIds, List<ReplyAuthor> replyAuthors, java.time.Instant createdAt,
                           AnonymousPersona authorPersona, Boolean ownedByViewer) {
            this(commentId, contentId, parentId, rootId, body, exposedAuthorId, authorHandle, maskedAuthor,
                    status, denied, denial, replyCount, mediaIds, replyAuthors, createdAt, authorPersona,
                    ownedByViewer, null);
        }

        /** 历史口径便捷构造（无 persona/本人位）：供 web 出口与既有测试逐步迁移。 */
        public CommentView(PublicId commentId, PublicId contentId, PublicId parentId, PublicId rootId,
                           String body, PublicId exposedAuthorId, String authorHandle, boolean maskedAuthor,
                           CommentStatus status, boolean denied, ErrorCode denial, int replyCount,
                           List<PublicId> mediaIds, List<ReplyAuthor> replyAuthors,
                           java.time.Instant createdAt) {
            this(commentId, contentId, parentId, rootId, body, exposedAuthorId, authorHandle, maskedAuthor, status,
                    denied, denial, replyCount, mediaIds, replyAuthors, createdAt, null, null);
        }

        public CommentView {
            if (!denied && body == null) {
                throw new V2Exception(ErrorCode.VALIDATION_FAILED, "评论视图缺少正文文本");
            }
            if (denied && (exposedAuthorId != null || (replyAuthors != null && !replyAuthors.isEmpty()))) {
                throw new V2Exception(ErrorCode.CONTENT_VISIBILITY_DENIED, "被拒评论不得披露作者标识");
            }
            // 防御性拷贝：视图是只读快照，不与调用方/持久层共享可变 List（SpotBugs EI_EXPOSE_REP/REP2）。
            mediaIds = mediaIds == null ? List.of() : List.copyOf(mediaIds);
            replyAuthors = replyAuthors == null ? null : List.copyOf(replyAuthors);
        }

        /** 返回不可变副本（SpotBugs EI_EXPOSE_REP）。 */
        @Override
        public List<PublicId> mediaIds() {
            return List.copyOf(mediaIds);
        }

        /** replyAuthors 允许缺席（null）；存在时返回不可变副本。 */
        @Override
        public List<ReplyAuthor> replyAuthors() {
            return replyAuthors == null ? null : List.copyOf(replyAuthors);
        }
    }

    /**
     * 楼中楼回复者预览项（契约 {@code AuthorSnapshotPublic} 的领域侧形状，不含认证状态——
     * 读取路径不披露认证位，与 {@code CommentView} 作者口径一致）。
     *
     * @param persona 匿名回复者的 persona（G4 读侧统一，V138）；非匿名或不可得为 {@code null}
     */
    public record ReplyTarget(PublicId commentId, CommentStatus state, ReplyAuthor author, String excerpt) { }

    public record ReplyAuthor(PublicId authorId, String handle, boolean masked, AnonymousPersona persona) {

        /** 历史口径便捷构造（无 persona）：供既有调用与测试逐步迁移。 */
        public ReplyAuthor(PublicId authorId, String handle, boolean masked) {
            this(authorId, handle, masked, null);
        }
    }

    // ------------------------------------------------------------------ 发表

    public CommentView post(SocialCommandContext ctx, PublicId contentId, String body, boolean anonymous) {
        return post(ctx, contentId, body, anonymous, null);
    }

    /** 发表评论（带配图）：媒体闸先裁（存在/归属/AVAILABLE/仅图片/去重/≤9），聚合再冻结引用。 */
    public CommentView post(SocialCommandContext ctx, PublicId contentId, String body, boolean anonymous,
                            List<PublicId> mediaIds) {
        return post(ctx, contentId, body, anonymous, mediaIds, List.of());
    }

    public CommentView post(SocialCommandContext ctx, PublicId contentId, String body, boolean anonymous,
                            List<PublicId> mediaIds, List<CommentMention> mentions) {
        return write(ctx, contentId, null, body, anonymous, mediaIds, ContentInteractionVerb.COMMENT, null, null, mentions);
    }

    public CommentView reply(SocialCommandContext ctx, PublicId contentId, PublicId parentCommentId, String body,
                             boolean anonymous) {
        if (parentCommentId == null) {
            throw ErrorCode.VALIDATION_FAILED.of("回复必须指定被回复的评论");
        }
        return reply(ctx, contentId, parentCommentId, body, anonymous, null);
    }

    /** 楼中楼回复（带配图，与主评论同口径同闸）。 */
    public CommentView reply(SocialCommandContext ctx, PublicId contentId, PublicId parentCommentId, String body,
                             boolean anonymous, List<PublicId> mediaIds) {
        return reply(ctx, contentId, parentCommentId, body, anonymous, mediaIds, null);
    }

    /**
     * 楼中楼回复（P0-3 全参，2026-11-06）：{@code replyToAccountId} 是被@回复的作者（可选）。
     */
    public CommentView reply(SocialCommandContext ctx, PublicId contentId, PublicId parentCommentId, String body,
                             boolean anonymous, List<PublicId> mediaIds, PublicId replyToAccountId) {
        if (parentCommentId == null) {
            throw ErrorCode.VALIDATION_FAILED.of("回复必须指定被回复的评论");
        }
        return write(ctx, contentId, parentCommentId, body, anonymous, mediaIds, ContentInteractionVerb.REPLY,
                replyToAccountId, replyToAccountId == null ? parentCommentId : null, List.of());
    }

    /**
     * 楼中楼回复的 REST 入口（契约 {@code POST /api/v2/comments/{id}/replies}）：
     * 路径里只有父评论 ID，内容 ID 由父评论事实反查——由客户端提交内容 ID 会引入
     * "评论挂在 A 内容下、父评论属于 B 内容"的伪造面。
     */
    public CommentView replyTo(SocialCommandContext ctx, PublicId parentCommentId, String body, boolean anonymous) {
        return replyTo(ctx, parentCommentId, body, anonymous, null, null);
    }

    /** 楼中楼回复的 REST 入口（带配图）。 */
    public CommentView replyTo(SocialCommandContext ctx, PublicId parentCommentId, String body, boolean anonymous,
                               List<PublicId> mediaIds) {
        return replyTo(ctx, parentCommentId, body, anonymous, mediaIds, null);
    }

    /**
     * 楼中楼回复的 REST 入口（P0-3 全参，2026-11-06）：{@code replyToCommentId} 是<b>被@的那条
     * 回复</b>的 ID（可选）——传路径 ID（楼层本身）或不传 = 直接回复楼层，REPLY 通知回退楼层作者
     * （历史口径）；传该楼层下某条回复的 ID = 被@那位成为通知收件人。身份由服务端从目标评论
     * 反查，绝不信任客户端传账号 ID。
     */
    public CommentView replyTo(SocialCommandContext ctx, PublicId parentCommentId, String body, boolean anonymous,
                               List<PublicId> mediaIds, PublicId replyToCommentId) {
        return replyTo(ctx, parentCommentId, body, anonymous, mediaIds, replyToCommentId, List.of());
    }

    public CommentView replyTo(SocialCommandContext ctx, PublicId parentCommentId, String body, boolean anonymous,
                               List<PublicId> mediaIds, PublicId replyToCommentId, List<CommentMention> mentions) {
        Comment parent = load(parentCommentId);
        return write(ctx, parent.contentId(), parent.id(), body, anonymous, mediaIds, ContentInteractionVerb.REPLY,
                null, replyToCommentId == null ? parent.id() : replyToCommentId, mentions);
    }

    /**
     * 解析被@目标（P0-3）：目标 == 楼层或不传 → 直接回复楼层（null）；目标是楼层下的回复行 →
     * 该行作者；不属于本楼层 / 已删或折叠 → 400/409。
     */
    private PublicId resolveReplyToAccount(SocialCommandContext ctx, Comment parent, PublicId replyToCommentId) {
        if (replyToCommentId == null || replyToCommentId.equals(parent.id())) {
            return null;
        }
        Comment target = lockReplyTarget(replyToCommentId);
        if (target.tenantId() != parent.tenantId() || !target.contentId().equals(parent.contentId()) || !target.rootId().equals(parent.rootId())
                || target.parentId() == null || !target.parentId().equals(parent.id())) {
            throw ErrorCode.VALIDATION_FAILED.of("被回复的评论不属于该楼层");
        }
        if (target.status() != CommentStatus.VISIBLE) {
            throw ErrorCode.CONFLICT.of("被回复的评论当前不可回复: " + target.status());
        }
        requireReadActions(ctx.viewerAccess(), target.id(), BusinessAction.FORUM_REPLIES_READ);
        return target.authorId();
    }

    private CommentView write(SocialCommandContext ctx, PublicId contentId, PublicId parentCommentId, String body,
                              boolean anonymous, List<PublicId> mediaIds, ContentInteractionVerb verb,
                              PublicId replyToAccountId, PublicId replyToCommentId, List<CommentMention> mentions) {
        // 匿名只允许用于论坛主帖；评论与回复不能创建匿名身份。历史匿名评论仍保留读取能力。
        if (anonymous) {
            throw ErrorCode.VALIDATION_FAILED.of("评论和回复不支持匿名发布");
        }
        if (actionDecisions != null) {
            var actions = new ArrayList<BusinessAction>();
            requireReadActions(ctx.viewerAccess(), contentId, BusinessAction.FORUM_DETAIL);
            actions.add(parentCommentId == null ? BusinessAction.FORUM_COMMENT_CREATE : BusinessAction.FORUM_REPLY_CREATE);
            if (mediaIds != null && !mediaIds.isEmpty()) actions.add(BusinessAction.FORUM_POST_ATTACHMENT);
            if (mentions != null && !mentions.isEmpty()) actions.add(BusinessAction.FORUM_MENTION);
            actionDecisions.require(ctx.tenant(), parentCommentId == null ? contentId : parentCommentId, null, actions);
        }
        // 评论总开关（forum_setting social.commentingEnabled）：0=管理员关闭评论/回复。在事务、
        // 幂等占有与落库之前如实抛 CONFLICT，绝不静默丢评论。默认 1=行为不变。
        if (settings.get().commentingEnabled() != 1) {
            throw ErrorCode.CONFLICT.of("评论功能当前关闭，请稍后再试");
        }
        return unitOfWork.inTransaction(
                () -> writeInTx(ctx, contentId, parentCommentId, body, anonymous, mediaIds, verb, replyToAccountId, replyToCommentId, mentions));
    }

    /**
     * 发表/回复整链（幂等占有 + 评论 + 父评论计数 + 通知镜像）一个工作单元：
     * 异常时整体回滚，占有行随之消失——原先的 catch+abandon 手工补偿被回滚取代。
     */
    private CommentView writeInTx(SocialCommandContext ctx, PublicId contentId, PublicId parentCommentId,
                                  String body, boolean anonymous, List<PublicId> mediaIds,
                                  ContentInteractionVerb verb, PublicId replyToAccountId, PublicId replyToCommentId, List<CommentMention> mentions) {
        try {
            return writeInTxTracked(ctx, contentId, parentCommentId, body, anonymous, mediaIds, verb,
                    replyToAccountId, replyToCommentId, mentions);
        } catch (RuntimeException ex) {
            // 与 contentPublish 同口径：事务内任何校验/权限/持久化异常都算一次失败；重放早退在 tracked
            // 方法内提前 return，不经过这里也不计新成功。
            metrics.commentCreate("failure", anonymous);
            throw ex;
        }
    }

    private CommentView writeInTxTracked(SocialCommandContext ctx, PublicId contentId, PublicId parentCommentId,
                                  String body, boolean anonymous, List<PublicId> mediaIds,
                                  ContentInteractionVerb verb, PublicId replyToAccountId, PublicId replyToCommentId, List<CommentMention> mentions) {
        long contentTenant = contentAccess.tenantOf(contentId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("评论内容不存在或已删除"));
        // 评论只能落在当前安全租户的内容下：跨校评论会让"哪所学校的策略生效"变成二义问题。
        ctx.tenant().requireSameTenant(contentTenant);
        AccessDecision decision = contentAccess.decideInteract(ctx.viewerAccess(), contentId, verb);
        if (!decision.allowed()) {
            // 读不到正文的人不允许评论：否则评论区变成"绕过闸门看内容是否存在"的探针。
            throw new V2Exception(decision.errorCodeOrDefault(), "当前身份不能在该内容下发言");
        }
        if (contentAccess.deleted(contentId)) {
            throw ErrorCode.CONTENT_DELETED.of("内容已删除，不能再评论");
        }
        AuthorSnapshot author = actors.findActor(ctx.actorId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("评论者不存在"));
        if (!author.active()) {
            throw new V2Exception(ErrorCode.ACCOUNT_DISABLED, "账号已停用，不能发表评论");
        }
        if (author.mutedNow(time.now())) {
            throw new V2Exception(ErrorCode.ACCOUNT_MUTED, author.mutedMessage(time.now()));
        }
        // P2-10 拉黑隔离（评论面）：与私信面同一双向静默口径——A 拉黑 B（或反向）后，
        // B 不得在 A 的内容下评论。任何写之前拒绝；回复 A 的评论即使在第三方内容下也被
        // 下面的父评论闸拦住。
        contentAccess.ownerForNotification(contentId).ifPresent(owner ->
                userBlocks.requireNotBlocked(ctx.tenantId(), ctx.actorId(), owner));

        // 幂等键带父评论维度（B2）：同键"先顶层后回复"此前会静默返回第一条评论——
        // 顶层与回复是两个动作事实，开放 API 面下不能共用一个作用域。
        String action = "comment." + verb.name().toLowerCase() + ":" + contentId.value()
                + (parentCommentId == null ? "" : ":reply:" + parentCommentId.value());
        List<CommentMention> selected = mentions == null ? List.of() : mentions;
        if (selected.size() > 10 || selected.stream().anyMatch(java.util.Objects::isNull)) {
            throw ErrorCode.VALIDATION_FAILED.of("每条评论最多提及 10 人");
        }
        String scope = ctx.scopedKey(action);
        CommentView replayed = replayOf(scope, ctx, replyToCommentId, body, anonymous, mediaIds, selected);
        if (replayed != null) {
            return replayed;
        }
        // 防注水三闸（2026-10-24，全部在幂等占有之前、重放之后——重放必须无条件放行）：
        requireCadence(ctx, verb);
        requireMachineReview(ctx, body, anonymous);
        com.feige.v2.social.port.IdempotentCommandRepository.State startState =
                idempotency.start(scope, ctx.actorId(), action);
        if (startState == com.feige.v2.social.port.IdempotentCommandRepository.State.REPLAY) {
            // P2-7：existingResult 读空后、start 前对方 complete 的竞态窗口——REPLAY 说明占位行
            // 已完成，按已存结果重放返回，绝不落入业务执行段（重复发评论）。
            CommentView raced = replayOf(scope, ctx, replyToCommentId, body, anonymous, mediaIds, selected);
            if (raced != null) {
                return raced;
            }
            throw ErrorCode.IDEMPOTENT_REPLAY.of("幂等键已由先前请求完成，重放读取失败");
        }
        idempotency.requireProceed(startState);
        // 配图闸（没有材料就不要惊动媒体子系统）：校验通过才允许引用进聚合；
        // 对象存储未装配且携带配图 → 拒绝式实现抛错（如实失败，不静默丢图）。
        List<PublicId> safeMediaIds = mediaIds == null || mediaIds.isEmpty() ? null : mediaIds;
        if (safeMediaIds != null) {
            commentMedia.requireAttachableImages(ctx.tenantId(), ctx.actorId(), safeMediaIds);
        }
        // 别名掺入帖级作用域（G6 防跨帖关联，V138）：同一用户跨帖 authorId 不同。
        PublicId pseudonym = anonymous ? actors.pseudonymForScope(ctx.actorId(), ctx.tenantId(), contentId) : null;
        // 匿名 persona 解析（V138 §4.3，见 resolveAnonymousPersona）：非匿名返回 null（零开销）。
        AnonymousPersona persona = resolveAnonymousPersona(ctx, contentId, anonymous);
        VerificationStatus frozen = ctx.verification();
        Comment comment;
        if (parentCommentId == null) {
            comment = Comment.post(PublicId.random(), contentId, ctx.tenantId(), ctx.actorId(), anonymous,
                    pseudonym, frozen, body, time.now(), safeMediaIds,
                    persona == null ? null : persona.alias(), persona == null ? null : persona.avatarKey());
            comments.insert(comment);
        } else {
            Comment parent = lockReplyTarget(parentCommentId);
            requireReadActions(ctx.viewerAccess(), parent.rootId(), BusinessAction.FORUM_COMMENTS_READ);
            if (parent.parentId() != null) requireReadActions(ctx.viewerAccess(), parent.id(), BusinessAction.FORUM_REPLIES_READ);
            ctx.tenant().requireSameTenant(parent.tenantId());
            if (!parent.contentId().equals(contentId)) {
                throw ErrorCode.VALIDATION_FAILED.of("被回复的评论不属于该内容");
            }
            Comment threadRoot = parent.parentId() == null ? parent : load(parent.rootId());
            if (threadRoot.anonymous()) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("评论不存在");
            }
            // 父评论状态守卫（B2）：已删/被举报折叠的楼层不能续楼——治理绕过口（折叠后
            // 继续在楼下对话）与"删评静默复活"都从这里堵住；可见性已在上面的内容闸统一裁决。
            if (parent.status() != CommentStatus.VISIBLE) {
                throw ErrorCode.CONFLICT.of("被回复的评论当前不可回复: " + parent.status());
            }
            // P2-10 拉黑隔离（父评论面）：被回复人是拉黑关系中的任一方时拒绝——即使在第三方
            // 内容下，回复 A 的评论也不能成为绕过拉黑的通道。
            userBlocks.requireNotBlocked(ctx.tenantId(), ctx.actorId(), parent.authorId());
            if (replyToCommentId != null) {
                replyToAccountId = resolveReplyToAccount(ctx, parent, replyToCommentId);
            }
            if (replyToAccountId != null) {
                userBlocks.requireNotBlocked(ctx.tenantId(), ctx.actorId(), replyToAccountId);
            }
            comment = Comment.reply(parent, PublicId.random(), ctx.actorId(), anonymous, pseudonym, frozen, body,
                    time.now(), safeMediaIds,
                    persona == null ? null : persona.alias(), persona == null ? null : persona.avatarKey(),
                    replyToAccountId, replyToCommentId);
            comments.insert(comment);
            // 刻意不回写父评论（论坛 P1-13）：reply_count 在读侧按 root_id 子查询推导
            // （JooqCommentRepository.REPLY_COUNT），父行没有任何需要持久化的状态；
            // 此前对父行的 CAS 更新让热评下的并发回复互相挤掉（后提交者整个事务回滚 409）。
        }
        if (!selected.isEmpty()) {
            validateMentions(ctx, body, selected);
            comments.storeMentions(comment.id(), selected);
        }
        idempotency.complete(scope, comment.id().value());
        notifyAuthors(ctx, contentId, comment, persona, selected);
        metrics.commentCreate("success", anonymous);
        // 成长体系：评论/回复成功 +2。重放在 replayOf 早退，不会重复加分。
        growth.awardPoints(ctx.actorId(), "COMMENT", "comment:" + comment.id().value());
        return project(List.of(comment), decision, ctx.actorId()).getFirst();
    }

    /**
     * 匿名评论的 persona 解析（V138 执行文档 §4.3，D1 同帖恒定 / D10 存量兜底）。
     *
     * <ol>
     *   <li><b>楼主评论自己的匿名帖</b>：复用帖主 persona——楼中楼同名 + 既有「作者」标，身份自洽；</li>
     *   <li><b>本人在本帖已有匿名评论</b>（含已删/折叠行）：复用——"删光重评仍是同一个秋天的木"；
     *       复用判定走 {@code findAuthorPersonaInThread}（直读列，存量 NULL 列不派生 legacy）；</li>
     *   <li><b>新身份</b>：冲突集 = 帖主 persona ∪ 本帖全部匿名行 persona，{@code attempt} 跳占，
     *       attempt 耗尽落 kernel 兜底昵称——同 (帖, 人) 恒定，仍由种子确定性派生。</li>
     * </ol>
     *
     * <p>fail-closed 分层（与内容侧 {@code assignOwnerPersonaInTx} 同口径）：密钥供给器未装配
     * （纯社交单测切片）返回 null——匿名评论按既有 pseudonym-only 行为落库，persona 列 NULL；
     * 已装配但密钥为空 → 显式 {@code CAPABILITY_NOT_CONFIGURED}，绝不发出无 persona 的匿名评论。
     * 非匿名评论完全不触碰本方法（fact/冲突集查询只在匿名分支发出，零额外开销）。
     */
    private AnonymousPersona resolveAnonymousPersona(SocialCommandContext ctx, PublicId contentId,
                                                     boolean anonymous) {
        if (!anonymous) {
            return null;
        }
        java.util.function.Supplier<byte[]> secrets = this.personaSecrets;
        if (secrets == null) {
            return null;
        }
        // persona 解析在幂等占有之后、落库之前；contentId 存在性已在本方法开头校验过
        // （tenantOf 404），fact 再次落空属并发删除窗口，按同一 404 口径拒绝。
        ContentAccessQueryPort.ContentPersonaFact fact = contentAccess.personaFactOf(contentId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("评论内容不存在或已删除"));
        // 1) 楼主匿名帖：帖主 persona 已由发布链固化（发布失败即无此行），缺席按新身份继续。
        if (fact.contentAnonymous() && fact.authorId().equals(ctx.actorId())) {
            return fact.contentPersona().orElse(null);
        }
        // 2) 本人已在本帖有匿名评论（含已删/折叠行）：复用。
        Optional<AnonymousPersona> mine = comments.findAuthorPersonaInThread(contentId, ctx.actorId());
        if (mine.isPresent()) {
            return mine.get();
        }
        // 3) 新身份：占用冲突集（帖主 alias + 本帖全部匿名行 alias），attempt 只平移昵称索引。
        java.util.Set<AnonymousPersona> occupied = new java.util.HashSet<>(comments.findThreadPersonas(contentId));
        fact.contentPersona().ifPresent(occupied::add);
        java.util.Set<String> occupiedAliases = new java.util.HashSet<>();
        occupied.forEach(candidate -> occupiedAliases.add(candidate.alias()));
        byte[] secret = secrets.get();
        if (secret == null || secret.length == 0) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("匿名评论能力未配置（persona 派生密钥缺失）");
        }
        byte[] seed = AnonymousPersonaGenerator.deriveSeed(secret, contentId.value(), ctx.actorId().value());
        for (int attempt = 0; attempt < AnonymousPersonaGenerator.MAX_ATTEMPTS; attempt++) {
            AnonymousPersona candidate = AnonymousPersonaGenerator.derive(seed, attempt);
            if (!occupiedAliases.contains(candidate.alias())) {
                return candidate;
            }
        }
        return AnonymousPersonaGenerator.deriveFallback(seed);
    }

    // ------------------------------------------------------------------ 防注水（2026-10-24）

    /**
     * 发表节奏闸：冷却间隔 + 每日总量，阈值全部来自设置中心（{@code social.commentIntervalSeconds} /
     * {@code social.commentDailyLimit}），0 = 对应闸关闭。设置热生效（供给器每次现读）。
     *
     * <p>口径：两条闸都以<b>真实发言行</b>计（含已删/被折叠行）——"发一条删一条"和"发一条被折叠一条"
     * 都不能洗掉节奏事实，否则注水者只要配一个自动删评脚本就能绕过。重放在闸之前：弱网重试不因
     * 冷却被误拒（同一幂等键永远返回首次结果）。
     */
    private void requireCadence(SocialCommandContext ctx, ContentInteractionVerb verb) {
        SocialOperationSettings current = settings.get();
        java.time.Instant now = time.now();
        if (current.commentIntervalSeconds() > 0) {
            java.time.Instant last = comments.lastAuthoredAt(ctx.tenantId(), ctx.actorId()).orElse(null);
            if (last != null) {
                long elapsed = java.time.Duration.between(last, now).getSeconds();
                if (elapsed < current.commentIntervalSeconds()) {
                    // 时钟回拨时 elapsed 为负：先夹到 0，否则提示会变成"请休息 -N 秒"。
                    long remaining = current.commentIntervalSeconds() - Math.max(0L, elapsed);
                    throw new V2Exception(ErrorCode.RATE_LIMITED, (verb == ContentInteractionVerb.REPLY
                            ? "回复太快了，请休息 " : "评论太快了，请休息 ")
                            + remaining + " 秒再发表");
                }
            }
        }
        if (current.commentDailyLimit() > 0) {
            // "今日"按校园自然日（Asia/Shanghai）切，而不是 UTC 零点：
            // UTC 日界在东八区落在本地 08:00，凌晨发帖会被记到"昨天"、08:00 又凭空多一轮额度。
            java.time.Instant dayStart = now.atZone(CAMPUS_ZONE).toLocalDate()
                    .atStartOfDay(CAMPUS_ZONE).toInstant();
            long authoredToday = comments.countAuthoredSince(ctx.tenantId(), ctx.actorId(), dayStart);
            if (authoredToday >= current.commentDailyLimit()) {
                throw new V2Exception(ErrorCode.RATE_LIMITED,
                        "今日评论数已达上限（" + current.commentDailyLimit() + " 条），明天再来吧");
            }
        }
    }

    /**
     * 评论机审闸（开关 {@code social.commentMachineReviewEnabled}）：本地敏感词命中即拒
     * （{@code COMMENT_REJECTED}），不落库、不通知、不产生折叠行。词表端口缺席 = 跳过
     * （与内容链/私信链同语义）。微信 msg_sec_check 对评论暂不接入——它需要作者 openid
     * 的逐次 RTT，评论高频路径不上；本地词表 + 举报折叠已覆盖主治理面。
     */
    private void requireMachineReview(SocialCommandContext ctx, String body, boolean anonymous) {
        if (body == null || body.isBlank() || settings.get().commentMachineReviewEnabled() != 1) {
            return;
        }
        SensitiveWordScanPort words = this.sensitiveWords;
        if (words == null) {
            return;
        }
        if (words.firstHit(ctx.tenantId(), body).isPresent()) {
            metrics.commentCreate("machine_rejected", anonymous);
            throw new V2Exception(ErrorCode.COMMENT_REJECTED, "评论内容未通过安全审核，请修改后再发表");
        }
    }

    // ------------------------------------------------------------------ 治理视角（管理端，2026-10-24）

    /**
     * 管理端按内容取评论（治理视角）：<b>不过滤状态</b>、正文给原文（{@code persistedBodyForStorage()}，
     * 含被删/被折叠楼层的原始文本，供取证）、作者给真实 ID + 匿名标志（治理侧不重演读者脱敏，
     * 与"管理员揭示匿名真实身份"同一治理口径）。租户谓词由仓储实现强制。
     */
    public CursorPage<AdminCommentView> adminThread(long tenantId, PublicId contentId, String cursor, int limit) {
        CursorPage<Comment> page = comments.adminPageOfContent(tenantId, contentId, cursor,
                settings.get().clamp(limit, settings.get().commentPageSize()));
        Map<PublicId, com.feige.v2.social.port.CommentReactionStatsQueryPort.Stats> stats = Map.of();
        if (reactionStats != null && !page.items().isEmpty())
            stats = reactionStats.byCommentIds(tenantId, page.items().stream().map(Comment::id).toList());
        Map<PublicId, com.feige.v2.social.port.CommentReactionStatsQueryPort.Stats> resolvedStats = stats;
        Map<PublicId, java.util.Set<CommentPin.Source>> pinSourcesByComment = new java.util.HashMap<>();
        if (commentPinQueries != null) {
            commentPinQueries.statesByContent(tenantId, contentId).forEach(pin ->
                    pinSourcesByComment.computeIfAbsent(pin.commentId(), ignored -> new java.util.HashSet<>())
                            .add(pin.source()));
        }
        List<AdminCommentView> views = page.items().stream().map(row -> {
            java.util.Set<CommentPin.Source> sources = pinSourcesByComment.getOrDefault(row.id(), java.util.Set.of());
            return AdminCommentView.of(row, resolvedStats.get(row.id()), sources);
        }).toList();
        return new CursorPage<>(views, page.nextCursor(), page.hasMore());
    }

    /**
     * 管理端按作者取评论（2026-11-08 时间线扩类）：与 adminThread 同一口径——不过滤状态、
     * 正文给原文（persistedBodyForStorage）、作者给真实 ID。租户谓词由仓储实现强制。
     */
    public CursorPage<AdminCommentView> adminCommentsByAuthor(long tenantId, PublicId authorId, String cursor, int limit) {
        CursorPage<Comment> page = comments.adminPageByAuthor(tenantId, authorId, cursor,
                settings.get().clamp(limit, settings.get().commentPageSize()));
        List<AdminCommentView> views = page.items().stream().map(AdminCommentView::of).toList();
        return new CursorPage<>(views, page.nextCursor(), page.hasMore());
    }

    /** 管理端评论行（契约 {@code AdminCommentView}）：status 是原文状态词，前端负责翻中文。 */
    public record AdminCommentView(PublicId commentId, PublicId contentId, PublicId parentId, PublicId rootId,
                                   String body, PublicId authorId, boolean anonymous, String status,
                                   int replyCount, java.time.Instant createdAt, Long actualReactionCount,
                                   Long adjustment, Long reactionCount, boolean authorPinned, boolean adminPinned) {

        static AdminCommentView of(Comment comment) { return of(comment, null, java.util.Set.of()); }

        static AdminCommentView of(Comment comment,
                com.feige.v2.social.port.CommentReactionStatsQueryPort.Stats stats,
                java.util.Set<CommentPin.Source> pinSources) {
            return new AdminCommentView(comment.id(), comment.contentId(), comment.parentId(), comment.rootId(),
                    comment.persistedBodyForStorage(), comment.authorId(), comment.anonymous(),
                    comment.status().name(), comment.replyCount(), comment.createdAt(),
                    stats == null ? null : stats.actualReactionCount(),
                    stats == null ? null : stats.adjustment(), stats == null ? null : stats.reactionCount(),
                    pinSources.contains(CommentPin.Source.AUTHOR), pinSources.contains(CommentPin.Source.ADMIN));
        }
    }

    // ------------------------------------------------------------------ 读取

    /**
     * 评论线（顶层 + 楼中楼预览）。
     *
     * <p>无权时整线丢弃且<b>不返回游标</b>：返回游标等于告诉调用方"下面还有内容"，
     * 那本身就是被保护的信息。
     */
    public CursorPage<CommentView> thread(ViewerAccess viewer, PublicId contentId, String cursor, int limit) {
        return thread(viewer, contentId, cursor, limit, false);
    }

    /**
     * @param hottest 热度序（回复数降序、id 收尾，论坛审查 Phase 2 落地，替代此前的
     *                {@code CAPABILITY_NOT_CONFIGURED} 503）；NEWEST 恒为时间倒序。
     */
    public CursorPage<CommentView> thread(ViewerAccess viewer, PublicId contentId, String cursor, int limit,
                                          boolean hottest) {
        requireReadActions(viewer, contentId, BusinessAction.FORUM_DETAIL, BusinessAction.FORUM_COMMENTS_READ);
        AccessDecision decision = contentAccess.decideRead(viewer, contentId);
        if (!decision.allowed()) {
            return CursorPage.empty();
        }
        CursorPage<Comment> page = comments.topLevelOf(contentId, cursor,
                settings.get().clamp(limit, settings.get().commentPageSize()), hottest);
        // 楼中楼预览批量取数：一次 IN 查询拿本页全部根评论的最新回复，内存按 rootId 分组，
        // 杜绝"每条顶层评论一次小查询"的 N+1。
        List<Comment> topLevel = page.items();
        boolean allowReplies = canReadReplyPreview(viewer, contentId);
        java.util.Map<PublicId, List<Comment>> repliesByRoot = topLevel.isEmpty() || !allowReplies
                ? java.util.Map.of()
                : comments.recentRepliesByRootIds(topLevel.stream().map(Comment::id).toList(),
                        REPLY_PREVIEW_LIMIT + 2);
        // 评论面句柄批查（A1，与详情内嵌评论出口 JooqCommentThreadQueryAdapter 的 account join
        // 对齐）：本页顶层 + 楼中楼预览的实名作者一次 IN 取 display_name——整页实名昵称不再
        // 显示 authorId 前 8 位（"0192ab3c"）；匿名行不进集合（零开销），缺席作者（注销/读不到）
        // 由 handleOf 回落前缀占位。
        List<Comment> previewReplies = topLevel.isEmpty() ? List.of()
                : repliesByRoot.values().stream().flatMap(java.util.List::stream).toList();
        java.util.Map<PublicId, String> handles = resolveHandles(topLevel, previewReplies);
        List<CommentView> views = new ArrayList<>(topLevel.size());
        for (Comment comment : topLevel) {
            // P1-3 三出口统一：已删楼层只出占位——回复数归零、回复者预览剥离。replies 端点对
            // DELETED root 恒空页（刻意封死"曾经有回复+回复者是谁"的旁路枚举面），thread 的
            // 计数与预览恰好构成同一信息面的旁路；详情出口整楼隐藏，三出口口径就此一致。
            boolean deletedFloor = comment.status() == CommentStatus.DELETED;
            CommentView assembled = view(comment, decision, handles.get(comment.authorId()),
                    deletedFloor ? null : replyAuthorsPreview(
                            repliesByRoot.getOrDefault(comment.id(), List.of()), decision, handles),
                    viewer.actorId());
            views.add(deletedFloor || !allowReplies ? withZeroedReplies(assembled) : assembled);
        }
        return new CursorPage<>(withReactionStats(viewer.activeTenantId(), List.copyOf(views)), page.nextCursor(), page.hasMore());
    }

    /** 楼中楼分页：与顶层同一决策，一次判定后逐条只处理评论自身状态。 */
    public CursorPage<CommentView> replies(ViewerAccess viewer, PublicId contentId, PublicId rootCommentId,
                                           String cursor, int limit) {
        requireReadActions(viewer, rootCommentId, BusinessAction.FORUM_DETAIL, BusinessAction.FORUM_COMMENTS_READ, BusinessAction.FORUM_REPLIES_READ);
        AccessDecision decision = contentAccess.decideRead(viewer, contentId);
        if (!decision.allowed()) {
            return CursorPage.empty();
        }
        // 已删楼层的回复不可读（与详情出口"顶层已删则整楼消失"同口径）：直接给 API 调用方一个
        // 空页，既不返回孤儿回复，也不回带游标暗示"下面还有内容"。折叠（HIDDEN_BY_REPORT）是
        // 展示权重而不是删除，其回复仍按详情出口口径可见，因此这里只挡 DELETED。
        Comment root = load(rootCommentId);
        if (root.parentId() != null || !root.contentId().equals(contentId)
                || root.tenantId() != viewer.activeTenantId() || root.status() == CommentStatus.DELETED
                || root.anonymous()) {
            return CursorPage.empty();
        }
        CursorPage<Comment> page = comments.repliesOf(rootCommentId, cursor,
                settings.get().clamp(limit, settings.get().replyPageSize()));
        // 楼中楼同口径：本页实名作者一次批查（A1）。
        return new CursorPage<>(withReactionStats(viewer.activeTenantId(), project(page.items(), decision, viewer.actorId())),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 楼中楼分页（契约 {@code GET /comments/{id}/replies}）：路径只给父评论 ID，
     * 内容 ID 与 {@link #replyTo} 同法由父评论事实反查——评论不存在 404，
     * 内容对读者不可见时与 {@link #thread} 同口径返回空页。
     */
    public CursorPage<CommentView> replies(ViewerAccess viewer, PublicId rootCommentId, String cursor, int limit) {
        Comment root = load(rootCommentId);
        return replies(viewer, root.contentId(), rootCommentId, cursor, limit);
    }

    public record CommentContext(PublicId contentId, PublicId rootCommentId, PublicId targetCommentId,
                                 CommentStatus targetState, CommentView root, List<CommentView> items,
                                 String olderCursor, boolean hasOlder, String newerCursor, boolean hasNewer) {
        public CommentContext {
            items = List.copyOf(items);
        }
    }

    public CommentContext context(ViewerAccess viewer, PublicId targetId, String cursor, int before, int after) {
        if (before < 0 || before > 20 || after < 0 || after > 20) {
            throw ErrorCode.VALIDATION_FAILED.of("上下文每侧最多 20 条");
        }
        Comment target = load(targetId);
        if (target.anonymous()) throw ErrorCode.RESOURCE_NOT_FOUND.of("评论不存在");
        if (target.tenantId() != viewer.activeTenantId()) throw ErrorCode.RESOURCE_NOT_FOUND.of("评论不存在");
        requireReadActions(viewer, targetId, BusinessAction.FORUM_DETAIL, BusinessAction.FORUM_COMMENTS_READ);
        if (target.parentId() != null) requireReadActions(viewer, targetId, BusinessAction.FORUM_REPLIES_READ);
        AccessDecision decision = contentAccess.decideRead(viewer, target.contentId());
        if (!decision.allowed()) throw new V2Exception(decision.errorCodeOrDefault(), "无权查看该评论");
        Comment root = target.parentId() == null ? target : load(target.rootId());
        if (root.parentId() != null || !root.rootId().equals(root.id()) || !root.contentId().equals(target.contentId())
                || root.tenantId() != target.tenantId() || (target.parentId() != null && !root.id().equals(target.parentId()))
                || root.anonymous() || (root.status() == CommentStatus.DELETED && target.parentId() != null)) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("楼层不存在");
        }
        List<Comment> window = new ArrayList<>();
        String older = null;
        String newer = null;
        String scope = target.tenantId() + ":" + target.contentId().value() + ":" + root.id().value() + ":" + targetId.value();
        if (root.status() != CommentStatus.DELETED && (target.parentId() != null || canReadReplyPreview(viewer, root.id()))) {
            PublicId anchor = target.parentId() == null ? null : targetId;
            boolean fetchOlder = true;
            boolean fetchNewer = anchor != null;
            if (cursor != null) {
                String[] parts = cursor.split(":", -1);
                if (parts.length != 7 || !cursor.startsWith(scope + ":") || !List.of("n", "o").contains(parts[4])) {
                    throw ErrorCode.VALIDATION_FAILED.of("评论上下文游标与目标不符");
                }
                try {
                    anchor = parts[5].equals("start") ? null : PublicId.parse(parts[5]);
                    int size = Integer.parseInt(parts[6]);
                    if (size < 1 || size > 20 || (anchor == null && (target.parentId() != null || !parts[4].equals("o")))) {
                        throw new IllegalArgumentException("invalid limit or anchor");
                    }
                    before = size;
                    after = size;
                } catch (IllegalArgumentException invalid) {
                    throw ErrorCode.VALIDATION_FAILED.of("评论上下文游标无效");
                }
                fetchNewer = parts[4].equals("n");
                fetchOlder = !fetchNewer;
            }
            if (fetchNewer) {
                List<Comment> side = comments.contextSide(root.tenantId(), root.contentId(), root.id(), anchor, true, after + 1);
                List<Comment> page = side.subList(0, Math.min(after, side.size()));
                if (side.size() > after) newer = scope + ":n:" + (page.isEmpty() ? anchor : page.getLast().id()).value() + ":" + Math.max(1, after);
                window.addAll(page.reversed());
            }
            if (cursor == null && target.parentId() != null) window.add(target);
            if (fetchOlder) {
                List<Comment> side = comments.contextSide(root.tenantId(), root.contentId(), root.id(), anchor, false, before + 1);
                List<Comment> page = side.subList(0, Math.min(before, side.size()));
                if (side.size() > before) {
                    PublicId boundary = page.isEmpty() ? anchor : page.getLast().id();
                    older = scope + ":o:" + (boundary == null ? "start" : boundary.value()) + ":" + Math.max(1, before);
                }
                window.addAll(page);
            }
        }
        return new CommentContext(target.contentId(), root.id(), target.id(), target.status(),
                project(List.of(root), decision, viewer.actorId()).getFirst(), project(window, decision, viewer.actorId()),
                older, older != null, newer, newer != null);
    }

    public CommentView single(ViewerAccess viewer, PublicId commentId) {
        return single(viewer, commentId, (id, peer, actions) -> requireReadActions(viewer, id, actions));
    }

    public CommentView single(ViewerAccess viewer, PublicId commentId, com.feige.v2.contracts.access.ActionDecisionPort.Reader reader) {
        Comment comment = load(commentId);
        reader.require(commentId, null, BusinessAction.FORUM_DETAIL, BusinessAction.FORUM_COMMENTS_READ);
        if (comment.parentId() != null) reader.require(commentId, null, BusinessAction.FORUM_REPLIES_READ);
        AccessDecision decision = contentAccess.decideRead(viewer, comment.contentId());
        if (comment.tenantId() != viewer.activeTenantId() || comment.anonymous()
                || (comment.parentId() != null && (load(comment.rootId()).status() == CommentStatus.DELETED
                        || load(comment.rootId()).anonymous()))) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("评论不存在");
        }
        return project(List.of(comment), decision, viewer.actorId()).getFirst();
    }

    /** 本人查看历史匿名评论/回复；范围从可信 ViewerAccess 派生，不接收客户端作者或租户筛选。 */
    public CursorPage<LegacyAnonymousCommentView> myLegacyAnonymousComments(ViewerAccess viewer,
                                                                            String cursor, int limit) {
        Objects.requireNonNull(viewer, "viewer");
        if (limit < 1 || limit > 100) throw ErrorCode.VALIDATION_FAILED.of("limit 必须在 1 到 100 之间");
        CursorPage<Comment> page = comments.legacyAnonymousByAuthor(viewer.activeTenantId(), viewer.actorId(),
                cursor, limit);
        return new CursorPage<>(page.items().stream().map(comment -> new LegacyAnonymousCommentView(
                comment.id(), comment.contentId(), comment.parentId(), comment.rootId(),
                comment.status() == CommentStatus.POLICY_HIDDEN ? comment.authorManagedBody()
                        : comment.visibleBody(com.feige.v2.contracts.access.AccessDecision.allow()), comment.status(),
                comment.createdAt())).toList(), page.nextCursor(), page.hasMore());
    }

    public record LegacyAnonymousCommentView(PublicId commentId, PublicId contentId, PublicId parentId,
                                             PublicId rootId, String body, CommentStatus status,
                                             java.time.Instant createdAt) { }

    /**
     * 作者将仍可见的历史匿名评论/回复明确重发为新的实名一级评论。
     * <p>旧评论行以 FOR UPDATE 串行化；来源映射与普通评论创建、通知及幂等结果在同一工作单元内提交。
     * 永久映射保存在目标评论行，不依赖有期限的 Idempotency-Key 记录。
     */
    public CommentView republishLegacyAnonymous(SocialCommandContext ctx, PublicId sourceCommentId) {
        Objects.requireNonNull(ctx, "ctx");
        Objects.requireNonNull(sourceCommentId, "sourceCommentId");
        return unitOfWork.inTransaction(() -> {
            Comment source = comments.findForLegacyRepublish(sourceCommentId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("历史评论不存在或无权重发"));
            if (source.tenantId() != ctx.tenantId() || !source.authorId().equals(ctx.actorId())) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("历史评论不存在或无权重发");
            }
            if (!source.anonymous() || source.status() != CommentStatus.VISIBLE || source.deletedAt() != null) {
                throw ErrorCode.CONFLICT.of("该历史匿名评论当前不可实名重发");
            }
            Optional<PublicId> existing = comments.legacyRepublishTarget(ctx.tenantId(), ctx.actorId(), source.id());
            if (existing.isPresent()) {
                return single(ctx.viewerAccess(), existing.get());
            }
            String body = source.visibleBody(AccessDecision.allow());
            CommentView published = post(ctx, source.contentId(), body, false);
            comments.linkLegacyRepublish(ctx.tenantId(), ctx.actorId(), source.id(), published.commentId());
            return published;
        });
    }

    // ------------------------------------------------------------------ 治理

    public void delete(SocialCommandContext ctx, PublicId commentId) {
        unitOfWork.inTransaction(() -> {
            Comment comment = load(commentId);
            ctx.tenant().requireSameTenant(comment.tenantId());
            if (comment.status() == CommentStatus.DELETED) {
                // 幂等：作者重复删除（弱网重试/双击）按成功收口，与"撤回表态重复撤 204"同口径；
                // 非作者对已删评论的删除在这里显式拒绝，不落到深层再抛。
                if (comment.authorId().equals(ctx.actorId())) {
                    return null;
                }
                throw new V2Exception(ErrorCode.ACCESS_DENIED, "只能删除自己的评论");
            }
            // 删除是"作者本人或同校管理员"动作，不是"能读正文"动作：decideRead 对本校内容恒 allowed，
            // 拿它当写权限闸会让任何登录用户删掉同学的评论（此前的旁路）。跨校由上方 requireSameTenant 挡住。
            if (!ctx.actorId().equals(comment.authorId()) && !ctx.administrative()) {
                throw new V2Exception(ErrorCode.ACCESS_DENIED, "只能删除自己的评论");
            }
            long expected = comment.lockVersion();
            if (ctx.actorId().equals(comment.authorId())) {
                comment.softDelete(ctx.actorId(), time.now());
            } else {
                // 管理员代删他人评论：终态同为 DELETED，但不冒充作者自删（领域 softDelete 只认作者本人）。
                comment.hideByModeration(time.now());
            }
            // GR-02 对冲回收：曾因评论得过分的评论被删除（作者自删或版主处置）时按原值扣回——
            // 「发一评秒删净赚 2 分」的刷分面就此关闭。前置判定（曾得分才扣）防把余额扣成负数；
            // 回收失败由端口实现吞掉，不回滚删除。
            growth.revokeAwardedPoints(comment.authorId(), "COMMENT", "comment:" + comment.id().value());
            comments.update(comment, expected);
            deactivatePin(comment, "DELETED", ctx.actorId());
            return null;
        });
    }

    /** 版主删除：不要求"能读正文"，但必须同校，避免跨校治理。 */
    public void hideByModeration(SocialCommandContext ctx, PublicId commentId, String reason) {
        unitOfWork.inTransaction(() -> {
            if (!ctx.administrative()) {
                throw new V2Exception(ErrorCode.ACCESS_DENIED, "需要管理权限");
            }
            if (reason == null || reason.isBlank()) {
                throw ErrorCode.VALIDATION_FAILED.of("治理动作必须记录理由");
            }
            Comment comment = load(commentId);
            ctx.tenant().requireSameTenant(comment.tenantId());
            long expected = comment.lockVersion();
            comment.hideByModeration(time.now());
            comments.update(comment, expected);
            deactivatePin(comment, "HIDDEN", ctx.actorId());
            return null;
        });
    }

    /**
     * 举报联动折叠：只改可见性，事实与原文都保留，供申诉与审计。
     *
     * <p>与 {@link #hideByModeration} 同样要求同校——治理动作（含被举报阈值顺带触发的这一次）
     * 不能跨校改写别人的评论。
     */
    public void foldByReport(SocialCommandContext ctx, PublicId commentId) {
        unitOfWork.inTransaction(() -> {
            Comment comment = load(commentId);
            ctx.tenant().requireSameTenant(comment.tenantId());
            if (!comment.readableByReaders()) {
                return null;
            }
            long expected = comment.lockVersion();
            comment.hideByReport(time.now());
            comments.update(comment, expected);
            deactivatePin(comment, "REPORT_FOLDED", ctx.actorId());
            return null;
        });
    }

    /** 解除举报折叠：同样把住同校，否则一条别校的举报 ID 就能把别人被折叠的评论放出来。 */
    public void unfold(SocialCommandContext ctx, PublicId commentId) {
        unitOfWork.inTransaction(() -> {
            Comment comment = load(commentId);
            ctx.tenant().requireSameTenant(comment.tenantId());
            if (comment.status() != CommentStatus.HIDDEN_BY_REPORT) {
                return null;
            }
            long expected = comment.lockVersion();
            comment.restoreVisibility(time.now());
            comments.update(comment, expected);
            return null;
        });
    }

    public long countOf(PublicId contentId) {
        return comments.countOf(contentId);
    }

    private void deactivatePin(Comment comment, String cause, PublicId actorId) {
        var pins = commentPins;
        if (pins != null) pins.deactivateForComment(comment.tenantId(), comment.contentId(), comment.id(), cause, actorId);
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 通知内容作者与被回复者。
     *
     * <p>这里<b>不传正文</b>：通知里能出现什么文本，由收件人自己的权限在渲染时决定
     * （见 {@code NotificationApplicationService#render}）。
     *
     * <p><b>幂等键按互动事实（评论 ID）发</b>，targetId 一律是触发通知的那条评论本身：
     * 此前作者通知顶层评论用 contentId、回复用 parentId 当 targetId，同一人对同一内容的
     * 第二条评论、对同一父评论的第二条回复都会撞出相同的 (recipient, actor, action, target)
     * 去重键被静默吞掉（论坛 P1-4/5）。导航靠 contentId（契约 Notification.contentId），
     * 定位靠 targetId，两者职责分离。
     *
     * <p><b>动作语义按收件人分</b>：内容作者收到的是 COMMENT（"有人评论了你的内容"），
     * 被回复者收到的是 REPLY（"有人回复了你"）——两者不能都用 REPLY：去重键是
     * (recipient, actor, action, target)，当内容作者恰是父评论作者时，同键的第二条
     * 会被 (recipient_id, dedupe_key) 唯一键静默吞掉（论坛 P1-6）。
     */
    private void validateMentions(SocialCommandContext ctx, String body, List<CommentMention> selected) {
        var ids = selected.stream().map(CommentMention::userId).filter(java.util.Objects::nonNull).distinct().toList();
        var allowed = mentionFollows == null ? java.util.Set.<PublicId>of()
                : mentionFollows.followingAmong(ctx.actorId(), ids, ctx.tenantId());
        for (CommentMention mention : selected) {
            if (mention.userId() == null || (!mention.userId().equals(ctx.actorId()) && !allowed.contains(mention.userId()))) throw ErrorCode.VALIDATION_FAILED.of("提及对象不可用");
            var actor = actors.findActor(mention.userId()).filter(AuthorSnapshot::active)
                    .filter(a -> java.util.Objects.equals(a.homeSchoolId(), ctx.tenantId()))
                    .orElseThrow(() -> ErrorCode.VALIDATION_FAILED.of("提及对象不可用"));
            if (mention.start() < 0 || mention.end() > body.length() || mention.start() >= mention.end()
                    || !body.substring(mention.start(), mention.end()).equals("@" + actor.handle())) {
                throw ErrorCode.VALIDATION_FAILED.of("提及位置或昵称不匹配");
            }
            userBlocks.requireNotBlocked(ctx.tenantId(), ctx.actorId(), actor.authorId());
        }
    }

    private void notifyAuthors(SocialCommandContext ctx, PublicId contentId, Comment comment,
                               AnonymousPersona persona, List<CommentMention> selected) {
        // D9（V139）：匿名评论的通知标题带 persona 昵称（"秋天的木 评论了你…"），与评论区口径一致；
        // exposedActorId 照旧是稳定别名（去重键、收件人脱敏口径都不变）。
        String actorAlias = persona == null ? null : persona.alias();
        java.util.Map<PublicId, Notification.NotificationAction> recipients = new java.util.LinkedHashMap<>();
        selected.forEach(mention -> recipients.put(mention.userId(), Notification.NotificationAction.MENTION));
        contentAccess.ownerForNotification(contentId).ifPresent(owner ->
                recipients.put(owner, Notification.NotificationAction.COMMENT));
        if (comment.parentId() != null) {
            PublicId recipient = comment.replyToAccountId() != null ? comment.replyToAccountId()
                    : load(comment.parentId()).authorId();
            recipients.put(recipient, Notification.NotificationAction.REPLY);
        }
        recipients.remove(ctx.actorId());
        String route = "/v2/pages/content-detail/index?id=" + contentId.value()
                + "&rootCommentId=" + comment.rootId().value() + "&commentId=" + comment.id().value();
        recipients.forEach((recipient, action) -> notifications.issue(new NotificationApplicationService.Issuance(
                recipient, ctx.actorId(), action, Notification.NotificationTargetType.COMMENT, comment.id(),
                contentId, ctx.tenantId(), comment.id().value(), comment.exposedAuthorId(), null, actorAlias, route)));
    }

    /**
     * P1-3：已删楼层占位视图——回复数归零、回复者预览缺席（与 replies 空页/详情整楼隐藏同口径）。
     * 注：原来的三参/四参 {@code view(...)} 重载在全文件已无调用点（只有五参重载被用），
     * spotbugs {@code UPM_UNCALLED_PRIVATE_METHOD} 判死，故删除——保留会让"改漏一处"看起来仍能编译。
     */
    private static CommentView withZeroedReplies(CommentView v) {
        return new CommentView(v.commentId(), v.contentId(), v.parentId(), v.rootId(),
                v.body(), v.exposedAuthorId(), v.authorHandle(), v.maskedAuthor(), v.status(),
                v.denied(), v.denial(), 0, v.mediaIds(), null, v.createdAt(),
                v.authorPersona(), v.ownedByViewer());
    }

    /**
     * @param authorHandle 实名作者的展示名（A1 批查结果）；匿名/被脱敏时忽略此参。
     *                     缺席（注销/读不到账号行）时由 {@link #handleOf} 回落 authorId 前 8 位占位。
     */
    private CommentView view(Comment comment, AccessDecision decision, String authorHandle,
                             List<ReplyAuthor> replyAuthors, PublicId viewerActor) {
        return view(comment, decision, authorHandle, replyAuthors, viewerActor, null);
    }

    private List<CommentView> project(List<Comment> rows, AccessDecision decision, PublicId viewerActor) {
        var targetIds = rows.stream().filter(row -> decision.allowed() && row.status() == CommentStatus.VISIBLE)
                .map(Comment::replyToCommentId).filter(java.util.Objects::nonNull).distinct().toList();
        var targets = comments.findByIds(targetIds);
        var byId = targets.stream().collect(java.util.stream.Collectors.toMap(Comment::id, c -> c));
        var handles = resolveHandles(rows, targets);
        return rows.stream().map(row -> {
            Comment target = row.replyToCommentId() == null ? null : byId.get(row.replyToCommentId());
            ReplyTarget replyTarget = null;
            if (target != null && target.tenantId() == row.tenantId() && target.contentId().equals(row.contentId())
                    && target.rootId().equals(row.rootId())) {
                ReplyAuthor author = null;
                String excerpt = null;
                if (target.status() == CommentStatus.VISIBLE) {
                    boolean masked = target.anonymous() || decision.maskAuthor();
                    author = new ReplyAuthor(exposedAuthorOf(target, masked),
                            handleOf(target, masked, handles.get(target.authorId())), masked, personaOf(target));
                    String body = target.visibleBody(decision);
                    excerpt = body.substring(0, body.offsetByCodePoints(0, Math.min(120, body.codePointCount(0, body.length()))));
                }
                replyTarget = new ReplyTarget(target.id(), target.status(), author, excerpt);
            }
            return view(row, decision, handles.get(row.authorId()), null, viewerActor, replyTarget);
        }).toList();
    }

    private List<CommentView> withReactionStats(long tenantId, List<CommentView> rows) {
        var query = reactionStats;
        if (query == null || rows.isEmpty()) return rows;
        List<PublicId> ids = rows.stream().filter(row -> !row.denied() && row.status() == CommentStatus.VISIBLE)
                .map(CommentView::commentId).distinct().toList();
        if (ids.isEmpty()) return rows;
        java.util.Map<PublicId, com.feige.v2.social.port.CommentReactionStatsQueryPort.Stats> stats;
        stats = query.byCommentIds(tenantId, ids);
        return rows.stream().map(row -> {
            var value = stats.get(row.commentId());
            if (value == null) return row;
            return new CommentView(row.commentId(), row.contentId(), row.parentId(), row.rootId(), row.body(),
                    row.exposedAuthorId(), row.authorHandle(), row.maskedAuthor(), row.status(), row.denied(),
                    row.denial(), row.replyCount(), row.mediaIds(), row.replyAuthors(), row.createdAt(),
                    row.authorPersona(), row.ownedByViewer(), row.replyTarget(), value.actualReactionCount(),
                    value.reactionCount());
        }).toList();
    }

    private CommentView view(Comment comment, AccessDecision decision, String authorHandle,
                             List<ReplyAuthor> replyAuthors, PublicId viewerActor, ReplyTarget replyTarget) {
        if (!decision.allowed()) {
            return new CommentView(comment.id(), comment.contentId(), comment.parentId(), comment.rootId(),
                    AccessDecision.MASKED_EXCERPT, null, null, true, comment.status(), true,
                    decision.errorCodeOrDefault(), comment.replyCount(), null, null, comment.createdAt(),
                    null, null);
        }
        if (comment.status() != CommentStatus.VISIBLE) {
            return new CommentView(comment.id(), comment.contentId(), comment.parentId(), comment.rootId(),
                    comment.visibleBody(decision), null, null, true, comment.status(), false, null,
                    0, List.of(), null, comment.createdAt(), null,
                    comment.authorId().equals(viewerActor) ? Boolean.TRUE : null);
        }
        boolean masked = comment.anonymous() || decision.maskAuthor();
        PublicId exposed = exposedAuthorOf(comment, masked);
        String handle = handleOf(comment, masked, authorHandle);
        boolean owned = viewerActor != null && viewerActor.equals(comment.authorId());
        return new CommentView(comment.id(), comment.contentId(), comment.parentId(), comment.rootId(),
                comment.visibleBody(decision), exposed, handle, masked, comment.status(), false, null,
                comment.replyCount(), comment.mediaIds(), replyAuthors, comment.createdAt(),
                personaOf(comment), owned ? Boolean.TRUE : null, replyTarget);
    }

    /**
     * 匿名评论的 persona 视图事实（G4 读侧统一，V138）：聚合列直出——仓储映射层已做存量
     * legacy 兜底，匿名行的昵称/头像在映射后恒可得（能力未装配切片除外，null 交由展示层回落）。
     * 非匿名评论恒 null——persona 绝不出现在实名作者身上。
     */
    private static AnonymousPersona personaOf(Comment comment) {
        if (!comment.anonymous() || comment.anonAlias() == null) {
            return null;
        }
        return new AnonymousPersona(comment.anonAlias(), comment.anonAvatarKey());
    }

    /**
     * 楼中楼回复者预览（契约 {@code Comment.replyAuthors}）：取该楼层<b>最新可见</b>回复的作者，
     * 与评论正文同一套匿名别名/脱敏口径（{@link #exposedAuthorOf}/{@link #handleOf}）。
     * 折叠/已删回复不进预览；一条可见的都没有时字段缺席（{@code null}）。
     *
     * <p>成本与正确性口径：以<b>真实回复行</b>为预览事实，不信任冗余计数（计数在实现间
     * 语义有差，漂移时不许把"有回复"渲染成"无回复"）；本页全部根评论的最新回复已由仓储一次
     * IN 查询批量取回（预览取 3、多取 2 兜底被治理过滤的尾巴），这里只做内存过滤与分组，
     * 不再每条根评论发一次小查询。
     */
    /**
     * 本页实名作者的展示名一次批量取（A1，列表出口 R-56 同型）：匿名行不进集合（零开销）；
     * 缺席作者（注销/读不到账号行）不进 Map，由 {@link #handleOf} 回落前缀占位。
     */
    private java.util.Map<PublicId, String> resolveHandles(List<Comment> primary, List<Comment> secondary) {
        java.util.Set<PublicId> needed = new java.util.LinkedHashSet<>();
        for (Comment comment : primary) {
            if (!comment.anonymous()) {
                needed.add(comment.authorId());
            }
        }
        for (Comment comment : secondary) {
            if (!comment.anonymous()) {
                needed.add(comment.authorId());
            }
        }
        if (needed.isEmpty()) {
            return java.util.Map.of();
        }
        return actors.handlesOf(needed);
    }

    private List<ReplyAuthor> replyAuthorsPreview(List<Comment> rootReplies, AccessDecision decision,
                                                  java.util.Map<PublicId, String> handles) {
        List<ReplyAuthor> authors = new ArrayList<>(REPLY_PREVIEW_LIMIT);
        for (Comment reply : rootReplies) {
            if (!reply.readableByReaders()) {
                continue;
            }
            boolean masked = reply.anonymous() || decision.maskAuthor();
            authors.add(new ReplyAuthor(exposedAuthorOf(reply, masked),
                    handleOf(reply, masked, handles.get(reply.authorId())), masked,
                    personaOf(reply)));
            if (authors.size() == REPLY_PREVIEW_LIMIT) {
                break;
            }
        }
        return authors.isEmpty() ? null : authors;
    }

    /** 对外作者标识（匿名/策略脱敏 → 稳定别名）：预览与正文视图必须同源，禁止旁路。 */
    private static PublicId exposedAuthorOf(Comment comment, boolean masked) {
        return masked && !comment.anonymous() ? null : comment.exposedAuthorId();
    }

    /**
     * 对外展示名（G4 读侧统一，V138 + A1 修复）：匿名评论 → persona 昵称（聚合 anonAlias 直出，
     * 存量行在仓储映射层已派生兜底；能力未装配切片无昵称时回落历史口径）；策略脱敏且非匿名 →
     * 固定"认证用户"；实名 → 批查到的展示名（发言路径用快照，读取路径用批量解析）——
     * {@code authorHandle} 缺席（注销/读不到账号行）才回落 authorId 前 8 位占位。
     * 此前读取路径恒传 null 快照导致整页实名昵称显示 UUID 截断（A1 缺陷根因）。
     */
    private static String handleOf(Comment comment, boolean masked, String authorHandle) {
        if (masked) {
            if (comment.anonymous() && comment.anonAlias() != null) {
                return comment.anonAlias();
            }
            return "认证用户";
        }
        return authorHandle != null ? authorHandle : comment.exposedAuthorId().value().substring(0, 8);
    }

    private Comment lockReplyTarget(PublicId id) {
        return comments.findForReply(id).orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("评论不存在"));
    }

    private Comment load(PublicId commentId) {
        return comments.findById(commentId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("评论不存在: " + commentId));
    }

    private CommentView replayOf(String scope, SocialCommandContext ctx, PublicId target, String body,
                                 boolean anonymous, List<PublicId> mediaIds, List<CommentMention> selected) {
        return idempotency.existingResult(scope)
                .map(ref -> {
                    Comment comment = load(PublicId.parse(ref));
                    if (!comment.authorId().equals(ctx.actorId())
                            || (comment.replyToCommentId() != null && !comment.replyToCommentId().equals(target))
                            || !comments.readMentions(comment.id()).equals(selected)
                            || !comment.persistedBodyForStorage().equals(body)
                            || comment.anonymous() != anonymous
                            || !comment.mediaIds().equals(mediaIds == null ? List.of() : mediaIds)) {
                        throw new V2Exception(ErrorCode.IDEMPOTENT_KEY_REUSED, "幂等键被复用于其他评论");
                    }
                    AccessDecision decision = contentAccess.decideRead(ctx.viewerAccess(), comment.contentId());
                    return project(List.of(comment), decision, ctx.actorId()).getFirst();
                })
                .orElse(null);
    }
}
