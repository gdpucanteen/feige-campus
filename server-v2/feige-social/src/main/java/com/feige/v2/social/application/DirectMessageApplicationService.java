package com.feige.v2.social.application;

import java.time.Duration;
import java.time.ZoneId;
import java.util.function.LongFunction;

import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.access.ActionDecisionPort;
import com.feige.v2.contracts.access.SchoolActionDenied;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.social.port.ConversationListingLinkPort;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.config.SocialOperationSettings;
import com.feige.v2.social.domain.Conversation;
import com.feige.v2.social.domain.ConversationListScope;
import com.feige.v2.social.domain.ContentSummary;
import com.feige.v2.social.domain.ContentInteractionVerb;
import com.feige.v2.social.domain.DirectMessage;
import com.feige.v2.social.domain.Notification;
import com.feige.v2.social.domain.RealtimeRouteToken;
import com.feige.v2.social.port.ContentAccessQueryPort;
import com.feige.v2.social.port.ContentSummaryQueryPort;
import com.feige.v2.social.port.ConsultationFirstContactRepository;
import com.feige.v2.social.port.ConversationParticipantPrefRepository;
import com.feige.v2.social.port.ConversationRepository;
import com.feige.v2.social.port.DirectMessageRepository;
import com.feige.v2.social.port.DomainEventPublisher;
import com.feige.v2.social.port.RealtimeDeliveryPort;
import com.feige.v2.social.port.SocialActorQueryPort;

/**
 * 私信用例：发送、撤回、已读回执、离线补发与跨实例路由。
 *
 * <p>四条不可让的规矩：
 * <ol>
 *   <li>双方必须同校，不一致直接 {@code TENANT_MISMATCH}——私信没有合法的跨校通道；</li>
 *   <li>建会话前必须过收件人的<b>私信准入策略</b>（{@link ProfilePrivacyApplicationService
 *       #requireDirectMessageAllowed}）：{@link #open} 是 {@link #send} 与 {@link #openView} 的共同必经
 *       入口，因此"不接受任何私信"这条设置不存在绕得过去的第二条路；</li>
 *   <li>撤回只改可见性，正文事实保留（争议可核查），双方看到一致的占位文案；</li>
 *   <li>WS 投递<b>前</b>对收件人重新过一次访问判定：连接建立时的权限不代表此刻的权限。</li>
 * </ol>
 */
public final class DirectMessageApplicationService {
    private static final int SEARCH_SCAN_BATCH = 100;
    private static final int SEARCH_SCAN_BUDGET = 500;
    private static final ZoneId CONSULTATION_ZONE = ZoneId.of("Asia/Shanghai");
    private static final ConsultationRatePolicy UNLIMITED_CONSULTATION = new ConsultationRatePolicy(0, 0);

    private final ConversationRepository conversations;
    private final DirectMessageRepository messages;
    private final ContentAccessQueryPort contentAccess;
    private final ContentSummaryQueryPort contentSummaries;
    private final RealtimeDeliveryPort realtime;
    private final SocialActorQueryPort actors;
    private final NotificationApplicationService notifications;
    private final DomainEventPublisher events;
    private final java.util.function.Supplier<SocialOperationSettings> settings;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;
    private final ProfilePrivacyApplicationService privacySettings;
    private final UserBlockApplicationService userBlocks;
    private final UserRestrictApplicationService userRestricts;
    private final com.feige.v2.social.port.FollowRepository follows;
    /** V125：会话置顶 + 单会话免打扰（按参与者维度）。 */
    private final ConversationParticipantPrefRepository prefs;

    /**
     * 本地敏感词扫描（R-82）：可选装配，与内容发布链同一词表。volatile + setter 注入，
     * 口径与 {@code ContentApplicationService#setSensitiveWordPort} 一致——未装配（null）时跳过扫描，
     * 不阻断发送；装配后命中即拒，绝不静默放行（私信没有人工审核队列，"转人工"等于不送达=假成功）。
     */
    private volatile com.feige.v2.social.port.SensitiveWordScanPort sensitiveWords;

    private ActionDecisionPort actionDecisions;
    private ConversationListingLinkPort listingLinks;
    private LongFunction<ConsultationRatePolicy> consultationRatesBySchool = school -> UNLIMITED_CONSULTATION;
    private ConsultationFirstContactRepository firstContactUsage;

    public void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort decisions) {
        actionDecisions = Objects.requireNonNull(decisions);
    }

    public void setListingLinks(ConversationListingLinkPort links) {
        listingLinks = Objects.requireNonNull(links);
    }

    public record ConsultationRatePolicy(int followUpSeconds, int firstContactDailyLimit) { }

    public void setConsultationRates(LongFunction<ConsultationRatePolicy> ratesBySchool,
                                     ConsultationFirstContactRepository firstContactUsage) {
        consultationRatesBySchool = Objects.requireNonNull(ratesBySchool);
        this.firstContactUsage = Objects.requireNonNull(firstContactUsage);
    }

    private boolean consultation(Conversation conversation) {
        return conversation.listingId() != null;
    }

    private void requireActions(ActiveTenant actor, PublicId id, PublicId peer, BusinessAction... actions) {
        if (actionDecisions != null) actionDecisions.require(actor, id, peer, actions);
    }

    private void requireRecipient(long school, PublicId recipient, PublicId id, PublicId sender, BusinessAction... actions) {
        try {
            requireActions(ActiveTenant.of(school, recipient), id, sender, actions);
        } catch (SchoolActionDenied denied) {
            throw ErrorCode.CONTACT_UNAVAILABLE.of("当前无法向此联系人投递消息");
        }
    }

    private void requireHistory(ActiveTenant actor, Conversation conversation) {
        PublicId peer = conversation.otherParticipant(actor.actorId());
        requireActions(actor, conversation.id(), peer, consultation(conversation)
                ? BusinessAction.SECONDHAND_DM_HISTORY : BusinessAction.DM_HISTORY_READ);
    }

    /**
     * 举报具体私信前校验该消息仍属于举报人的可读历史。举报记录本身不复制正文；
     * 持久化侧还会在写举报的事务中再次校验消息租户、参与关系、发送方向及销毁/撤回状态。
     */
    public void requireReportableMessage(ActiveTenant actor, PublicId messageId) {
        DirectMessage message = load(messageId);
        Conversation conversation = loadConversation(message.conversationId());
        if (conversation.tenantId() != actor.tenantId() || !conversation.hasParticipant(actor.actorId())) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("私信不存在或不可举报");
        }
        if (actionDecisions == null) {
            throw ErrorCode.ACCESS_DENIED.of("当前无法验证私信历史访问权限");
        }
        if (message.tenantId() != actor.tenantId()
                || !message.recipientId().equals(actor.actorId())
                || message.senderId().equals(actor.actorId())
                || message.revoked() || message.destroyed()) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("私信不存在或不可举报");
        }
        requireHistory(actor, conversation);
    }

    /** 通知只引用会话，不需要为判断读权解密和分页查询消息。 */
    public void requireHistoryReference(ViewerAccess viewer, PublicId id, ActionDecisionPort.Reader reader) {
        var actor = viewer.actionActor();
        var conversation = loadConversation(id);
        actor.requireSameTenant(conversation.tenantId());
        conversation.requireParticipant(actor.actorId());
        var listing = consultation(conversation);
        reader.require(id, conversation.otherParticipant(actor.actorId()),
                listing ? BusinessAction.SECONDHAND_DM_HISTORY : BusinessAction.DM_HISTORY_READ);
    }

    public void setSensitiveWordScanPort(com.feige.v2.social.port.SensitiveWordScanPort port) {
        this.sensitiveWords = port;
    }

    public DirectMessageApplicationService(ConversationRepository conversations, DirectMessageRepository messages,
                                          ContentAccessQueryPort contentAccess,
                                          ContentSummaryQueryPort contentSummaries, RealtimeDeliveryPort realtime,
                                          SocialActorQueryPort actors, NotificationApplicationService notifications,
                                          DomainEventPublisher events, java.util.function.Supplier<SocialOperationSettings> settings,
                                          TimeProvider time, ProfilePrivacyApplicationService privacySettings,
                                          UserBlockApplicationService userBlocks,
                                          UserRestrictApplicationService userRestricts,
                                          com.feige.v2.social.port.FollowRepository follows,
                                          ConversationParticipantPrefRepository prefs,
                                          UnitOfWork unitOfWork) {
        this.conversations = Objects.requireNonNull(conversations, "conversations");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.contentAccess = Objects.requireNonNull(contentAccess, "contentAccess");
        this.contentSummaries = Objects.requireNonNull(contentSummaries, "contentSummaries");
        this.realtime = Objects.requireNonNull(realtime, "realtime");
        this.actors = Objects.requireNonNull(actors, "actors");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.events = Objects.requireNonNull(events, "events");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.privacySettings = Objects.requireNonNull(privacySettings, "privacySettings");
        this.userBlocks = Objects.requireNonNull(userBlocks, "userBlocks");
        this.userRestricts = Objects.requireNonNull(userRestricts, "userRestricts");
        this.follows = Objects.requireNonNull(follows, "follows");
        this.prefs = Objects.requireNonNull(prefs, "prefs");
    }

    /** @param quotedText 收件人视角的引用内容摘要：无权时为占位文案，绝不为原文 */
    public record MessageView(PublicId messageId, PublicId conversationId, PublicId senderId, PublicId recipientId,
                              String body, boolean revoked, java.time.Instant createdAt,
                              java.time.Instant revokedAt, PublicId quotedContentId, String quotedText,
                              boolean quotedDenied, PublicId forwardedFromMessageId,
                              String readStatus, java.time.Instant readAt, PublicId replyToMessageId) {
        public MessageView(PublicId messageId, PublicId conversationId, PublicId senderId, PublicId recipientId,
                           String body, boolean revoked, java.time.Instant createdAt,
                           java.time.Instant revokedAt, PublicId quotedContentId, String quotedText,
                           boolean quotedDenied) {
            this(messageId, conversationId, senderId, recipientId, body, revoked, createdAt, revokedAt,
                    quotedContentId, quotedText, quotedDenied, null, "UNREAD", null, null);
        }

        /** 兼容 V113 及更早的 14 参构造（不引用消息）。 */
        public MessageView(PublicId messageId, PublicId conversationId, PublicId senderId, PublicId recipientId,
                           String body, boolean revoked, java.time.Instant createdAt,
                           java.time.Instant revokedAt, PublicId quotedContentId, String quotedText,
                           boolean quotedDenied, PublicId forwardedFromMessageId, String readStatus,
                           java.time.Instant readAt) {
            this(messageId, conversationId, senderId, recipientId, body, revoked, createdAt, revokedAt,
                    quotedContentId, quotedText, quotedDenied, forwardedFromMessageId, readStatus, readAt, null);
        }
    }

    /**
     * @param outcome 本次投递结果；{@code null} 表示幂等重放、没有产生任何投递动作
     * @param replay  幂等重放：同一条消息不会二次投递
     */
    public record SendReceipt(PublicId messageId, PublicId conversationId, RealtimeDeliveryPort.Outcome outcome,
                              boolean replay) {
    }

    /**
     * 契约 {@code DmConversation} 视图：peer 是对方参与者的公开标识。
     *
     * @param lastMessagePreview 会话最新一条消息的读者视角渲染（撤回为占位文案）；无消息为 null。
     * @param blocked 双向拉黑任一方向即 true（列表如实标注，发送侧另有硬闸）。
     * @param pendingRequest 陌生消息请求态（发起方未被对方关注时建立；Threads requests 同型）。
     */
    public record DmConversationView(PublicId conversationId, PublicId peerUserId, String peerHandle,
                                     String lastMessagePreview, java.time.Instant lastMessageAt, long unreadCount,
                                     boolean blocked, boolean pendingRequest,
                                     boolean pinned, boolean muted,
                                     java.time.Instant createdAt, Map<String, Object> historyRestriction) {
        public DmConversationView {
            historyRestriction = historyRestriction == null ? Map.of() : Map.copyOf(historyRestriction);
        }
    }

    /**
     * 已读回执聚合（V125，契约 {@code GET /dm/conversations/{id}/read-state}）：1:1 私信里
     * "谁读了、读时间"的投影。1:1 会话只有两个参与者，因此对我来说"已读"= 对方读了我发的消息。
     *
     * @param peerReadAt       对方最近一次置读我消息的时刻；null = 对方没读过我任何消息
     * @param readMessageCount 我发的、对方已读的消息数（未撤回）
     * @param unreadByPeer     我发的、对方尚未读的消息数（未撤回）
     */
    public record ReadStateView(PublicId conversationId, PublicId peerUserId, java.time.Instant peerReadAt,
                                long readMessageCount, long unreadByPeer, PublicId readThrough) {
    }

    /** 契约 {@code DmMessage} 发送结果：REST 出口需要完整消息事实而不是回执摘要。 */
    public record SentMessage(PublicId conversationId, MessageView message, boolean replay) {
    }

    /** 契约 {@code DmReadReceipt}。 */
    public record ReadReceiptView(PublicId messageId, PublicId conversationId, java.time.Instant readAt,
                                  long unreadCount) {
    }

    // ------------------------------------------------------------------ 会话

    /** 管理端按订单商品及双方只读查询，不回退到普通论坛会话。 */
    public java.util.Optional<Conversation> findBetweenForAdmin(long tenantId, PublicId first, PublicId second,
                                                               PublicId listingId) {
        return conversations.findBetween(first, second, tenantId, listingId);
    }

    /** Order evidence resolves only through the immutable order/conversation mapping. */
    public java.util.Optional<Conversation> findForOrderAdmin(long tenantId, PublicId orderId) {
        if (listingLinks == null) return java.util.Optional.empty();
        return listingLinks.conversationIdForOrder(tenantId, orderId)
                .flatMap(conversations::findById)
                .filter(conversation -> conversation.tenantId() == tenantId);
    }

    public boolean hasMultipleOrdersForConversation(long tenantId, PublicId conversationId) {
        return Objects.requireNonNull(listingLinks, "listingLinks")
                .hasMultipleOrdersForConversation(tenantId, conversationId);
    }

    public Conversation open(SocialCommandContext ctx, PublicId recipientId) {
        requireDmEnabled();
        return unitOfWork.inTransaction(() -> openInTx(ctx, recipientId, true, null));
    }

    /**
     * 私信/IM 总开关（forum_setting {@code social.dmEnabled}）：0=管理员关闭私信。在开会话、
     * 落消息之前如实抛 CONFLICT。默认 1=行为不变。
     */
    private void requireDmEnabled() {
        if (settings.get().dmEnabled() != 1) {
            throw ErrorCode.CONFLICT.of("私信功能当前关闭，请稍后再试");
        }
    }

    private Conversation openInTx(SocialCommandContext ctx, PublicId recipientId, boolean explicitOpen, PublicId listingId) {
        if (ctx.actorId().equals(recipientId)) {
            throw ErrorCode.VALIDATION_FAILED.of("不能给自己开私信会话");
        }
        AuthorSnapshot recipient = actors.findActor(recipientId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("收件人不存在"));
        // 双方租户一致是建会话的前置条件；只校发送方会让跨校私信静默落到发送方学校。
        if (recipient.homeSchoolId() == null || recipient.homeSchoolId() != ctx.tenantId()) {
            throw new V2Exception(ErrorCode.TENANT_MISMATCH,
                    "收件人不属于当前学校，无法建立私信会话");
        }
        // 准入判定放在"复用已有会话"之前：收件人后来关掉私信时，老会话也必须立刻停止投递，
        // 否则"不接受任何私信"只对陌生人有效、对聊过的人无效，而设置页写的是无例外。
        privacySettings.requireDirectMessageAllowed(ctx.viewerAccess(), ctx.tenantId(), recipientId);
        if (listingId != null && listingLinks != null) {
            // Same lock order as order creation: listing before conversation/order association.
            // This closes the race where both transactions snapshot the other side as absent.
            listingLinks.lockListingScope(ctx.tenantId(), listingId);
        }
        // 锁读（IM 打磨 2026-10-24）：同一对用户的并发开聊/发送在会话行上串行化——
        // 3 条请求硬闸的 COUNT-then-INSERT 从此没有竞态窗口，并发首开也由唯一键兜底。
        var existing = conversations.findBetweenForUpdate(ctx.actorId(), recipientId, ctx.tenantId(), listingId);
        boolean listing = listingId != null;
        if (explicitOpen || existing.isEmpty()) {
            requireActions(ctx.tenant(), listingId, recipientId, listing ? BusinessAction.SECONDHAND_DM_OPEN : BusinessAction.DM_OPEN);
        }
        if (listing && explicitOpen) {
            requireRecipient(ctx.tenantId(), recipientId, listingId, ctx.actorId(), BusinessAction.SECONDHAND_DM_RECEIVE);
        }
        Conversation opened = existing.orElseGet(() -> {
                    // 陌生消息请求态（Threads requests 同型）：对方未关注发起方 → 请求态，
                    // 落接收方的 scope=REQUESTS；接收方回复或显式接受后转常规。互关/被关注 → 直接常规。
                    boolean pending = !follows.findActive(recipientId, ctx.actorId()).isPresent();
                    if (pending && !(listing && explicitOpen)) requireRecipient(ctx.tenantId(), recipientId, listingId, ctx.actorId(),
                            listing ? BusinessAction.SECONDHAND_DM_RECEIVE : BusinessAction.DM_REQUEST_RECEIVE);
                    Conversation fresh = Conversation.open(PublicId.random(), ctx.tenantId(), ctx.actorId(),
                            recipientId, time.now(), pending, listingId);
                    try {
                        conversations.insert(fresh);
                        return fresh;
                    } catch (V2Exception raced) {
                        // 并发首开（IM 打磨 2026-10-24）：对方事务抢先插入了同一对会话。
                        // uk_conversation_pair 已把"两个会话"挡在门外，这里按 get-or-create
                        // 取回既有会话即可——把 1062 分类出的 409 原样甩给用户没有业务含义。
                        if (raced.errorCode() != ErrorCode.CONFLICT) {
                            throw raced;
                        }
                        return conversations.findBetweenForUpdate(ctx.actorId(), recipientId, ctx.tenantId(), listingId)
                                .orElseThrow(() -> raced);
                    }
                });
        if (listingId != null) listingLinks.bind(ctx.tenantId(), opened.id(), listingId);
        return opened;
    }

    public CursorPage<Conversation> listConversations(SocialCommandContext ctx, ConversationListScope scope,
                                                      java.util.Set<PublicId> peersRestrictedByViewer,
                                                      String cursor, int limit, String query) {
        return conversations.pageOf(ctx.actorId(), ctx.tenantId(), scope, peersRestrictedByViewer, cursor,
                settings.get().clamp(limit, 100), query);
    }

    /**
     * 会话列表的契约视图（GET /api/v2/dm/conversations?scope=）。
     *
     * <p>{@code lastMessagePreview} 自 2026-10-08 批次起为真实预览：端口补了
     * {@code latestFor}（每会话一条，与既有逐会话 unreadCount 同为有界 N 查询），
     * 渲染走读者视角的 {@code renderedBody}（撤回为占位文案），码点截断 200 贴合契约上限。
     */
    public CursorPage<DmConversationView> conversationViews(SocialCommandContext ctx, ConversationListScope scope,
                                                            String cursor, int limit, String query) {
        java.util.Set<PublicId> restrictedPeers = userRestricts.restrictedPeerIdsOf(ctx.viewerAccess(),
                ctx.tenantId());
        CursorPage<Conversation> page = listConversations(ctx, scope, restrictedPeers, cursor, limit, query);
        // V125：批量取我对这些会话的偏好（置顶/免打扰标记），避免逐会话 N+1。
        java.util.Set<PublicId> ids = new java.util.HashSet<>();
        for (Conversation c : page.items()) {
            ids.add(c.id());
        }
        Map<PublicId, ConversationParticipantPrefRepository.Pref> prefsByConversation =
                prefs.findAllForParticipant(ctx.actorId(), ctx.tenantId(), ids);
        var targets = page.items().stream().map(c -> new ActionDecisionPort.Target(c.id(),
                c.otherParticipant(ctx.actorId()), c.listingId() != null
                        ? BusinessAction.SECONDHAND_DM_HISTORY : BusinessAction.DM_HISTORY_READ)).toList();
        var denials = actionDecisions == null ? Map.<PublicId, SchoolActionDenied>of()
                : actionDecisions.deniedTargets(ctx.tenant(), targets);
        List<DmConversationView> views = new ArrayList<>(page.items().size());
        for (Conversation conversation : page.items()) {
            try {
                views.add(conversationView(ctx, conversation, prefsByConversation.get(conversation.id()),
                        denials.get(conversation.id())));
            } catch (V2Exception denied) {
                if (denied.errorCode() != ErrorCode.CONTACT_UNAVAILABLE) {
                    throw denied;
                }
            }
        }
        return new CursorPage<>(List.copyOf(views), page.nextCursor(), page.hasMore());
    }

    private DmConversationView conversationView(SocialCommandContext ctx, Conversation conversation) {
        return conversationView(ctx, conversation,
                prefs.find(conversation.id(), ctx.actorId()).orElse(null));
    }

    private DmConversationView conversationView(SocialCommandContext ctx, Conversation conversation,
                                                  ConversationParticipantPrefRepository.Pref pref) {
        SchoolActionDenied denied = null;
        try {
            requireHistory(ctx.tenant(), conversation);
        } catch (SchoolActionDenied failure) {
            denied = failure;
        }
        return conversationView(ctx, conversation, pref, denied);
    }

    private DmConversationView conversationView(SocialCommandContext ctx, Conversation conversation,
                                               ConversationParticipantPrefRepository.Pref pref, SchoolActionDenied denied) {
        PublicId peer = conversation.otherParticipant(ctx.actorId());
        String peerHandle = actors.findActor(peer).map(actor -> actor.handle())
                .orElse(peer.value().substring(0, 8));
        long unread = denied == null ? messages.unreadCount(conversation.id(), ctx.actorId(), null) : 0L;
        String preview = denied == null ? messages.latestFor(conversation.id())
                .map(message -> previewOf(message.renderedBody())).orElse(null) : null;
        boolean blocked = userBlocks.blockedBetween(conversation.tenantId(), ctx.actorId(), peer);
        boolean pinned = pref != null && pref.pinned();
        boolean muted = pref != null && pref.mutedNow(time.now());
        return new DmConversationView(conversation.id(), peer, peerHandle, preview,
                conversation.lastMessageAt(), unread, blocked, conversation.pendingRequest(),
                pinned, muted, conversation.createdAt(), denied == null ? null : denied.details());
    }

    public record ConversationDetail(DmConversationView view, String role, Integer remaining, List<String> actions,
                                     boolean restrictedByMe, boolean hidden) {
        public ConversationDetail {
            actions = List.copyOf(actions);
        }
    }

    public ConversationDetail detail(SocialCommandContext ctx, PublicId id) {
        Conversation conversation = authorizedConversation(ctx, id);
        var view = conversationView(ctx, conversation);
        boolean opener = conversation.pendingRequest() && conversation.isOpener(ctx.actorId());
        String role = !conversation.pendingRequest() ? "NONE" : opener ? "OPENER" : "RECIPIENT";
        Integer remaining = opener ? (int) Math.max(0, Conversation.REQUEST_MESSAGE_LIMIT
                - messages.countActiveBySender(id, ctx.actorId())) : null;
        List<String> actions = new ArrayList<>(List.of("block", "restrict",
                view.pinned() ? "unpin" : "pin", view.muted() ? "unmute" : "mute"));
        if (view.historyRestriction().isEmpty()) actions.add("readHistory");
        if (!view.blocked() && (remaining == null || remaining > 0) && settings.get().dmEnabled() == 1
                && actors.findActor(ctx.actorId()).filter(actor -> !actor.mutedNow(time.now())).isPresent()
                && privacySettings.directMessageAllowed(ctx.viewerAccess(), ctx.tenantId(), view.peerUserId())) {
            actions.add("send");
        }
        if (role.equals("RECIPIENT")) {
            actions.add("accept");
            actions.add(conversation.requestHidden() ? "unhide" : "hide");
        }
        return new ConversationDetail(view, role, remaining, List.copyOf(actions),
                userRestricts.restrictedBy(ctx.tenantId(), ctx.actorId(), view.peerUserId()), conversation.requestHidden());
    }

    public record MessageContext(MessageView target, String targetState, List<MessageView> items, PublicId olderCursor,
                                 PublicId newerCursor, boolean hasOlder, boolean hasNewer) {
        public MessageContext {
            items = List.copyOf(items);
        }
    }

    public MessageContext context(SocialCommandContext ctx, PublicId conversationId, PublicId messageId,
                                  int before, int after, PublicId olderCursor, PublicId newerCursor) {
        requireHistory(ctx.tenant(), authorizedConversation(ctx, conversationId));
        if (before < 0 || after < 0 || before > 20 || after > 20) {
            throw ErrorCode.VALIDATION_FAILED.of("消息上下文每侧范围为 0 至 20");
        }
        DirectMessage target = load(messageId);
        if (!target.conversationId().equals(conversationId) || target.tenantId() != ctx.tenantId()) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("消息不存在");
        }
        if (olderCursor != null && newerCursor != null) throw ErrorCode.VALIDATION_FAILED.of("只支持一侧游标");
        PublicId cursor = olderCursor == null ? newerCursor : olderCursor;
        if (cursor != null) {
            DirectMessage boundary = load(cursor);
            if (!boundary.conversationId().equals(conversationId) || boundary.tenantId() != ctx.tenantId()
                    || (olderCursor != null && PublicId.compare(cursor, messageId) > 0)
                    || (newerCursor != null && PublicId.compare(cursor, messageId) < 0)) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("消息位置不存在");
            }
        }
        var older = newerCursor == null ? messages.neighbours(conversationId, olderCursor == null ? messageId : olderCursor,
                true, before + 1) : List.<DirectMessage>of();
        var newer = olderCursor == null ? messages.neighbours(conversationId, newerCursor == null ? messageId : newerCursor,
                false, after + 1) : List.<DirectMessage>of();
        var rows = new ArrayList<>(older.subList(0, Math.min(older.size(), before)).reversed());
        if (cursor == null) rows.add(target);
        rows.addAll(newer.subList(0, Math.min(newer.size(), after)));
        var viewer = ctx.viewerAccess();
        var reader = quoteReader(viewer, target.carriesContent() || rows.stream().anyMatch(DirectMessage::carriesContent));
        var items = rows.stream().map(m -> toView(viewer, m, reader)).toList();
        return new MessageContext(toView(viewer, target, reader),
                target.destroyed() ? "DESTROYED" : target.revoked() ? "RECALLED" : "VISIBLE", items,
                older.size() > before ? (rows.isEmpty() ? messageId : rows.getFirst().id()) : null,
                newer.size() > after ? (rows.isEmpty() ? messageId : rows.getLast().id()) : null,
                older.size() > before, newer.size() > after);
    }

    /** 列表预览码点截断（契约 DmConversation.lastMessagePreview maxLength=200）：119 + 省略号。 */
    private static String previewOf(String body) {
        if (body == null || body.isBlank()) {
            return body;
        }
        if (body.codePointCount(0, body.length()) <= 200) {
            return body;
        }
        return body.codePoints().limit(199)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append) + "…";
    }

    /** 打开（或复用）与某用户的会话并返回契约视图（POST /api/v2/dm/conversations）。 */
    public DmConversationView openView(SocialCommandContext ctx, PublicId recipientId) {
        Conversation conversation = open(ctx, recipientId);
        return conversationView(ctx, conversation);
    }

    /** 仅由已按商品校验当事人的入口调用，与开会话一起提交可信商品绑定。 */
    public DmConversationView openListingView(SocialCommandContext ctx, PublicId recipientId, PublicId listingId) {
        requireDmEnabled();
        Objects.requireNonNull(listingId);
        return unitOfWork.inTransaction(() -> conversationView(ctx, openInTx(ctx, recipientId, true, listingId)));
    }

    // ------------------------------------------------------------------ 陌生消息请求

    /** 接受请求（契约 {@code POST /dm/conversations/{id}/request-accept}）：幂等，仅参与者可调。 */
    public DmConversationView acceptRequest(SocialCommandContext ctx, PublicId conversationId) {
        return unitOfWork.inTransaction(() -> {
            Conversation conversation = authorizedConversation(ctx, conversationId);
            requireActions(ctx.tenant(), conversation.id(), conversation.otherParticipant(ctx.actorId()),
                    consultation(conversation) ? BusinessAction.SECONDHAND_DM_RECEIVE : BusinessAction.DM_REQUEST_ACCEPT);
            long expected = conversation.lockVersion();
            conversation.acceptRequest(ctx.actorId(), time.now());
            conversations.update(conversation, expected);
            return conversationView(ctx, conversation);
        });
    }

    /** 隐藏请求（契约 {@code POST /dm/conversations/{id}/request-hide}）：仅接收方可调，幂等。 */
    public DmConversationView hideRequest(SocialCommandContext ctx, PublicId conversationId) {
        return unitOfWork.inTransaction(() -> {
            Conversation conversation = authorizedConversation(ctx, conversationId);
            long expected = conversation.lockVersion();
            conversation.hideRequest(ctx.actorId(), time.now());
            conversations.update(conversation, expected);
            return conversationView(ctx, conversation);
        });
    }

    /** 取消隐藏（契约 {@code POST /dm/conversations/{id}/request-unhide}）：仅接收方可调，幂等。 */
    public DmConversationView unhideRequest(SocialCommandContext ctx, PublicId conversationId) {
        return unitOfWork.inTransaction(() -> {
            Conversation conversation = authorizedConversation(ctx, conversationId);
            long expected = conversation.lockVersion();
            conversation.unhideRequest(ctx.actorId(), time.now());
            conversations.update(conversation, expected);
            return conversationView(ctx, conversation);
        });
    }

    // ------------------------------------------------------------------ 置顶 / 免打扰（V125）

    /** 置顶会话（契约 {@code POST /dm/conversations/{id}/pin}）：幂等，重复置顶刷新置顶时刻。 */
    public DmConversationView pinConversation(SocialCommandContext ctx, PublicId conversationId) {
        return unitOfWork.inTransaction(() -> {
            Conversation conversation = authorizedConversation(ctx, conversationId);
            prefs.setPinnedAt(conversationId, ctx.actorId(), conversation.tenantId(), time.now());
            return conversationView(ctx, conversation,
                    new ConversationParticipantPrefRepository.Pref(conversationId, ctx.actorId(),
                            conversation.tenantId(), time.now(), null));
        });
    }

    /** 取消置顶（契约 {@code POST /dm/conversations/{id}/unpin}）：幂等。 */
    public DmConversationView unpinConversation(SocialCommandContext ctx, PublicId conversationId) {
        return unitOfWork.inTransaction(() -> {
            Conversation conversation = authorizedConversation(ctx, conversationId);
            prefs.setPinnedAt(conversationId, ctx.actorId(), conversation.tenantId(), null);
            return conversationView(ctx, conversation,
                    new ConversationParticipantPrefRepository.Pref(conversationId, ctx.actorId(),
                            conversation.tenantId(), null, null));
        });
    }

    /** 免打扰远期常量（V125）：当前产品只做永久免打扰；muted_until 留列型将来支持定时免打扰。 */
    private static final java.time.Instant MUTED_FOREVER = java.time.Instant.parse("2099-12-31T23:59:59Z");

    /** 开启免打扰（契约 {@code POST /dm/conversations/{id}/mute}）：新消息不弹红点/不发通知，列表仍可见。 */
    public DmConversationView muteConversation(SocialCommandContext ctx, PublicId conversationId) {
        return unitOfWork.inTransaction(() -> {
            Conversation conversation = authorizedConversation(ctx, conversationId);
            prefs.setMutedUntil(conversationId, ctx.actorId(), conversation.tenantId(), MUTED_FOREVER);
            return conversationView(ctx, conversation,
                    new ConversationParticipantPrefRepository.Pref(conversationId, ctx.actorId(),
                            conversation.tenantId(), null, MUTED_FOREVER));
        });
    }

    /** 取消免打扰（契约 {@code POST /dm/conversations/{id}/unmute}）：幂等。 */
    public DmConversationView unmuteConversation(SocialCommandContext ctx, PublicId conversationId) {
        return unitOfWork.inTransaction(() -> {
            Conversation conversation = authorizedConversation(ctx, conversationId);
            prefs.setMutedUntil(conversationId, ctx.actorId(), conversation.tenantId(), null);
            return conversationView(ctx, conversation,
                    new ConversationParticipantPrefRepository.Pref(conversationId, ctx.actorId(),
                            conversation.tenantId(), null, null));
        });
    }

    /**
     * 已读回执聚合（V125，契约 {@code GET /dm/conversations/{id}/read-state}）：
     * 1:1 会话里"对方读没读我发的消息、读到哪条了"。参与者闸 + 租户闸与 thread 同口径。
     */
    public ReadStateView readState(SocialCommandContext ctx, PublicId conversationId) {
        Conversation conversation = authorizedConversation(ctx, conversationId);
        requireHistory(ctx.tenant(), conversation);
        PublicId peer = conversation.otherParticipant(ctx.actorId());
        // 我发的消息 = sender = 我；对方已读 = read_at 非空（未撤回）。
        DirectMessageRepository.ReadStateAggregate aggregate =
                messages.readStateOfMine(conversationId, ctx.actorId());
        return new ReadStateView(conversationId, peer, aggregate.latestReadAt(),
                aggregate.readCount(), aggregate.unreadCount(), aggregate.readThrough());
    }

    /** 定位会话对端（IM 收件人）：参与者双方中非当前操作者的一方。 */
    public PublicId peerIdForConversation(SocialCommandContext ctx, PublicId conversationId) {
        Conversation conversation = authorizedConversation(ctx, conversationId);
        return conversation.otherParticipant(ctx.actorId());
    }

    // ------------------------------------------------------------------ 发送

    public SendReceipt send(SocialCommandContext ctx, PublicId recipientId, String body,
                            PublicId quotedContentId) {
        return send(ctx, recipientId, body, quotedContentId, null);
    }

    /** 发送入口（V130）：{@code replyToMessageId} 非空时引用本会话某条消息。 */
    public SendReceipt send(SocialCommandContext ctx, PublicId recipientId, String body,
                            PublicId quotedContentId, PublicId replyToMessageId) {
        requireDmEnabled();
        // 发送整链（消息 + 会话位点 + 实时投递 + 事件 + 通知）一个工作单元。
        return unitOfWork.inTransaction(() -> sendInTx(ctx, recipientId, body, quotedContentId, replyToMessageId,
                null, null, null, UNLIMITED_CONSULTATION));
    }

    private SendReceipt sendInTx(SocialCommandContext ctx, PublicId recipientId, String body,
                                 PublicId quotedContentId, PublicId replyToMessageId, PublicId forwardedFrom,
                                 PublicId targetConversationId, PublicId orderId, ConsultationRatePolicy limits) {
        // 禁言守卫（V92）：被禁言账号不能发私信。在任何写之前拒绝——不开会话、不落消息。
        AuthorSnapshot sender = actors.findActor(ctx.actorId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("发送者不存在"));
        if (sender.mutedNow(time.now())) {
            throw new V2Exception(ErrorCode.ACCOUNT_MUTED, sender.mutedMessage(time.now()));
        }
        // 拉黑守卫（V55 双向静默）：任何写之前拒绝——不开会话、不落消息、不投递、不发通知
        userBlocks.requireNotBlocked(ctx.tenantId(), ctx.actorId(), recipientId);
        if (targetConversationId != null) {
            privacySettings.requireDirectMessageAllowed(ctx.viewerAccess(), ctx.tenantId(), recipientId);
        }
        Conversation conversation = targetConversationId == null
                ? openInTx(ctx, recipientId, false, null)
                : lockAuthorizedConversation(ctx, targetConversationId);
        if (!conversation.otherParticipant(ctx.actorId()).equals(recipientId)) {
            throw ErrorCode.ACCESS_DENIED.of("会话收件人与参与者不一致");
        }
        boolean listing = consultation(conversation);
        if (orderId != null && (listingLinks == null
                || !listingLinks.isOrderConversation(ctx.tenantId(), orderId, conversation.id()))) {
            throw ErrorCode.ACCESS_DENIED.of("订单不属于当前商品会话");
        }
        var actions = new ArrayList<BusinessAction>();
        actions.add(listing ? BusinessAction.SECONDHAND_DM_SEND : BusinessAction.DM_MESSAGE_SEND);
        if (replyToMessageId != null) {
            if (!listing) actions.add(BusinessAction.DM_MESSAGE_REPLY);
            actions.add(listing ? BusinessAction.SECONDHAND_DM_HISTORY : BusinessAction.DM_HISTORY_READ);
        }
        if (forwardedFrom != null) actions.add(listing ? BusinessAction.SECONDHAND_DM_HISTORY : BusinessAction.DM_MESSAGE_FORWARD);
        if (actionDecisions != null) actionDecisions.require(ctx.tenant(), conversation.id(), recipientId, actions);
        requireRecipient(ctx.tenantId(), recipientId, conversation.id(), ctx.actorId(),
                listing ? BusinessAction.SECONDHAND_DM_RECEIVE : BusinessAction.DM_MESSAGE_RECEIVE);
        String scope = forwardedFrom == null ? "dm:" + ctx.scopedKey("dm.send:" + conversation.id().value())
                : "dm:fwd:" + ctx.scopedKey("dm.forward:" + conversation.id().value());
        var existing = messages.findByScope(scope);
        if (existing.isEmpty() && forwardedFrom != null) {
            String legacyScope = "dm:fwd:" + ctx.scopedKey("dm.forward:" + conversation.id().value()
                    + ":" + forwardedFrom.value());
            existing = messages.findByScope(legacyScope);
        }
        if (existing.isPresent()) {
            requireIdempotentOrderScope(ctx.tenantId(), existing.get().id(), orderId);
            return replay(existing.get(), ctx, conversation, body, quotedContentId, replyToMessageId, forwardedFrom);
        }
        // 限制静默闸（V68）先于 3 条闸判定：接收方限制了发送方 → 消息仍落库并进请求视角、
        // 不产生推送通知，对方全程无感知。被限制者若在此之后撞"最多 3 条"显性错误，会反向暴露
        // 名额限制的存在（被限制者本应感觉不到任何拦截），因此先算 restricted 再决定是否过闸。
        boolean restrictedByRecipient = userRestricts.restrictedBy(conversation.tenantId(), recipientId,
                ctx.actorId());
        // 陌生消息请求硬闸（Threads 口径）：请求态下发起方最多 3 条；接收方回复即自动接受。
        // 被限制者跳过此闸，走上面的静默落库路径。
        if (!restrictedByRecipient && conversation.pendingRequest() && conversation.isOpener(ctx.actorId())
                && messages.countActiveBySender(conversation.id(), ctx.actorId())
                        >= Conversation.REQUEST_MESSAGE_LIMIT) {
            throw ErrorCode.DM_REQUEST_LIMIT.of("对方接受前最多发送 3 条私信");
        }
        if (listing && orderId == null) {
            applyConsultationRatePolicy(conversation, ctx.actorId(), recipientId, limits);
        }
        if (conversation.pendingRequest() && !conversation.isOpener(ctx.actorId()) && !restrictedByRecipient) {
            requireActions(ctx.tenant(), conversation.id(), recipientId,
                    listing ? BusinessAction.SECONDHAND_DM_RECEIVE : BusinessAction.DM_REQUEST_ACCEPT);
            // 接收方回复即接受（同 Threads）：请求态摘除，双方回到正常收发。
            long versionBeforeAccept = conversation.lockVersion();
            conversation.acceptRequest(ctx.actorId(), time.now());
            conversations.update(conversation, versionBeforeAccept);
        }
        if (quotedContentId != null) {
            requireActions(ctx.tenant(), quotedContentId, null, BusinessAction.FORUM_DETAIL);
            AccessDecision senderDecision = contentAccess.decideInteract(ctx.viewerAccess(), quotedContentId,
                    ContentInteractionVerb.SHARE);
            if (!senderDecision.allowed()) {
                // 发送者不能转发自己无权读取的内容，否则私信成为绕过认证闸门的取件口。
                throw new V2Exception(senderDecision.errorCodeOrDefault(), "无权分享该内容");
            }
        }
        // 本地敏感词扫描（R-82）：与内容发布链同一词表、同一"命中即拒、绝不静默放行"语义。
        // 放在任何落库之前——命中即整链拒绝，不留消息行、不推进会话位点、不投递不通知；
        // 端口未装配（null）= 跳过扫描不阻断发送，与 content 链 words==null→不阻断 同语义。
        // 不回显命中的词（IM 打磨 2026-10-24 P1-5）：错误文案带词等于把词表逐字回给探测方，
        // 抓取者可用候选词逐字测出整张词表。
        com.feige.v2.social.port.SensitiveWordScanPort words = this.sensitiveWords;
        if (words != null && body != null && !body.isBlank()
                && words.firstHit(conversation.tenantId(), body).isPresent()) {
            throw ErrorCode.DM_SENSITIVE_WORD_REJECTED.of("消息内容包含敏感词，发送已拦截，请修改后重试");
        }
        if (replyToMessageId != null) {
            DirectMessage target = messages.findById(replyToMessageId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("被引用的消息不存在"));
            if (target.tenantId() != ctx.tenantId()
                    || !target.conversationId().equals(conversation.id())) {
                throw ErrorCode.VALIDATION_FAILED.of("只能引用本会话内的消息");
            }
            if (target.revoked() || DirectMessage.DESTROYED_PLACEHOLDER.equals(target.renderedBody())) {
                throw ErrorCode.VALIDATION_FAILED.of("已撤回或已销毁的消息不能被引用");
            }
        }
        DirectMessage candidate = DirectMessage.send(PublicId.random(), conversation.id(), ctx.actorId(),
                recipientId, conversation.tenantId(), quotedContentId, forwardedFrom, replyToMessageId, body, scope,
                time.now());

        DirectMessage stored = messages.insertIfNew(candidate).orElse(null);
        if (stored == null) {
            DirectMessage original = messages.findByScope(scope)
                    .orElseThrow(() -> ErrorCode.CONFLICT.of("私信幂等状态异常"));
            requireIdempotentOrderScope(ctx.tenantId(), original.id(), orderId);
            // 重放不再投递：outcome 为 null 表示"这次没有产生任何投递动作"。
            return replay(original, ctx, conversation, body, quotedContentId, replyToMessageId, forwardedFrom);
        }
        if (orderId != null) {
            listingLinks.bindMessageToOrder(ctx.tenantId(), orderId, conversation.id(), stored.id());
        }
        // 位点单调推进（B2）：此前对会话行做 version CAS，两人同时发送时后提交者整事务回滚
        // （连已插入的消息行）——位点真源是消息行，会话行只是列表排序投影，改单调 UPDATE。
        conversations.touchLastMessageAt(conversation.id(), time.now());

        // WS 直推移出事务（B2 尾巴）：事务内推 WS，后续步骤失败回滚后收件人会看到
        // "幽灵消息"——推送注册为 afterCommit 动作；outbox 事件仍随事务落库。
        // outcome 如实化（IM 打磨 2026-10-24 R-1）：按发送时刻的路由令牌计算<b>投递计划</b>
        // （本副本连接 → DELIVERED_LOCAL 计划；其它副本 → ROUTED_REMOTE；离线 → OFFLINE_QUEUED），
        // 不再恒写 ROUTED_REMOTE——实际投递结果由 RealtimeDeliveryPort（含 R-1 跨副本扇出）落地。
        RealtimeDeliveryPort.Outcome plan = realtime.planFor(recipientId);
        unitOfWork.afterCommit(() -> {
            try {
                deliverToRecipient(recipientId, conversation, stored);
            } catch (SchoolActionDenied deniedAfterCommit) {
                // 收件人在事务提交后失去实时读取资格；已提交的发送回执仍然有效。
            }
        });
        events.publish(DomainEventEnvelope.of(EventKind.CHAT_MESSAGE_ROUTED, eventIdOf(stored),
                stored.id().value(), conversation.tenantId(), time.now(), ctx.traceId(),
                new RoutedPayload(conversation.id().value(), stored.id().value(),
                        plan.name(), quotedContentId == null)));
        // 逐消息通知（论坛 P1-3，PM 拍板）：dedupeToken=消息 ID——同会话每条消息各自成键，
        // 通知中心未读随消息增长；targetId 保持会话 ID（客户端跳转会话不受影响）。
        // 被限制方的消息静默（V68）：落请求视角但不打扰——不产生站内通知。
        // V125 免打扰：接收方对该会话开了免打扰 → 不发站内通知（消息仍落库、WS 仍推、列表仍可见，
        // 只是不弹通知中心/红点提示）。
        boolean recipientMuted = prefs.find(conversation.id(), recipientId)
                .map(pref -> pref.mutedNow(time.now()))
                .orElse(false);
        if (!restrictedByRecipient && !recipientMuted) {
            notifications.issue(new NotificationApplicationService.Issuance(recipientId, ctx.actorId(),
                    Notification.NotificationAction.DIRECT_MESSAGE, Notification.NotificationTargetType.CONVERSATION,
                    conversation.id(), quotedContentId, conversation.tenantId(), "dm:" + stored.id().value(),
                    ctx.actorId(), stored.id().value()));
        }
        return new SendReceipt(stored.id(), conversation.id(), plan, false);
    }

    private void requireIdempotentOrderScope(long tenantId, PublicId messageId, PublicId requestedOrderId) {
        if (listingLinks == null) {
            if (requestedOrderId != null) throw ErrorCode.ACCESS_DENIED.of("订单沟通范围未配置");
            return;
        }
        PublicId storedOrderId = listingLinks.orderIdForMessage(tenantId, messageId).orElse(null);
        if (!Objects.equals(storedOrderId, requestedOrderId)) {
            throw ErrorCode.CONFLICT.of("消息幂等键已用于其他沟通范围");
        }
    }

    // ------------------------------------------------------------------ 撤回 / 已读

    private boolean isPotentialFirstContact(Conversation conversation, PublicId sender) {
        return consultation(conversation) && conversation.lastMessageAt() == null
                && conversation.pendingRequest() && conversation.isOpener(sender);
    }

    private ConsultationRatePolicy lockConsultationQuota(SocialCommandContext ctx, List<Conversation> targets) {
        if (targets.stream().noneMatch(this::consultation)) return UNLIMITED_CONSULTATION;
        var limits = consultationRatesBySchool.apply(ctx.tenantId());
        // Reserve the lock before the first conversation write lock. Batch forwarding may visit many
        // conversation rows, and all of them must follow the same buyer-before-conversation order.
        if (limits.firstContactDailyLimit() > 0
                && targets.stream().anyMatch(conversation -> isPotentialFirstContact(conversation, ctx.actorId()))) {
            firstContactUsage.lockBuyer(ctx.tenantId(), ctx.actorId(), time.now().atZone(CONSULTATION_ZONE).toLocalDate());
        }
        return limits;
    }

    private void applyConsultationRatePolicy(Conversation conversation, PublicId sender, PublicId recipient,
                                             ConsultationRatePolicy limits) {
        var now = time.now();
        if (limits.firstContactDailyLimit() > 0 && isPotentialFirstContact(conversation, sender)
                && listingLinks.isListingSeller(conversation.tenantId(), conversation.listingId(), recipient)) {
            var day = now.atZone(CONSULTATION_ZONE).toLocalDate();
            var exhaustedDay = firstContactUsage.reserve(conversation.tenantId(), sender, day, limits.firstContactDailyLimit());
            if (exhaustedDay.isPresent()) {
                var reset = exhaustedDay.orElseThrow().plusDays(1).atStartOfDay(CONSULTATION_ZONE).toInstant();
                throw ConsultationRateLimited.firstContact(Duration.between(now, reset));
            }
        }
        int seconds = limits.followUpSeconds();
        if (seconds > 0 && conversation.lastMessageAt() != null) {
            var lastSend = messages.latestUnansweredConsultationAt(conversation.tenantId(), conversation.id(),
                    conversation.listingId(), sender, recipient, now.minusSeconds(seconds));
            if (lastSend.isPresent()) {
                throw ConsultationRateLimited.followUp(Duration.between(now, lastSend.orElseThrow().plusSeconds(seconds)));
            }
        }
    }

    /**
     * REST 发送入口（契约 {@code POST /api/v2/dm/conversations/{id}/messages}）：
     * 路径定位会话、校验参与权后按既有 {@link #send} 语义投递。
     * {@code quotedContentId} 对应契约的卡片消息（cardId），文本消息传 null。
     */
    public SentMessage sendIn(SocialCommandContext ctx, PublicId conversationId, String body,
                              PublicId quotedContentId) {
        return sendIn(ctx, conversationId, body, quotedContentId, null);
    }

    /** 发送入口（V130）：在指定会话内引用一条消息。 */
    public SentMessage sendIn(SocialCommandContext ctx, PublicId conversationId, String body,
                              PublicId quotedContentId, PublicId replyToMessageId) {
        return sendIn(ctx, conversationId, body, quotedContentId, replyToMessageId, null);
    }

    /** 发送订单沟通；订单 ID 由服务端校验并与消息同事务形成不可变归属。 */
    public SentMessage sendIn(SocialCommandContext ctx, PublicId conversationId, String body,
                              PublicId quotedContentId, PublicId replyToMessageId, PublicId orderId) {
        requireDmEnabled();
        SendReceipt receipt = unitOfWork.inTransaction(() -> {
            Conversation conversation = authorizedConversation(ctx, conversationId);
            var limits = orderId == null ? lockConsultationQuota(ctx, List.of(conversation)) : UNLIMITED_CONSULTATION;
            return sendInTx(ctx, conversation.otherParticipant(ctx.actorId()), body, quotedContentId,
                    replyToMessageId, null, conversationId, orderId, limits);
        });
        DirectMessage stored = load(receipt.messageId());
        return new SentMessage(receipt.conversationId(), toView(ctx.viewerAccess(), stored), receipt.replay());
    }

    /** 撤回并返回撤回后的消息视图（契约 {@code POST /api/v2/dm/messages/{id}/recall} 返回 200）。 */
    public MessageView revokeView(SocialCommandContext ctx, PublicId messageId) {
        revoke(ctx, messageId);
        DirectMessage message = load(messageId);
        return toView(ctx.viewerAccess(), message);
    }

    /**
     * 按消息 ID 标记已读（契约 {@code PUT /api/v2/dm/messages/{id}/read}）。
     *
     * <p>已读语义挂在会话位点而不是单条消息上：把位点推进到"此刻"，该会话内更早的消息一并已读，
     * 这是防"逐条点亮"闪烁的既定模型。重复调用幂等：位点只前进不回退，回执永远返回当前未读数。
     */
    public ReadReceiptView markMessageRead(SocialCommandContext ctx, PublicId messageId) {
        return unitOfWork.inTransaction(() -> markMessageReadInTx(ctx, messageId));
    }

    private ReadReceiptView markMessageReadInTx(SocialCommandContext ctx, PublicId messageId) {
        DirectMessage message = load(messageId);
        Conversation conversation = authorizedConversation(ctx, message.conversationId());
        requireHistory(ctx.tenant(), conversation);
        if (!message.recipientId().equals(ctx.actorId()) || message.revoked() || message.destroyed()) {
            throw ErrorCode.VALIDATION_FAILED.of("已读位置必须是收到的有效消息");
        }
        java.time.Instant readAt = time.now();
        int updated = messages.markReadThrough(conversation.id(), ctx.actorId(), message.id(), readAt);
        notifications.markDirectMessageReadThrough(ctx, conversation.id(), message.id(), readAt);
        if (updated > 0) {
            unitOfWork.afterCommit(() -> realtime.deliver(new RealtimeDeliveryPort.Receipt(message.senderId(),
                    conversation.id(), message.id(), readReceiptPayload(message), "read:" + message.id().value())));
        }
        long unread = messages.unreadCount(conversation.id(), ctx.actorId(), null);
        return new ReadReceiptView(message.id(), conversation.id(), load(message.id()).readAt(), unread);
    }

    /** 撤回保留事实：正文仍在表里，只是对所有参与者呈现占位。 */
    public void revoke(SocialCommandContext ctx, PublicId messageId) {
        unitOfWork.inTransaction(() -> {
            revokeInTx(ctx, messageId);
            return null;
        });
    }

    private void revokeInTx(SocialCommandContext ctx, PublicId messageId) {
        DirectMessage message = load(messageId);
        authorizedConversation(ctx, message.conversationId());
        long expected = message.lockVersion();
        message.revoke(ctx.actorId(), time.now(), settings.get().revokeWindow());
        messages.update(message, expected);
        // 撤回占位的 WS 替换同样移出事务（B2 尾巴）：回滚不能让收件人看到幽灵撤回
        unitOfWork.afterCommit(() -> realtime.replaceDelivered(new RealtimeDeliveryPort.Receipt(
                message.recipientId(), message.conversationId(), message.id(),
                RealtimePayloads.recall(message.id().value()), "recall:" + eventIdOf(message))));
    }

    public int markRead(SocialCommandContext ctx, PublicId conversationId) {
        return unitOfWork.inTransaction(() -> markReadInTx(ctx, conversationId));
    }

    private int markReadInTx(SocialCommandContext ctx, PublicId conversationId) {
        requireHistory(ctx.tenant(), authorizedConversation(ctx, conversationId));
        // 会话行 CAS 移除，理由同 markMessageReadInTx（论坛审查 2026-10-01 P1-N7）
        return messages.markConversationRead(conversationId, ctx.actorId(), time.now());
    }

    public long unreadCount(SocialCommandContext ctx, PublicId conversationId) {
        requireHistory(ctx.tenant(), authorizedConversation(ctx, conversationId));
        return messages.unreadCount(conversationId, ctx.actorId(), null);
    }

    /**
     * 跨会话未读总览（IM 打磨 2026-10-24 R-3，契约 {@code GET /api/v2/dm/unread-summary}）：
     * tabBar 红点与消息页角标的聚合口径。限制集合在服务层取（关系事实单源在限制仓储），
     * 会话级排除（隐藏请求/限制对端）的谓词语义见
     * {@link DirectMessageRepository#unreadSummaryOf}。
     */
    public UnreadSummaryView unreadSummary(SocialCommandContext ctx) {
        java.util.Set<PublicId> restrictedPeers = userRestricts.restrictedPeerIdsOf(ctx.viewerAccess(),
                ctx.tenantId());
        DirectMessageRepository.UnreadSummary summary =
                messages.unreadSummaryOf(ctx.tenantId(), ctx.actorId(), restrictedPeers);
        var unreadContributions = actionDecisions == null
                ? java.util.List.<DirectMessageRepository.UnreadConversationContribution>of()
                : messages.unreadConversationContributions(ctx.tenantId(), ctx.actorId(), restrictedPeers);
        java.util.Set<PublicId> deniedHistory = actionDecisions == null ? java.util.Set.of()
                : actionDecisions.deniedTargets(ctx.tenant(), unreadContributions.stream()
                        .map(row -> new ActionDecisionPort.Target(row.conversationId(), row.peerId(),
                                row.consultation() ? BusinessAction.SECONDHAND_DM_HISTORY
                                        : BusinessAction.DM_HISTORY_READ)).toList()).keySet();
        // V125 免打扰：免打扰会话的未读数不进 tabBar 红点总览（列表行内未读数仍在，打开会话可见）。
        java.util.Set<PublicId> muted = prefs.mutedConversationIds(ctx.actorId(), ctx.tenantId(), time.now());
        long deniedUnread = unreadContributions.stream()
                .filter(row -> deniedHistory.contains(row.conversationId()))
                .mapToLong(DirectMessageRepository.UnreadConversationContribution::unreadCount).sum();
        long deniedConversations = unreadContributions.stream()
                .filter(row -> row.unreadCount() > 0 && deniedHistory.contains(row.conversationId())).count();
        long deniedPending = unreadContributions.stream()
                .filter(row -> row.pendingRequest() && deniedHistory.contains(row.conversationId())).count();
        long total = Math.max(0L, summary.totalUnread() - deniedUnread);
        long conversationCount = Math.max(0L, summary.unreadConversations() - deniedConversations);
        if (!muted.isEmpty()) {
            long mutedUnread = 0L;
            for (PublicId conversationId : muted) {
                if (deniedHistory.contains(conversationId)) continue;
                var conversation = loadConversation(conversationId);
                if (restrictedPeers.contains(conversation.otherParticipant(ctx.actorId()))
                        || (conversation.pendingRequest() && conversation.requestHidden() && !conversation.isOpener(ctx.actorId()))) continue;
                long count = messages.unreadCount(conversationId, ctx.actorId(), null);
                mutedUnread += count;
                if (count > 0) conversationCount--;
            }
            total = Math.max(0L, total - mutedUnread);
        }
        return new UnreadSummaryView(total, Math.max(0L, summary.pendingRequests() - deniedPending),
                Math.max(0, conversationCount));
    }

    /** 契约 {@code DmUnreadSummary}。 */
    public record UnreadSummaryView(long totalUnread, long pendingRequests, long unreadConversations) {
    }

    // ------------------------------------------------------------------ 读取与投递

    /**
     * 会话消息流：只有参与者可读；引用内容按<b>读取者</b>权限呈现。
     *
     * <p>分页<b>最新优先</b>：首页（无游标）即最新一页，游标回走取更早一页——进入会话先看最新，
     * 向上翻是历史。返回页内为倒序（最新在前），调用方按时间升序渲染时需自行归位。
     */
    public CursorPage<MessageView> thread(SocialCommandContext ctx, PublicId conversationId, String cursor,
                                          int limit) {
        Conversation conversation = authorizedConversation(ctx, conversationId);
        requireHistory(ctx.tenant(), conversation);
        // 已读真源在 direct_message.read_at，不维护会话级位点；after 传 null，按"最新优先"游标分页。
        CursorPage<DirectMessage> page = messages.pageOf(conversationId, null,
                cursor, settings.get().clamp(limit, 100));
        return messagePage(ctx.viewerAccess(), page);
    }

    /**
     * 会话内消息搜索：只读取当前会话密文消息，在服务端内存解密后匹配，不保存正文搜索副本。
     * 每次请求最多扫描 500 条；预算用尽后返回扫描游标，客户端继续请求即可搜索更早历史。
     */
    public CursorPage<MessageView> searchThread(SocialCommandContext ctx, PublicId conversationId, String keyword,
                                                String cursor, int limit) {
        Conversation conversation = authorizedConversation(ctx, conversationId);
        requireHistory(ctx.tenant(), conversation);
        if (!consultation(conversation)) {
            requireActions(ctx.tenant(), conversationId, conversation.otherParticipant(ctx.actorId()), BusinessAction.DM_HISTORY_SEARCH);
        }
        if (keyword == null || keyword.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("搜索关键词不能为空");
        }
        String normalized = keyword.strip().toLowerCase(java.util.Locale.ROOT);
        if (normalized.length() > 100) {
            throw ErrorCode.VALIDATION_FAILED.of("搜索关键词过长");
        }
        int resultLimit = settings.get().clamp(limit, 50);
        List<DirectMessage> matches = new ArrayList<>(resultLimit);
        String scanCursor = cursor;
        int scanned = 0;
        while (scanned < SEARCH_SCAN_BUDGET) {
            int batchSize = Math.min(SEARCH_SCAN_BATCH, SEARCH_SCAN_BUDGET - scanned);
            CursorPage<DirectMessage> candidates = messages.searchCandidatesInConversation(
                    conversationId, scanCursor, batchSize);
            if (candidates.items().isEmpty()) {
                // 历史页可能在两次扫描之间被保留期销毁；保留本次已经找到的命中，停止续扫。
                return messagePage(ctx.viewerAccess(), new CursorPage<>(matches, null, false));
            }
            for (int i = 0; i < candidates.items().size(); i++) {
                DirectMessage candidate = candidates.items().get(i);
                scanned++;
                scanCursor = candidate.id().value();
                String body = candidate.renderedBody();
                if (!candidate.revoked() && !candidate.destroyed() && body != null
                        && body.toLowerCase(java.util.Locale.ROOT).contains(normalized)) {
                    matches.add(candidate);
                    if (matches.size() == resultLimit) {
                        boolean more = i + 1 < candidates.items().size() || candidates.hasMore();
                        return messagePage(ctx.viewerAccess(), new CursorPage<>(matches,
                                more ? scanCursor : null, more));
                    }
                }
            }
            if (!candidates.hasMore()) {
                return messagePage(ctx.viewerAccess(), new CursorPage<>(matches, null, false));
            }
            if (scanned >= SEARCH_SCAN_BUDGET) {
                return messagePage(ctx.viewerAccess(), new CursorPage<>(matches, scanCursor, true));
            }
        }
        return messagePage(ctx.viewerAccess(), new CursorPage<>(matches, scanCursor, true));
    }

    /**
     * 消息转发（V113，契约 {@code POST /dm/messages/forward}）：
     * 在每个目标会话新建一条文本消息，正文与原消息一致，{@code forwarded_from_message_id} 指向原消息。
     *
     * <p>口径：
     * <ul>
     *   <li>原消息必须是当前用户参与的会话里的消息（我发的或对方发的都行——转发是把我已经读到的
     *       文本复制到另一个会话，不是分享外部内容）；</li>
     *   <li>目标会话必须是当前用户参与的会话（参与者闸）；转发不打开新会话——目标会话应当已存在；</li>
     *   <li>原消息已撤回时拒绝转发（撤回事实不应被复制扩散）；</li>
     *   <li>转发走既有 {@link #send} 链路（dmEnabled 总开关、收件人准入策略、禁言/拉黑/敏感词/
     *       请求态 3 条闸全部复用，论坛审查 P1-7），不另写投递路径。</li>
     * </ul>
     *
     * @return 每个目标会话创建的新消息视图（按入参顺序）
     */
    public List<MessageView> forward(SocialCommandContext ctx, PublicId sourceMessageId,
                                     List<PublicId> targetConversationIds) {
        if (targetConversationIds == null || targetConversationIds.isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("转发目标会话不能为空");
        }
        if (targetConversationIds.size() > 20) {
            throw ErrorCode.VALIDATION_FAILED.of("单次转发最多 20 个会话");
        }
        // P1-7：转发与 send（V130 入口）/open 同闸——dmEnabled=0 时转发同样拒绝，
        // 不得成为私信总开关的旁路。收件人准入策略在 forwardInTx 内按对端各判一次。
        requireDmEnabled();
        DirectMessage source = load(sourceMessageId);
        Conversation sourceConversation = authorizedConversation(ctx, source.conversationId());
        requireHistory(ctx.tenant(), sourceConversation);
        if (source.revoked()) {
            throw ErrorCode.VALIDATION_FAILED.of("已撤回的消息不可转发");
        }
        String body = source.renderedBody();
        if (body == null || body.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("该消息无可转发的文本内容");
        }
        return unitOfWork.inTransaction(() -> {
            Map<PublicId, MessageView> byTarget = new java.util.HashMap<>();
            var targets = targetConversationIds.stream().distinct().sorted(PublicId::compare)
                    .map(id -> authorizedConversation(ctx, id)).toList();
            var limits = lockConsultationQuota(ctx, targets);
            for (Conversation target : targets) {
                SendReceipt sent = sendInTx(ctx, target.otherParticipant(ctx.actorId()), body,
                        null, null, sourceMessageId, target.id(), null, limits);
                byTarget.put(target.id(), toView(ctx.viewerAccess(), load(sent.messageId())));
            }
            return targetConversationIds.stream().map(byTarget::get).toList();
        });
    }

    private static SendReceipt replay(DirectMessage original, SocialCommandContext ctx, Conversation conversation,
                                      String body, PublicId quote, PublicId reply, PublicId forwardedFrom) {
        if (!original.conversationId().equals(conversation.id()) || original.tenantId() != ctx.tenantId()
                || !original.senderId().equals(ctx.actorId())) {
            throw ErrorCode.CONFLICT.of("私信幂等范围不一致");
        }
        if (!original.destroyed() && (!Objects.equals(original.persistedBodyForStorage(), body)
                || !Objects.equals(original.quotedContentId(), quote)
                || !Objects.equals(original.replyToMessageId(), reply)
                || !Objects.equals(original.forwardedFromMessageId(), forwardedFrom))) {
            throw ErrorCode.CONFLICT.of("同一私信发送键不能更改消息内容");
        }
        return new SendReceipt(original.id(), conversation.id(), null, true);
    }

    /**
     * 注册收件人的跨实例路由令牌。
     *
     * <p>令牌只描述"这条连接在哪台实例上"，不携带任何权限：权限在每次投递前重新判定。
     */
    public void registerRoute(SocialCommandContext ctx, RealtimeRouteToken token) {
        if (!token.recipientId().equals(ctx.actorId())) {
            throw new V2Exception(ErrorCode.ACCESS_DENIED, "只能注册自己的会话路由");
        }
        realtime.registerRoute(token);
    }

    /** 离线补发：逐条重新判定后再推送，撤回或被撤权的内容在补发时也不会泄漏。 */
    public int flushUndelivered(SocialCommandContext ctx, PublicId conversationId) {
        Conversation conversation = authorizedConversation(ctx, conversationId);
        // 直接按会话拉未投递消息（P4），不再拉全用户跨会话未投递再内存过滤。
        List<DirectMessage> pending = messages.undeliveredInConversation(conversationId, ctx.actorId(),
                settings.get().undeliveredFlushBatch());
        int delivered = 0;
        for (DirectMessage message : pending) {
            // 每条都重新判定：等待补发期间内容可能已被删除或换了策略版本。
            RealtimeDeliveryPort.Outcome outcome = deliverToRecipient(ctx.actorId(), conversation, message);
            if (outcome == RealtimeDeliveryPort.Outcome.DELIVERED_LOCAL
                    || outcome == RealtimeDeliveryPort.Outcome.ROUTED_REMOTE) {
                delivered++;
            }
        }
        conversation.clearUndelivered(ctx.actorId());
        return delivered;
    }

    /**
     * 重连补发（IM 打磨 2026-10-24 R-2）：跨会话一次性补投"我离线期间落库、尚未投递"的消息。
     *
     * <p>此前补发无生产入口——离线消息只能等用户逐个打开会话靠 15s 轮询对账；现在 WS 连接建立即触发。
     * 每条仍逐条重判（deliverToRecipient 内按收件人快照过访问判定）：等待期间被撤回/撤权的内容不会泄漏；
     * 本地送达即置 delivered_at（补发真源），跨实例令牌（ROUTED_REMOTE）由对端实例落位。
     * 单批上限取 {@code undeliveredFlushBatch}（与单会话补发同一运营参数），积压多于一批时
     * 下次重连/下一条消息的补发路径继续消化——不在连接线程上无界拉取。
     */
    public int flushAllUndelivered(SocialCommandContext ctx) {
        return flushUndeliveredPage(ctx, null).routed();
    }

    public record FlushPage(int routed, PublicId nextCursor, boolean backpressure) { }

    public FlushPage flushUndeliveredPage(SocialCommandContext ctx, PublicId after) {
        int limit = settings.get().undeliveredFlushBatch();
        List<DirectMessage> pending = messages.undeliveredFor(ctx.actorId(), ctx.tenantId(), after, limit + 1);
        int routed = 0;
        PublicId cursor = after;
        for (DirectMessage candidate : pending.stream().limit(limit).toList()) {
            DirectMessage message = messages.findById(candidate.id()).orElse(null);
            if (message != null && !message.revoked() && !message.destroyed() && message.deliveredAt() == null) {
                Conversation conversation = loadConversation(message.conversationId());
                conversation.requireParticipant(ctx.actorId());
                ctx.tenant().requireSameTenant(conversation.tenantId());
                RealtimeDeliveryPort.Outcome outcome;
                try {
                    outcome = deliverToRecipient(ctx.actorId(), conversation, message);
                } catch (V2Exception denied) {
                    if (denied.errorCode() != ErrorCode.STUDENT_VERIFICATION_REQUIRED
                            && denied.errorCode() != ErrorCode.SCHOOL_ACTION_DENIED) {
                        throw denied;
                    }
                    cursor = candidate.id();
                    continue;
                }
                if (outcome == RealtimeDeliveryPort.Outcome.BACKPRESSURE) {
                    return new FlushPage(routed, cursor, true);
                }
                if (outcome == RealtimeDeliveryPort.Outcome.OFFLINE_QUEUED
                        || outcome == RealtimeDeliveryPort.Outcome.NO_SESSION) {
                    return new FlushPage(routed, null, false);
                }
                routed++;
            }
            cursor = candidate.id();
        }
        return new FlushPage(routed, pending.size() > limit ? cursor : null, false);
    }

    // ------------------------------------------------------------------ 内部

    private RealtimeDeliveryPort.Outcome deliverToRecipient(PublicId recipientId, Conversation conversation,
                                                            DirectMessage message) {
        boolean listing = consultation(conversation);
        if (listing) requireRecipient(conversation.tenantId(), recipientId, conversation.id(), message.senderId(),
                BusinessAction.SECONDHAND_DM_RECEIVE);
        requireActions(ActiveTenant.of(conversation.tenantId(), recipientId), conversation.id(), message.senderId(),
                listing ? BusinessAction.SECONDHAND_DM_HISTORY : BusinessAction.DM_HISTORY_READ,
                listing ? BusinessAction.SECONDHAND_DM_RECEIVE : BusinessAction.DM_MESSAGE_RECEIVE);
        MessageView view = toView(viewerOf(recipientId, conversation.tenantId()), message);
        // 推送载荷 = chat.messageRouted 契约对象（合法 JSON）——web 层 chatPush 原样嵌进
        // {"type":"chat.message"} 信封；此前传裸文本正文，chatPush 的 readTree 必拒，
        // 纯文本消息的 WS 推送永远进离线队列无限重试（2026-10-08 E2E 修复的回归点）。
        RealtimeDeliveryPort.Result result = realtime.deliver(new RealtimeDeliveryPort.Receipt(recipientId,
                conversation.id(), message.id(), payloadOf(view), eventIdOf(message)));
        if (result.outcome() == RealtimeDeliveryPort.Outcome.OFFLINE_QUEUED
                || result.outcome() == RealtimeDeliveryPort.Outcome.NO_SESSION) {
            conversation.recordUndelivered(recipientId);
        }
        return result.outcome();
    }

    /**
     * 实时通道写失败回调（D-B26-004）：投递层在连接死亡时发现消息未真正写进 socket——
     * 此时 deliver() 早已返回 DELIVERED_LOCAL，离线口径没触发。这里补记与离线同一条
     * {@code recordUndelivered} 补偿路径，由投递装配层（{@code V2SocialConfiguration}）接线。
     */
    public void recordUndeliveredFromDelivery(RealtimeDeliveryPort.Receipt receipt) {
        Objects.requireNonNull(receipt, "receipt");
        unitOfWork.inTransaction(() -> {
            Conversation conversation = loadConversation(receipt.conversationId());
            // 补记与离线路径同一条 recordUndelivered。undelivered 计数不落库（真源是
            // direct_message.delivered_at IS NULL，见 JooqConversationRepository 类注释），
            // 因此这里不做会话行 CAS：此前对非持久化字段做 update 且传的是"变更后版本"，
            // 真实 Jooq 仓储的 requireNextVersion 谓词下每次调用都必抛 OPTIMISTIC_LOCK_CONFLICT
            // （内存 fake 不复刻该谓词，长期漏测）。离线补发的真实驱动仍是 delivered_at IS NULL。
            conversation.recordUndelivered(receipt.recipientId());
            return null;
        });
    }

    /**
     * 跨副本扇出订阅侧的投递事实补记（IM 打磨 2026-10-24 R-1）：连接所在副本本地写成功后
     * 由订阅器调用——发送方一侧拿到的是 ROUTED_REMOTE（不落投递事实），真源必须在连接
     * 所在副本落库，否则 delivered_at 失真、重连补发会重复推（客户端 eventId 去重可兜，
     * 但账面要诚实）。幂等：markConversationDelivered 是条件 UPDATE，重复调用只前进一次。
     */
    public void markDeliveredFromFanout(RealtimeDeliveryPort.Receipt receipt) {
        Objects.requireNonNull(receipt, "receipt");
        if (receipt.conversationId() == null) {
            return;
        }
        unitOfWork.inTransaction(() -> {
            messages.findById(receipt.messageId())
                    .filter(m -> m.conversationId().equals(receipt.conversationId())
                            && m.recipientId().equals(receipt.recipientId()))
                    .ifPresent(m -> messages.markDelivered(m.id(), m.conversationId(), m.tenantId(),
                            m.recipientId(), time.now()));
            return null;
        });
    }

    /** 在实际写入连接前按握手身份重新读取，排队期间的撤回、商品撤权和切校都会在此生效。 */
    public String socketPayload(SocialCommandContext ctx, PublicId messageId, boolean readReceipt) {
        DirectMessage message = load(messageId);
        Conversation conversation = authorizedConversation(ctx, message.conversationId());
        requireHistory(ctx.tenant(), conversation);
        if (readReceipt) {
            if (!message.senderId().equals(ctx.actorId()) || message.readAt() == null) {
                throw ErrorCode.ACCESS_DENIED.of("读回执不属于此连接");
            }
            return readReceiptPayload(message);
        }
        if (!message.recipientId().equals(ctx.actorId())) throw ErrorCode.ACCESS_DENIED.of("消息不属于此连接");
        requireActions(ctx.tenant(), conversation.id(), message.senderId(), consultation(conversation)
                ? BusinessAction.SECONDHAND_DM_RECEIVE : BusinessAction.DM_MESSAGE_RECEIVE);
        return payloadOf(toView(ctx.viewerAccess(), message));
    }

    private static String readReceiptPayload(DirectMessage m) {
        return "{\"kind\":\"READ_RECEIPT\",\"conversationId\":\"" + m.conversationId().value()
                + "\",\"messageId\":\"" + m.id().value() + "\"}";
    }

    private static String payloadOf(MessageView view) {
        String text = view.body() + (view.quotedText() == null ? "" : "\n引用：" + view.quotedText());
        return RealtimePayloads.chatMessage(view.messageId().value(), view.conversationId().value(),
                view.senderId().value(), text, view.createdAt());
    }

    private CursorPage<MessageView> messagePage(ViewerAccess viewer, CursorPage<DirectMessage> page) {
        var reader = quoteReader(viewer, page.items().stream().anyMatch(DirectMessage::carriesContent));
        var views = page.items().stream().map(message -> toView(viewer, message, reader)).toList();
        return new CursorPage<>(views, page.nextCursor(), page.hasMore());
    }

    private ActionDecisionPort.Reader quoteReader(ViewerAccess viewer, boolean hasQuote) {
        return hasQuote && actionDecisions != null ? actionDecisions.forReadPage(viewer.actionActor()) : null;
    }

    private MessageView toView(ViewerAccess viewer, DirectMessage message) {
        return toView(viewer, message, quoteReader(viewer, message.carriesContent()));
    }

    private MessageView toView(ViewerAccess viewer, DirectMessage message, ActionDecisionPort.Reader reader) {
        if (message.revoked() || message.destroyed()) {
            return new MessageView(message.id(), message.conversationId(), message.senderId(), message.recipientId(),
                    message.renderedBody(), message.revoked(), message.createdAt(), message.revokedAt(), null, null,
                    false, null, readStatus(viewer, message), message.readAt(), null);
        }
        if (message.carriesContent()) {
            AccessDecision decision;
            try {
                if (reader != null) reader.require(message.quotedContentId(), null, BusinessAction.FORUM_DETAIL);
                decision = contentAccess.decideReadSafely(viewer, message.quotedContentId());
            } catch (SchoolActionDenied denied) {
                decision = AccessDecision.deny(denied.errorCode());
            }
            if (!decision.allowed()) {
                return new MessageView(message.id(), message.conversationId(), message.senderId(),
                        message.recipientId(), message.renderedBody(), message.revoked(), message.createdAt(),
                        message.revokedAt(), message.quotedContentId(), AccessDecision.MASKED_EXCERPT, true,
                        message.forwardedFromMessageId(), readStatus(viewer, message), message.readAt(),
                        message.replyToMessageId());
            }
            ContentSummary summary = contentSummaries.summaryFor(viewer, message.quotedContentId());
            return new MessageView(message.id(), message.conversationId(), message.senderId(), message.recipientId(),
                    message.renderedBody(), message.revoked(), message.createdAt(), message.revokedAt(),
                    message.quotedContentId(), summary.gated() ? AccessDecision.MASKED_EXCERPT : summary.text(),
                    summary.gated(), message.forwardedFromMessageId(),
                    readStatus(viewer, message), message.readAt(), message.replyToMessageId());
        }
        return new MessageView(message.id(), message.conversationId(), message.senderId(), message.recipientId(),
                message.renderedBody(), message.revoked(), message.createdAt(), message.revokedAt(), null, null,
                false, message.forwardedFromMessageId(), readStatus(viewer, message), message.readAt(),
                message.replyToMessageId());
    }

    /** 服务端组装收件人读取快照：角色按学生处理，管理员审核走独立治理入口。 */
    static String readStatus(ViewerAccess viewer, DirectMessage message) {
        // readStatus is an unread/read projection only. Message lifecycle states such as
        // SENT and REVOKED are represented by the message fields, not this contract enum.
        return message.readAt() == null ? "UNREAD" : "READ";
    }

    private ViewerAccess viewerOf(PublicId userId, long tenantId) {
        AuthorSnapshot snapshot = actors.findActor(userId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("用户不存在: " + userId));
        return new ViewerAccess(userId, ActorRole.STUDENT, tenantId, snapshot.verification(),
                snapshot.homeSchoolId(), contentAccess.policyVersionOf(tenantId));
    }

    private DirectMessage load(PublicId messageId) {
        return messages.findById(messageId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("消息不存在"));
    }

    private Conversation authorizedConversation(SocialCommandContext ctx, PublicId id) {
        Conversation conversation = loadConversation(id);
        conversation.requireParticipant(ctx.actorId());
        ctx.tenant().requireSameTenant(conversation.tenantId());
        return conversation;
    }

    /**
     * 会话内发送必须在同一行锁上串行化请求态 3 条硬闸。
     *
     * <p>{@code sendIn} 带会话 ID 的入口原先只按 ID 读取，COUNT 活跃消息与 INSERT 之间会留下竞态：
     * 最后一个名额被两个并发事务同时读到，两条消息都落库。先按已授权会话的参与者、租户和商品范围锁读，
     * 再从锁定行继续状态判定，和新建/复用会话的发送路径使用同一把锁。
     */
    private Conversation lockAuthorizedConversation(SocialCommandContext ctx, PublicId conversationId) {
        Conversation observed = authorizedConversation(ctx, conversationId);
        PublicId peerId = observed.otherParticipant(ctx.actorId());
        Conversation locked = conversations.findBetweenForUpdate(ctx.actorId(), peerId, ctx.tenantId(),
                        observed.listingId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("会话不存在"));
        if (!locked.id().equals(conversationId)) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("会话不存在");
        }
        return locked;
    }

    private Conversation loadConversation(PublicId conversationId) {
        return conversations.findById(conversationId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("会话不存在"));
    }

    private String eventIdOf(DirectMessage message) {
        return message.id().value();
    }

    public record RoutedPayload(String conversationId, String messageId, String outcome, boolean textOnly) {
    }
}
