package com.feige.v2.web.rest.messaging;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.application.SecondhandListingApplicationService.ExpiredListingSummary;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.application.DirectMessageApplicationService;
import com.feige.v2.social.domain.ConversationListScope;
import com.feige.v2.social.application.DirectMessageApplicationService.DmConversationView;
import com.feige.v2.social.application.DirectMessageApplicationService.MessageView;
import com.feige.v2.social.application.DirectMessageApplicationService.ReadReceiptView;
import com.feige.v2.social.application.DirectMessageApplicationService.SentMessage;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.port.ConversationListingLinkPort;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 私信托付面（契约 {@code /api/v2/dm/conversations}、其 {@code {}/messages} 子资源、
 * {@code /api/v2/dm/messages/{}/recall}、{@code /api/v2/dm/messages/{}/read}）。
 *
 * <p>本类只做四件事：绑定请求体、把已验签的登录态翻成 {@link SocialCommandContext}、调用
 * {@link DirectMessageApplicationService}、把领域视图投影成契约字段（内部记录名与契约 schema
 * 同名，便于逐字段对账）。参与者判定、撤回窗口、引用内容的读写闸门、幂等重放全部在私信域完成——
 * 在这里重抄一遍就会出现"领域放宽了、交付面还拦着"的第二真源。
 *
 * <h2>线上类型</h2>
 * <ul>
 *   <li>标识符是 {@link PublicId}，JSON 里是 UUIDv7 字符串（{@code V2ValueJsonModule} 双向绑定，
 *       非法值 400）；路径/查询参数没有转换器可用，因此显式 {@link #parseId} 绑定；</li>
 *   <li>私信的四个契约负载都不携带租户字段，所以这里用不上 {@code V2Wire.tenant} 的十进制字符串口径；
 *       {@code unreadCount} 是 int64 计数，按契约保持数值。</li>
 * </ul>
 *
 * <h2>读路由的 {@code Idempotency-Key}（口径在此一次定死）</h2>
 * 私信域把读用例也写成 {@link SocialCommandContext} 入参（结构上要求非空幂等键），而契约只为
 * 写路由声明了必需的 {@code Idempotency-Key} 头。取<b>服务端为每次读取现造一个键</b>：
 * <ol>
 *   <li>契约的 GET 只声明 cursor/limit 两个参数，要求客户端为一次翻页提供幂等键，等于给读操作
 *       加上重试语义——前端现有封装不给 GET 带该头；</li>
 *   <li>{@code conversationViews} 与 {@code thread} 都不查幂等仓储：键只出现在
 *       {@link SocialCommandContext#scopedKey} 里，读路径上没有任何消费者，所以现造一个键
 *       <b>不会</b>产生"两次相同读取被折叠成一次"的假重放；</li>
 *   <li>客户端若自带该头则照用（无害，且便于它把自己的重试链串起来）。</li>
 * </ol>
 * 写路由（POST/PUT）反过来强制要求该头：契约声明 required，缺键的写操作要么重发第二条消息、
 * 要么丢回首次结果，没有第三种正确行为，所以直接 400 {@code VALIDATION_FAILED}。
 */
@RestController
@RequestMapping("/api/v2/dm")
public class V2DirectMessageController {

    private final DirectMessageApplicationService messages;
    private final StudentVerificationApplicationService profiles;
    /** 商品聚合读取：LISTING 卡片与会话绑定都要先确认商品在本校可见。 */
    private final SecondhandListingApplicationService secondhandListings;
    /** 会话 ↔ 商品绑定（V41 conversation.listing_id）。 */
    private final ConversationListingLinkPort listingLinks;

    public V2DirectMessageController(DirectMessageApplicationService messages,
                                     StudentVerificationApplicationService profiles,
                                     SecondhandListingApplicationService secondhandListings,
                                     ConversationListingLinkPort listingLinks) {
        this.messages = messages;
        this.profiles = profiles;
        this.secondhandListings = secondhandListings;
        this.listingLinks = listingLinks;
    }

    // ------------------------------------------------------------------ 会话

    @GetMapping("/conversations/{conversationId}")
    public DmConversation detail(@PathVariable String conversationId, HttpServletRequest request) {
        var ctx = readContext(request);
        var id = parseId(conversationId);
        var detail = messages.detail(ctx, id);
        PublicId listingId = listingLinks.listingIds(ctx.tenantId(), List.of(id)).get(id);
        boolean legacyMixedContext = legacyMixedContext(ctx.tenantId(), id, listingId);
        ExpiredListingSummary listingHistory = listingId == null || !detail.view().historyRestriction().isEmpty()
                ? null : secondhandListings.expiredListingSummary(ctx.tenant(), listingId, detail.view().peerUserId())
                        .orElse(null);
        return toWire(detail.view(), listingId, detail, legacyMixedContext, listingHistory);
    }

    @GetMapping("/conversations/{conversationId}/messages/{messageId}/context")
    public DmMessageContext context(@PathVariable String conversationId, @PathVariable String messageId,
                                    @RequestParam(defaultValue = "20") int before,
                                    @RequestParam(defaultValue = "20") int after, @RequestParam(required = false) String olderCursor,
                                    @RequestParam(required = false) String newerCursor, HttpServletRequest request) {
        var result = messages.context(readContext(request), parseId(conversationId), parseId(messageId), before, after,
                olderCursor == null ? null : parseId(olderCursor), newerCursor == null ? null : parseId(newerCursor));
        return new DmMessageContext(toWire(result.target()), result.targetState(),
                result.items().stream().map(V2DirectMessageController::toWire).toList(),
                result.olderCursor(), result.newerCursor(), result.hasOlder(), result.hasNewer());
    }

    public record DmMessageContext(DmMessage target, String targetState, List<DmMessage> items,
                                   PublicId olderCursor, PublicId newerCursor, boolean hasOlder, boolean hasNewer) {}

    @GetMapping("/conversations")
    public DmConversationListResponse conversations(@RequestParam(required = false) String cursor,
                                                    @RequestParam(defaultValue = "20") int limit,
                                                    @RequestParam(required = false) String scope,
                                                    @RequestParam(name = "query", required = false) String query,
                                                    HttpServletRequest request) {
        SocialCommandContext ctx = readContext(request);
        ConversationListScope listScope = ConversationListScope.parse(scope);
        CursorPage<DmConversationView> page = messages.conversationViews(ctx, listScope, cursor, limit,
                query == null || query.isBlank() ? null : query.strip());
        Map<PublicId, PublicId> listings = listingLinks.listingIds(ctx.tenantId(),
                page.items().stream().map(DmConversationView::conversationId).toList());
        Map<PublicId, List<PublicId>> historicalListings = listingLinks.listingIdsForConversations(ctx.tenantId(),
                page.items().stream().map(DmConversationView::conversationId).toList());
        return new DmConversationListResponse(page.items().stream()
                .map(view -> {
                    PublicId listingId = listings.get(view.conversationId());
                    boolean legacyMixedContext = listingId == null && historicalListings != null
                            && !historicalListings.getOrDefault(view.conversationId(), List.of()).isEmpty();
                    return toWire(view, listingId, null, legacyMixedContext);
                }).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 契约 {@code getDmUnreadSummary}（IM 打磨 2026-10-24 R-3）：跨会话未读总览——
     * tabBar 红点（totalUnread + pendingRequests 任一非零即亮）与消息页请求 Tab 角标的事实源。
     * 单对象响应，不翻页；读路径现造幂等键（见类注释口径）。
     */
    @GetMapping("/unread-summary")
    public DmUnreadSummary unreadSummary(HttpServletRequest request) {
        DirectMessageApplicationService.UnreadSummaryView view = messages.unreadSummary(readContext(request));
        return new DmUnreadSummary(view.totalUnread(), view.pendingRequests(), view.unreadConversations());
    }

    /** 契约 {@code DmUnreadSummary}。 */
    public record DmUnreadSummary(long totalUnread, long pendingRequests, long unreadConversations) {
    }

    /** 契约 {@code acceptDmRequest}：接受陌生消息请求（幂等，仅接收方语义生效）。 */
    @PostMapping("/conversations/{conversationId}/request-accept")
    public DmConversation acceptRequest(@PathVariable String conversationId, HttpServletRequest request) {
        SocialCommandContext ctx = commandContext(request);
        DmConversationView view = messages.acceptRequest(ctx, parseId(conversationId));
        return toWire(view, null);
    }

    /** 契约 {@code hideDmRequest}：隐藏陌生消息请求（仅接收方，幂等）。 */
    @PostMapping("/conversations/{conversationId}/request-hide")
    public DmConversation hideRequest(@PathVariable String conversationId, HttpServletRequest request) {
        SocialCommandContext ctx = commandContext(request);
        DmConversationView view = messages.hideRequest(ctx, parseId(conversationId));
        return toWire(view, null);
    }

    /** 契约 {@code unhideDmRequest}：取消隐藏（仅接收方，幂等）。 */
    @PostMapping("/conversations/{conversationId}/request-unhide")
    public DmConversation unhideRequest(@PathVariable String conversationId, HttpServletRequest request) {
        SocialCommandContext ctx = commandContext(request);
        DmConversationView view = messages.unhideRequest(ctx, parseId(conversationId));
        return toWire(view, null);
    }

    // ------------------------------------------------------------------ 置顶 / 免打扰 / 已读回执（V125）

    /** 契约 {@code pinDmConversation}：置顶会话（按参与者维度，幂等，重复置顶刷新置顶时刻）。 */
    @PostMapping("/conversations/{conversationId}/pin")
    public DmConversation pin(@PathVariable String conversationId, HttpServletRequest request) {
        SocialCommandContext ctx = commandContext(request);
        return toWire(messages.pinConversation(ctx, parseId(conversationId)), null);
    }

    /** 契约 {@code unpinDmConversation}：取消置顶（幂等）。 */
    @PostMapping("/conversations/{conversationId}/unpin")
    public DmConversation unpin(@PathVariable String conversationId, HttpServletRequest request) {
        SocialCommandContext ctx = commandContext(request);
        return toWire(messages.unpinConversation(ctx, parseId(conversationId)), null);
    }

    /** 契约 {@code muteDmConversation}：开启免打扰（新消息不弹红点/不发通知，列表仍可见）。 */
    @PostMapping("/conversations/{conversationId}/mute")
    public DmConversation mute(@PathVariable String conversationId, HttpServletRequest request) {
        SocialCommandContext ctx = commandContext(request);
        return toWire(messages.muteConversation(ctx, parseId(conversationId)), null);
    }

    /** 契约 {@code unmuteDmConversation}：取消免打扰（幂等）。 */
    @PostMapping("/conversations/{conversationId}/unmute")
    public DmConversation unmute(@PathVariable String conversationId, HttpServletRequest request) {
        SocialCommandContext ctx = commandContext(request);
        return toWire(messages.unmuteConversation(ctx, parseId(conversationId)), null);
    }

    /**
     * 契约 {@code getDmReadState}（V125 已读回执详情）：1:1 会话里"对方读没读我发的消息、读到哪了"。
     * 参与者闸与租户闸在私信域；读路径现造幂等键（见类注释口径）。
     */
    @GetMapping("/conversations/{conversationId}/read-state")
    public DmReadState readState(@PathVariable String conversationId, HttpServletRequest request) {
        DirectMessageApplicationService.ReadStateView view =
                messages.readState(readContext(request), parseId(conversationId));
        return new DmReadState(view.conversationId().value(), view.peerUserId().value(), view.peerReadAt(),
                view.readMessageCount(), view.unreadByPeer(), view.readThrough() == null ? null : view.readThrough().value());
    }

    /** 契约 {@code DmReadState}：已读回执聚合（1:1 会话"对方读了我哪些消息"）。 */
    public record DmReadState(String conversationId, String peerUserId, Instant peerReadAt,
                              long readMessageCount, long unreadByPeer, String peerReadThroughMessageId) {
    }

    @PostMapping("/conversations")
    @ResponseStatus(HttpStatus.CREATED)
    public DmConversation openConversation(@RequestBody @Valid DmConversationCreateRequest body,
                                           HttpServletRequest request) {
        SocialCommandContext ctx = commandContext(request);
        if ((body.source() == ConversationSource.ORDER || body.source() == ConversationSource.LISTING)
                && body.listingId() == null) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("商品咨询入口缺少商品范围");
        }
        if (body.listingId() != null) {
            secondhandListings.requireConversationParty(ctx.tenant(), body.listingId(), body.peerUserId());
        }
        DmConversationView view = body.listingId() == null ? messages.openView(ctx, body.peerUserId())
                : messages.openListingView(ctx, body.peerUserId(), body.listingId());
        return toWire(view, body.listingId());
    }

    public record DmConversationListResponse(List<DmConversation> items, String nextCursor, boolean hasMore) {
    }

    /**
     * 契约 {@code DmConversation}。
     *
     * <p>{@code lastMessagePreview} 与 {@code blocked} 刻意不出现在本视图：私信域的连接列表
     * 没有"每会话最后一条正文"的查询，也没有黑名单事实（见
     * {@code DirectMessageApplicationService#conversationViews} 已登记的缺口）。挂一个恒为 null 的
     * 字段只是把缺口藏进 {@code non_null} 的省略里，等端口补齐时再随真实取值一起加回来。
     * {@code listingId} 是 V41 起的商品咨询绑定：非商品会话该键缺席。
     */
    public record DmConversation(String id, String peerUserId, String peerHandle, String listingId,
                                 String lastMessagePreview, Instant lastMessageAt, Long unreadCount,
                                 Boolean blocked, Boolean pendingRequest,
                                 Boolean pinned, Boolean muted, Instant createdAt, String requestRole, Integer requestRemaining,
                                 List<String> availableActions, Boolean restrictedByMe, Boolean hidden,
                                 boolean legacyMixedContext, Map<String, Object> historyRestriction,
                                 ExpiredListingSummary listingHistory) {
    }

    /**
     * 契约 {@code DmConversationCreateRequest}。
     *
     * <p>{@code source}（会话入口来源）按契约收下但不下传：私信域的 {@code open} 没有来源参数，
     * 会话聚合也不持有该事实。交付层自己"记一笔来源"只会造出一个领域读不到的影子字段。
     * {@code listingId} 是二手咨询入口：非空时按 LISTING 来源处理准入与绑定。
     */
    public record DmConversationCreateRequest(@NotNull PublicId peerUserId, ConversationSource source,
                                              PublicId listingId) {
    }

    public enum ConversationSource {
        PROFILE, CONTENT, LISTING, ORDER, SEARCH
    }

    // ------------------------------------------------------------------ 消息

    @GetMapping("/conversations/{conversationId}/messages")
    public DmMessageListResponse thread(@PathVariable String conversationId,
                                        @RequestParam(required = false) String cursor,
                                        @RequestParam(defaultValue = "20") int limit,
                                        HttpServletRequest request) {
        PublicId id = parseId(conversationId);
        SocialCommandContext ctx = readContext(request);
        CursorPage<MessageView> page = messages.thread(ctx, id, cursor, limit);
        return new DmMessageListResponse(page.items().stream().map(V2DirectMessageController::toWire).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 会话内消息搜索（V113，契约 {@code GET /dm/conversations/{id}/search}）：
     * 服务端按页读取并解密当前会话的密文后做子串匹配；参与者与租户闸与 thread 同口径。
     */
    @GetMapping("/conversations/{conversationId}/search")
    public DmMessageListResponse searchThread(@PathVariable String conversationId,
                                              @RequestParam String keyword,
                                              @RequestParam(required = false) String cursor,
                                              @RequestParam(defaultValue = "20") int limit,
                                              HttpServletRequest request) {
        PublicId id = parseId(conversationId);
        SocialCommandContext ctx = readContext(request);
        CursorPage<MessageView> page = messages.searchThread(ctx, id, keyword, cursor, limit);
        return new DmMessageListResponse(page.items().stream().map(V2DirectMessageController::toWire).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 消息转发（V113，契约 {@code POST /dm/messages/forward}）：
     * 在每个目标会话新建一条文本消息，正文与原消息一致，forwardedFromMessageId 指向原消息。
     */
    @PostMapping("/messages/forward")
    @ResponseStatus(HttpStatus.CREATED)
    public DmMessageForwardResponse forward(@RequestBody @Valid DmMessageForwardRequest body,
                                            HttpServletRequest request) {
        SocialCommandContext ctx = commandContext(request);
        List<MessageView> views = messages.forward(ctx, body.messageId(),
                body.targetConversationIds());
        return new DmMessageForwardResponse(views.stream().map(V2DirectMessageController::toWire).toList());
    }

    /** 契约 {@code DmMessageForwardRequest}：转发一条消息到若干目标会话。 */
    public record DmMessageForwardRequest(@NotNull PublicId messageId,
                                          @Size(min = 1, max = 20) List<@NotNull PublicId> targetConversationIds) {
    }

    /** 契约 {@code DmMessageForwardResponse}：按入参顺序返回每个目标会话创建的新消息。 */
    public record DmMessageForwardResponse(List<DmMessage> items) {
    }

    @PostMapping("/conversations/{conversationId}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    public DmMessage send(@PathVariable String conversationId, @RequestBody @Valid DmMessageSendRequest body,
                          HttpServletRequest request) {
        PublicId id = parseId(conversationId);
        if (V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of("私信写操作必须携带 Idempotency-Key");
        }
        // 幂等键以 clientMessageId 为准：WS 帧没有 HTTP 头，只能用这个字段；REST 若继续用头，
        // 同一条消息在 WS ack 丢失后回退 REST 会因换键而落第二行（P1-29）。
        SocialCommandContext ctx = context(request, IdempotencyKey.of(body.clientMessageId().value()));
        SentMessage sent = messages.sendIn(ctx, id, body.body(), quotedContentOf(ctx.tenant(), body),
                body.replyToMessageId(), body.orderId());
        return toWire(sent.message());
    }

    public record DmMessageListResponse(List<DmMessage> items, String nextCursor, boolean hasMore) {
    }

    /**
     * 契约 {@code DmMessage}。
     *
     * <p>{@code kind} 由领域事实反推：{@code quotedContentId != null} 即 CARD，否则 TEXT——
     * 消息聚合只有这两种形态能落库（IMAGE/AUDIO 见 {@link #quotedContentOf}）。
     * {@code clientMessageId}、{@code mediaId}、{@code readAt} 在领域视图里没有对应事实
     * （已读位点挂在会话上、不回填单条消息），一律缺席而不是补一个假值。
     */
    public record DmMessage(String id, String conversationId, MessageKind kind, String body, String senderUserId,
                            boolean recalled, Instant sentAt, String readStatus, Instant readAt,
                            String forwardedFromMessageId, String replyToMessageId) {
    }

    /**
     * 契约 {@code DmMessageSendRequest}（required：clientMessageId + kind）。
     *
     * <p>{@code clientMessageId} 就是跨传输幂等键：REST 与 WS 都以它构造领域 scope，
     * 同一帧在 ack 丢失后回退 REST 只会重放首次结果，不会落第二条消息。
     * {@code body} 上限 2000（IM 打磨 2026-10-24 P1-6）：与领域 2000 码点同口径——
     * UTF-16 计 2000 字符内必然满足 2000 码点，消掉"过 4000 校验却被领域 400 拒"的双口径。
     */
    public record DmMessageSendRequest(@NotNull PublicId clientMessageId, @NotNull MessageKind kind,
                                       @Size(max = 2000) String body, CardType cardType, PublicId cardId,
                                       PublicId replyToMessageId, PublicId orderId) {
    }

    /** 契约 {@code DmMessageSendRequest.kind} 的取值域。 */
    public enum MessageKind {
        TEXT, IMAGE, AUDIO, CARD
    }

    /** 契约 {@code DmMessageSendRequest.cardType}：卡片指向的资源类型。 */
    public enum CardType {
        CONTENT, LISTING, ORDER
    }

    @PostMapping("/messages/{messageId}/recall")
    public DmMessage recall(@PathVariable String messageId, HttpServletRequest request) {
        PublicId id = parseId(messageId);
        MessageView revoked = messages.revokeView(commandContext(request), id);
        return toWire(revoked);
    }

    @PutMapping("/messages/{messageId}/read")
    public DmReadReceipt markRead(@PathVariable String messageId, HttpServletRequest request) {
        PublicId id = parseId(messageId);
        ReadReceiptView receipt = messages.markMessageRead(commandContext(request), id);
        return new DmReadReceipt(receipt.messageId().value(), receipt.conversationId().value(), receipt.readAt(),
                receipt.unreadCount());
    }

    /** 契约 {@code DmReadReceipt}：与领域回执字段一一对应。 */
    public record DmReadReceipt(String messageId, String conversationId, Instant readAt, Long unreadCount) {
    }

    // ------------------------------------------------------------------ 私有

    private static DmConversation toWire(DmConversationView view, PublicId listingId) {
        return toWire(view, listingId, null, false);
    }

    private static DmConversation toWire(DmConversationView view, PublicId listingId,
                                          DirectMessageApplicationService.ConversationDetail detail,
                                          boolean legacyMixedContext) {
        return toWire(view, listingId, detail, legacyMixedContext, null);
    }

    private static DmConversation toWire(DmConversationView view, PublicId listingId,
                                          DirectMessageApplicationService.ConversationDetail detail,
                                          boolean legacyMixedContext, ExpiredListingSummary listingHistory) {
        return new DmConversation(view.conversationId().value(), view.peerUserId().value(), view.peerHandle(),
                listingId == null ? null : listingId.value(), view.lastMessagePreview(), view.lastMessageAt(),
                view.unreadCount(), view.blocked(), view.pendingRequest(), view.pinned(), view.muted(),
                view.createdAt(), detail == null ? null : detail.role(), detail == null ? null : detail.remaining(),
                detail == null ? null : detail.actions(), detail == null ? null : detail.restrictedByMe(),
                detail == null ? null : detail.hidden(), legacyMixedContext,
                view.historyRestriction().isEmpty() ? null : view.historyRestriction(), listingHistory);
    }

    private boolean legacyMixedContext(long tenantId, PublicId conversationId, PublicId currentListingId) {
        if (currentListingId != null) return false;
        Map<PublicId, List<PublicId>> historical = listingLinks.listingIdsForConversations(tenantId,
                List.of(conversationId));
        return historical != null && !historical.getOrDefault(conversationId, List.of()).isEmpty();
    }

    private static DmMessage toWire(MessageView view) {
        return new DmMessage(view.messageId().value(), view.conversationId().value(),
                view.quotedContentId() == null ? MessageKind.TEXT : MessageKind.CARD,
                view.body(), view.senderId().value(), view.revoked(), view.createdAt(),
                view.readStatus(), view.readAt(),
                view.forwardedFromMessageId() == null ? null : view.forwardedFromMessageId().value(),
                view.replyToMessageId() == null ? null : view.replyToMessageId().value());
    }

    /**
     * 卡片消息 → 领域唯一的"引用内容"通道。
     *
     * <p>CONTENT 卡沿用私信域的内容访问判定；LISTING 卡在交付层先确认商品在本校可见
     * （{@code detail} 的 404/403 口径与商品面一致），再把商品 ID 走同一条引用通道落库——
     * 二手咨询复用论坛 IM，卡片只是"把商品钉进会话"的展示形态。ORDER 卡与 IMAGE/AUDIO
     * 仍显式拒绝：消息聚合没有对应事实，假装收下只会得到一条空正文消息。
     */
    private PublicId quotedContentOf(ActiveTenant actor, DmMessageSendRequest body) {
        return switch (body.kind()) {
            case TEXT -> null;
            case CARD -> {
                if (body.cardType() == CardType.ORDER) {
                    throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("ORDER 卡片尚未装配：订单引用的访问判定"
                            + "需要交易域只读端口，本轮未开放");
                }
                if (body.cardType() == null || body.cardId() == null) {
                    throw ErrorCode.VALIDATION_FAILED.of("CARD 消息必须携带 cardType 与 cardId");
                }
                if (body.cardType() == CardType.LISTING) {
                    secondhandListings.detail(actor, body.cardId());
                }
                yield body.cardId();
            }
            case IMAGE, AUDIO -> throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                    "私信的 " + body.kind() + " 消息尚未装配：消息聚合不保存媒体引用，mediaId 无处落库");
        };
    }

    /** 写命令上下文：租户与认证状态取服务端快照，幂等键取契约要求的请求头。 */
    private SocialCommandContext commandContext(HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("私信写操作必须携带 Idempotency-Key");
        }
        return context(request, key);
    }

    /** 读上下文：契约未为 GET 声明幂等头，现造一个只用于满足上下文结构的键（见类注释）。 */
    private SocialCommandContext readContext(HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        return context(request, key == null ? IdempotencyKey.of(PublicId.random().value()) : key);
    }

    private SocialCommandContext context(HttpServletRequest request, IdempotencyKey key) {
        ActiveTenant tenant = V2Requests.tenant(request);
        var snapshot = profiles.snapshotFor(tenant.actorId(), tenant.tenantId());
        return new SocialCommandContext(tenant, snapshot.status(), snapshot.verificationSchoolId(), key,
                snapshot.policyVersion(), TraceIdFilter.of(request));
    }

    /**
     * 路径上的 ID 只用于定位自己的资源：格式非法与不存在在交付层无法区分，统一按契约声明的
     * 404 处理（这几条路由都没声明 400），也不把内部解析细节回给客户端。
     */
    private static PublicId parseId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("私信资源不存在");
        }
        return PublicId.parse(raw);
    }
}
