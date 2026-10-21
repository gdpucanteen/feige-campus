package com.feige.v2.social.application;

import java.util.ArrayList;
import java.util.List;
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

    /**
     * 本地敏感词扫描（R-82）：可选装配，与内容发布链同一词表。volatile + setter 注入，
     * 口径与 {@code ContentApplicationService#setSensitiveWordPort} 一致——未装配（null）时跳过扫描，
     * 不阻断发送；装配后命中即拒，绝不静默放行（私信没有人工审核队列，"转人工"等于不送达=假成功）。
     */
    private volatile com.feige.v2.social.port.SensitiveWordScanPort sensitiveWords;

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
    }

    /** @param quotedText 收件人视角的引用内容摘要：无权时为占位文案，绝不为原文 */
    public record MessageView(PublicId messageId, PublicId conversationId, PublicId senderId, PublicId recipientId,
                              String body, boolean revoked, java.time.Instant createdAt,
                              java.time.Instant revokedAt, PublicId quotedContentId, String quotedText,
                              boolean quotedDenied, String readStatus, java.time.Instant readAt) {
        public MessageView(PublicId messageId, PublicId conversationId, PublicId senderId, PublicId recipientId,
                           String body, boolean revoked, java.time.Instant createdAt,
                           java.time.Instant revokedAt, PublicId quotedContentId, String quotedText,
                           boolean quotedDenied) {
            this(messageId, conversationId, senderId, recipientId, body, revoked, createdAt, revokedAt,
                    quotedContentId, quotedText, quotedDenied, revoked ? "READ" : "UNREAD", null);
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
                                     java.time.Instant createdAt) {
    }

    /** 契约 {@code DmMessage} 发送结果：REST 出口需要完整消息事实而不是回执摘要。 */
    public record SentMessage(PublicId conversationId, MessageView message, boolean replay) {
    }

    /** 契约 {@code DmReadReceipt}。 */
    public record ReadReceiptView(PublicId messageId, PublicId conversationId, java.time.Instant readAt,
                                  long unreadCount) {
    }

    // ------------------------------------------------------------------ 会话

    /**
     * 管理端按参与对查会话（V86 二手订单聊天接线）：只读，不改未读位点；
     * 租户收窄由 findBetween 的 tenantId 谓词承担。查无 = 空 Optional。
     */
    public java.util.Optional<Conversation> findBetweenForAdmin(long tenantId, PublicId first, PublicId second) {
        return conversations.findBetween(first, second, tenantId);
    }

    public Conversation open(SocialCommandContext ctx, PublicId recipientId) {
        return unitOfWork.inTransaction(() -> openInTx(ctx, recipientId));
    }

    private Conversation openInTx(SocialCommandContext ctx, PublicId recipientId) {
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
        return conversations.findBetween(ctx.actorId(), recipientId, ctx.tenantId())
                .orElseGet(() -> {
                    // 陌生消息请求态（Threads requests 同型）：对方未关注发起方 → 请求态，
                    // 落接收方的 scope=REQUESTS；接收方回复或显式接受后转常规。互关/被关注 → 直接常规。
                    boolean pending = !follows.findActive(recipientId, ctx.actorId()).isPresent();
                    Conversation fresh = Conversation.open(PublicId.random(), ctx.tenantId(), ctx.actorId(),
                            recipientId, time.now(), pending);
                    conversations.insert(fresh);
                    return fresh;
                });
    }

    public CursorPage<Conversation> listConversations(SocialCommandContext ctx, ConversationListScope scope,
                                                      java.util.Set<PublicId> peersRestrictedByViewer,
                                                      String cursor, int limit) {
        return conversations.pageOf(ctx.actorId(), ctx.tenantId(), scope, peersRestrictedByViewer, cursor,
                settings.get().clamp(limit, 100));
    }

    /**
     * 会话列表的契约视图（GET /api/v2/dm/conversations?scope=）。
     *
     * <p>{@code lastMessagePreview} 自 2026-10-08 批次起为真实预览：端口补了
     * {@code latestFor}（每会话一条，与既有逐会话 unreadCount 同为有界 N 查询），
     * 渲染走读者视角的 {@code renderedBody}（撤回为占位文案），码点截断 200 贴合契约上限。
     */
    public CursorPage<DmConversationView> conversationViews(SocialCommandContext ctx, ConversationListScope scope,
                                                            String cursor, int limit) {
        java.util.Set<PublicId> restrictedPeers = userRestricts.restrictedPeerIdsOf(ctx.viewerAccess(),
                ctx.tenantId());
        CursorPage<Conversation> page = listConversations(ctx, scope, restrictedPeers, cursor, limit);
        List<DmConversationView> views = new ArrayList<>(page.items().size());
        for (Conversation conversation : page.items()) {
            views.add(conversationView(ctx, conversation));
        }
        return new CursorPage<>(List.copyOf(views), page.nextCursor(), page.hasMore());
    }

    private DmConversationView conversationView(SocialCommandContext ctx, Conversation conversation) {
        PublicId peer = conversation.otherParticipant(ctx.actorId());
        String peerHandle = actors.findActor(peer).map(actor -> actor.handle())
                .orElse(peer.value().substring(0, 8));
        long unread = messages.unreadCount(conversation.id(), ctx.actorId(), null);
        String preview = messages.latestFor(conversation.id())
                .map(message -> previewOf(message.renderedBody()))
                .orElse(null);
        boolean blocked = userBlocks.blockedBetween(conversation.tenantId(), ctx.actorId(), peer);
        return new DmConversationView(conversation.id(), peer, peerHandle, preview,
                conversation.lastMessageAt(), unread, blocked, conversation.pendingRequest(),
                conversation.createdAt());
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

    // ------------------------------------------------------------------ 陌生消息请求

    /** 接受请求（契约 {@code POST /dm/conversations/{id}/request-accept}）：幂等，仅参与者可调。 */
    public DmConversationView acceptRequest(SocialCommandContext ctx, PublicId conversationId) {
        return unitOfWork.inTransaction(() -> {
            Conversation conversation = loadConversation(conversationId);
            conversation.requireParticipant(ctx.actorId());
            ctx.tenant().requireSameTenant(conversation.tenantId());
            long expected = conversation.lockVersion();
            conversation.acceptRequest(ctx.actorId(), time.now());
            conversations.update(conversation, expected);
            return conversationView(ctx, conversation);
        });
    }

    /** 隐藏请求（契约 {@code POST /dm/conversations/{id}/request-hide}）：仅接收方可调，幂等。 */
    public DmConversationView hideRequest(SocialCommandContext ctx, PublicId conversationId) {
        return unitOfWork.inTransaction(() -> {
            Conversation conversation = loadConversation(conversationId);
            conversation.requireParticipant(ctx.actorId());
            ctx.tenant().requireSameTenant(conversation.tenantId());
            long expected = conversation.lockVersion();
            conversation.hideRequest(ctx.actorId(), time.now());
            conversations.update(conversation, expected);
            return conversationView(ctx, conversation);
        });
    }

    /** 取消隐藏（契约 {@code POST /dm/conversations/{id}/request-unhide}）：仅接收方可调，幂等。 */
    public DmConversationView unhideRequest(SocialCommandContext ctx, PublicId conversationId) {
        return unitOfWork.inTransaction(() -> {
            Conversation conversation = loadConversation(conversationId);
            conversation.requireParticipant(ctx.actorId());
            ctx.tenant().requireSameTenant(conversation.tenantId());
            long expected = conversation.lockVersion();
            conversation.unhideRequest(ctx.actorId(), time.now());
            conversations.update(conversation, expected);
            return conversationView(ctx, conversation);
        });
    }

    /** 定位会话对端（IM 收件人）：参与者双方中非当前操作者的一方。 */
    public PublicId peerIdForConversation(SocialCommandContext ctx, PublicId conversationId) {
        Conversation conversation = loadConversation(conversationId);
        conversation.requireParticipant(ctx.actorId());
        // 租户闸：同 thread/revoke/markRead（D-FA-020 的逐处补闸漏掉了本方法，论坛审查 2026-10-12 P3-10）
        ctx.tenant().requireSameTenant(conversation.tenantId());
        return conversation.otherParticipant(ctx.actorId());
    }

    // ------------------------------------------------------------------ 发送

    public SendReceipt send(SocialCommandContext ctx, PublicId recipientId, String body,
                            PublicId quotedContentId) {
        // 发送整链（消息 + 会话位点 + 实时投递 + 事件 + 通知）一个工作单元。
        return unitOfWork.inTransaction(() -> sendInTx(ctx, recipientId, body, quotedContentId));
    }

    private SendReceipt sendInTx(SocialCommandContext ctx, PublicId recipientId, String body,
                                 PublicId quotedContentId) {
        // 禁言守卫（V92）：被禁言账号不能发私信。在任何写之前拒绝——不开会话、不落消息。
        AuthorSnapshot sender = actors.findActor(ctx.actorId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("发送者不存在"));
        if (sender.mutedNow(time.now())) {
            throw new V2Exception(ErrorCode.ACCOUNT_MUTED, sender.mutedMessage(time.now()));
        }
        // 拉黑守卫（V55 双向静默）：任何写之前拒绝——不开会话、不落消息、不投递、不发通知
        userBlocks.requireNotBlocked(ctx.tenantId(), ctx.actorId(), recipientId);
        Conversation conversation = open(ctx, recipientId);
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
        if (conversation.pendingRequest() && !conversation.isOpener(ctx.actorId()) && !restrictedByRecipient) {
            // 接收方回复即接受（同 Threads）：请求态摘除，双方回到正常收发。
            long versionBeforeAccept = conversation.lockVersion();
            conversation.acceptRequest(ctx.actorId(), time.now());
            conversations.update(conversation, versionBeforeAccept);
        }
        if (quotedContentId != null) {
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
        com.feige.v2.social.port.SensitiveWordScanPort words = this.sensitiveWords;
        if (words != null && body != null && !body.isBlank()) {
            words.firstHit(conversation.tenantId(), body)
                    .ifPresent(hit -> {
                        throw ErrorCode.DM_SENSITIVE_WORD_REJECTED
                                .of("消息内容包含敏感词，发送已拦截: " + hit);
                    });
        }
        String scope = "dm:" + ctx.scopedKey("dm.send:" + conversation.id().value());
        DirectMessage candidate = DirectMessage.send(PublicId.random(), conversation.id(), ctx.actorId(),
                recipientId, conversation.tenantId(), quotedContentId, body, scope, time.now());

        DirectMessage stored = messages.insertIfNew(candidate).orElse(null);
        if (stored == null) {
            DirectMessage original = messages.findByScope(scope)
                    .orElseThrow(() -> ErrorCode.CONFLICT.of("私信幂等状态异常"));
            // 重放不再投递：outcome 为 null 表示"这次没有产生任何投递动作"。
            return new SendReceipt(original.id(), conversation.id(), null, true);
        }
        // 位点单调推进（B2）：此前对会话行做 version CAS，两人同时发送时后提交者整事务回滚
        // （连已插入的消息行）——位点真源是消息行，会话行只是列表排序投影，改单调 UPDATE。
        conversations.touchLastMessageAt(conversation.id(), time.now());

        // WS 直推移出事务（B2 尾巴）：事务内推 WS，后续步骤失败回滚后收件人会看到
        // "幽灵消息"——推送注册为 afterCommit 动作；outbox 事件仍随事务落库，
        // outcome 记录投递计划（实际投递结果由 RealtimeDeliveryPort 离线补发兜底）。
        unitOfWork.afterCommit(() -> deliverToRecipient(recipientId, conversation, stored));
        events.publish(DomainEventEnvelope.of(EventKind.CHAT_MESSAGE_ROUTED, eventIdOf(stored),
                stored.id().value(), conversation.tenantId(), time.now(), ctx.traceId(),
                new RoutedPayload(conversation.id().value(), stored.id().value(),
                        RealtimeDeliveryPort.Outcome.ROUTED_REMOTE.name(), quotedContentId == null)));
        // 逐消息通知（论坛 P1-3，PM 拍板）：dedupeToken=消息 ID——同会话每条消息各自成键，
        // 通知中心未读随消息增长；targetId 保持会话 ID（客户端跳转会话不受影响）。
        // 被限制方的消息静默（V68）：落请求视角但不打扰——不产生站内通知。
        if (!restrictedByRecipient) {
            notifications.issue(new NotificationApplicationService.Issuance(recipientId, ctx.actorId(),
                    Notification.NotificationAction.DIRECT_MESSAGE, Notification.NotificationTargetType.CONVERSATION,
                    conversation.id(), quotedContentId, conversation.tenantId(), "dm:" + stored.id().value(),
                    ctx.actorId(), stored.id().value()));
        }
        return new SendReceipt(stored.id(), conversation.id(),
                RealtimeDeliveryPort.Outcome.ROUTED_REMOTE, false);
    }

    // ------------------------------------------------------------------ 撤回 / 已读

    /**
     * REST 发送入口（契约 {@code POST /api/v2/dm/conversations/{id}/messages}）：
     * 路径定位会话、校验参与权后按既有 {@link #send} 语义投递。
     * {@code quotedContentId} 对应契约的卡片消息（cardId），文本消息传 null。
     */
    public SentMessage sendIn(SocialCommandContext ctx, PublicId conversationId, String body,
                              PublicId quotedContentId) {
        Conversation conversation = loadConversation(conversationId);
        conversation.requireParticipant(ctx.actorId());
        // 租户闸（SEC-P1-3）：路径上的 conversationId 只用于定位，写入必须绑定到当前令牌租户。
        // 与 markRead/revoke 同一口径（D-FA-020）：切校后的合法双校学生持新校令牌时，
        // 不能用旧校 conversationId 让 send() 按新租户重新 open 另一条会话（语义漂移/越租户写）。
        ctx.tenant().requireSameTenant(conversation.tenantId());
        SendReceipt receipt = send(ctx, conversation.otherParticipant(ctx.actorId()), body, quotedContentId);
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
        Conversation conversation = loadConversation(message.conversationId());
        conversation.requireParticipant(ctx.actorId());
        // 参与者只保证"人是这条会话的人"，不保证令牌还属于会话租户：切校后的合法双校学生
        // 持新校令牌仍能读/撤/置读旧校会话（fullaudit-20261006 D-FA-020）。
        ctx.tenant().requireSameTenant(conversation.tenantId());
        java.time.Instant readAt = time.now();
        // 已读真源是消息行的 READ_AT（markConversationRead 一次置读）。会话行不再被回执触碰：
        // 此前对会话行做"纯版本自增"CAS（位点根本不落库，jOOQ update 只写 last_message_at+version），
        // 一边发消息一边回执时后提交者整事务回滚（论坛审查 2026-10-01 P1-N7）。
        messages.markConversationRead(conversation.id(), ctx.actorId(), readAt);
        long unread = messages.unreadCount(conversation.id(), ctx.actorId(), null);
        return new ReadReceiptView(message.id(), conversation.id(), readAt, unread);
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
        Conversation conversation = loadConversation(message.conversationId());
        conversation.requireParticipant(ctx.actorId());
        // 租户闸：同 markMessageReadInTx（D-FA-020）
        ctx.tenant().requireSameTenant(conversation.tenantId());
        long expected = message.lockVersion();
        message.revoke(ctx.actorId(), time.now(), settings.get().revokeWindow());
        messages.update(message, expected);
        // 撤回占位的 WS 替换同样移出事务（B2 尾巴）：回滚不能让收件人看到幽灵撤回
        unitOfWork.afterCommit(() -> realtime.replaceDelivered(new RealtimeDeliveryPort.Receipt(
                message.recipientId(), message.conversationId(), message.id(),
                RealtimePayloads.recall(message.id().value()), eventIdOf(message))));
    }

    public int markRead(SocialCommandContext ctx, PublicId conversationId) {
        return unitOfWork.inTransaction(() -> markReadInTx(ctx, conversationId));
    }

    private int markReadInTx(SocialCommandContext ctx, PublicId conversationId) {
        Conversation conversation = loadConversation(conversationId);
        conversation.requireParticipant(ctx.actorId());
        // 租户闸：同 markMessageReadInTx（D-FA-020）
        ctx.tenant().requireSameTenant(conversation.tenantId());
        // 会话行 CAS 移除，理由同 markMessageReadInTx（论坛审查 2026-10-01 P1-N7）
        return messages.markConversationRead(conversationId, ctx.actorId(), time.now());
    }

    public long unreadCount(SocialCommandContext ctx, PublicId conversationId) {
        Conversation conversation = loadConversation(conversationId);
        conversation.requireParticipant(ctx.actorId());
        // 租户闸：同 markMessageReadInTx（D-FA-020）
        ctx.tenant().requireSameTenant(conversation.tenantId());
        return messages.unreadCount(conversationId, ctx.actorId(), null);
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
        Conversation conversation = loadConversation(conversationId);
        conversation.requireParticipant(ctx.actorId());
        // 租户闸：同 markMessageReadInTx（D-FA-020）
        ctx.tenant().requireSameTenant(conversation.tenantId());
        // 已读真源在 direct_message.read_at，不维护会话级位点；after 传 null，按"最新优先"游标分页。
        CursorPage<DirectMessage> page = messages.pageOf(conversationId, null,
                cursor, settings.get().clamp(limit, 100));
        List<MessageView> views = new ArrayList<>(page.items().size());
        for (DirectMessage message : page.items()) {
            views.add(toView(ctx.viewerAccess(), message));
        }
        return new CursorPage<>(List.copyOf(views), page.nextCursor(), page.hasMore());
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
        Conversation conversation = loadConversation(conversationId);
        conversation.requireParticipant(ctx.actorId());
        // 租户闸：同 thread/revoke/markRead（D-FA-020 的逐处补闸漏掉了本方法，论坛审查 2026-10-12 P3-10）——
        // 该方法此前生产无入口（仅测试调用），此闸是防御性收口，避免未来接线（重连补发端点）时
        // 出现"切校令牌读旧校会话"的越权面。
        ctx.tenant().requireSameTenant(conversation.tenantId());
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

    // ------------------------------------------------------------------ 内部

    private RealtimeDeliveryPort.Outcome deliverToRecipient(PublicId recipientId, Conversation conversation,
                                                            DirectMessage message) {
        ViewerAccess recipientViewer = viewerOf(recipientId, conversation.tenantId());
        MessageView view = toView(recipientViewer, message);
        // 推送载荷 = chat.messageRouted 契约对象（合法 JSON）——web 层 chatPush 原样嵌进
        // {"type":"chat.message"} 信封；此前传裸文本正文，chatPush 的 readTree 必拒，
        // 纯文本消息的 WS 推送永远进离线队列无限重试（2026-10-08 E2E 修复的回归点）。
        String pushedText = view.body() + (view.quotedText() == null ? ""
                : "\n引用：" + view.quotedText());
        RealtimeDeliveryPort.Result result = realtime.deliver(new RealtimeDeliveryPort.Receipt(recipientId,
                conversation.id(), message.id(),
                RealtimePayloads.chatMessage(message.id().value(), conversation.id().value(),
                        message.senderId().value(), pushedText, message.createdAt()),
                eventIdOf(message)));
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

    private MessageView toView(ViewerAccess viewer, DirectMessage message) {
        if (message.carriesContent()) {
            AccessDecision decision = contentAccess.decideReadSafely(viewer, message.quotedContentId());
            if (!decision.allowed()) {
                return new MessageView(message.id(), message.conversationId(), message.senderId(),
                        message.recipientId(), message.renderedBody(), message.revoked(), message.createdAt(),
                        message.revokedAt(), message.quotedContentId(), AccessDecision.MASKED_EXCERPT, true,
                        readStatus(viewer, message), message.readAt());
            }
            ContentSummary summary = contentSummaries.summaryFor(viewer, message.quotedContentId());
            return new MessageView(message.id(), message.conversationId(), message.senderId(), message.recipientId(),
                    message.renderedBody(), message.revoked(), message.createdAt(), message.revokedAt(),
                    message.quotedContentId(), summary.gated() ? AccessDecision.MASKED_EXCERPT : summary.text(),
                    summary.gated(), readStatus(viewer, message), message.readAt());
        }
        return new MessageView(message.id(), message.conversationId(), message.senderId(), message.recipientId(),
                message.renderedBody(), message.revoked(), message.createdAt(), message.revokedAt(), null, null,
                false, readStatus(viewer, message), message.readAt());
    }

    /** 服务端组装收件人读取快照：角色按学生处理，管理员审核走独立治理入口。 */
    static String readStatus(ViewerAccess viewer, DirectMessage message) {
        // readStatus is an unread/read projection only. Message lifecycle states such as
        // SENT and REVOKED are represented by the message fields, not this contract enum.
        if (message.revoked() || message.readAt() != null
                || Objects.equals(viewer.actorId(), message.senderId())) {
            return "READ";
        }
        return "UNREAD";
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
