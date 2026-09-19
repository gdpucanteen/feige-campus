package com.feige.v2.web.rest.messaging;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.application.DirectMessageApplicationService;
import com.feige.v2.social.application.DirectMessageApplicationService.DmConversationView;
import com.feige.v2.social.application.DirectMessageApplicationService.MessageView;
import com.feige.v2.social.application.DirectMessageApplicationService.ReadReceiptView;
import com.feige.v2.social.application.DirectMessageApplicationService.SentMessage;
import com.feige.v2.social.application.SocialCommandContext;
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

    public V2DirectMessageController(DirectMessageApplicationService messages,
                                     StudentVerificationApplicationService profiles) {
        this.messages = messages;
        this.profiles = profiles;
    }

    // ------------------------------------------------------------------ 会话

    @GetMapping("/conversations")
    public DmConversationListResponse conversations(@RequestParam(required = false) String cursor,
                                                    @RequestParam(defaultValue = "20") int limit,
                                                    HttpServletRequest request) {
        SocialCommandContext ctx = readContext(request);
        CursorPage<DmConversationView> page = messages.conversationViews(ctx, cursor, limit);
        return new DmConversationListResponse(page.items().stream().map(V2DirectMessageController::toWire).toList(),
                page.nextCursor(), page.hasMore());
    }

    @PostMapping("/conversations")
    @ResponseStatus(HttpStatus.CREATED)
    public DmConversation openConversation(@RequestBody @Valid DmConversationCreateRequest body,
                                           HttpServletRequest request) {
        SocialCommandContext ctx = commandContext(request);
        return toWire(messages.openView(ctx, body.peerUserId()));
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
     */
    public record DmConversation(String id, String peerUserId, String peerHandle, Instant lastMessageAt,
                                 Long unreadCount, Instant createdAt) {
    }

    /**
     * 契约 {@code DmConversationCreateRequest}。
     *
     * <p>{@code source}（会话入口来源）按契约收下但不下传：私信域的 {@code open} 没有来源参数，
     * 会话聚合也不持有该事实。交付层自己"记一笔来源"只会造出一个领域读不到的影子字段。
     */
    public record DmConversationCreateRequest(@NotNull PublicId peerUserId, ConversationSource source) {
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

    @PostMapping("/conversations/{conversationId}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    public DmMessage send(@PathVariable String conversationId, @RequestBody @Valid DmMessageSendRequest body,
                          HttpServletRequest request) {
        PublicId id = parseId(conversationId);
        SocialCommandContext ctx = commandContext(request);
        SentMessage sent = messages.sendIn(ctx, id, body.body(), quotedContentOf(body));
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
                            boolean recalled, Instant sentAt) {
    }

    /**
     * 契约 {@code DmMessageSendRequest}（required：clientMessageId + kind）。
     *
     * <p>{@code clientMessageId} 按契约收下但<b>不参与去重</b>：私信域的去重键是
     * {@code Idempotency-Key} 与 (会话, 动作) 组成的作用域键，消息聚合没有客户端消息 ID 这一列。
     * 把它当第二把锁需要领域先落这个事实；交付层单方面写会造出"看着双保险、实际只有幂等头生效"的假象。
     */
    public record DmMessageSendRequest(@NotNull PublicId clientMessageId, @NotNull MessageKind kind,
                                       @Size(max = 4000) String body, PublicId mediaId, CardType cardType,
                                       PublicId cardId) {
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

    private static DmConversation toWire(DmConversationView view) {
        return new DmConversation(view.conversationId().value(), view.peerUserId().value(), view.peerHandle(),
                view.lastMessageAt(), view.unreadCount(), view.createdAt());
    }

    private static DmMessage toWire(MessageView view) {
        return new DmMessage(view.messageId().value(), view.conversationId().value(),
                view.quotedContentId() == null ? MessageKind.TEXT : MessageKind.CARD,
                view.body(), view.senderId().value(), view.revoked(), view.createdAt());
    }

    /**
     * 卡片消息 → 领域唯一的"引用内容"通道。
     *
     * <p>私信域把被引用的东西先过内容访问判定（{@code decideInteract(SHARE)}）再落
     * {@code quotedContentId}，所以这条通道只认内容 ID：LISTING/ORDER 卡片拿商品/订单 ID 去问内容
     * 闸门，判的其实是另一回事，放行等于给交易 ID 开了个绕过判定的口子——只能显式拒绝，
     * 不能"先存下来看看"。IMAGE/AUDIO 同理：消息聚合没有媒体列，假装收下只会得到一条空正文消息。
     */
    private static PublicId quotedContentOf(DmMessageSendRequest body) {
        return switch (body.kind()) {
            case TEXT -> null;
            case CARD -> {
                if (body.cardType() != CardType.CONTENT) {
                    throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("卡片消息目前只支持引用内容（CONTENT），"
                            + body.cardType() + " 卡片的分享判定尚未在私信域装配");
                }
                if (body.cardId() == null) {
                    throw ErrorCode.VALIDATION_FAILED.of("CARD 消息必须携带 cardId");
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
            throw ErrorCode.VALIDATION_FAILED.of("私信写操作必须携带 Idempotency-Key 头");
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
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(tenant.actorId(), tenant.tenantId());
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
