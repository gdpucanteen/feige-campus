package com.feige.v2.social.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

/**
 * 私信消息。
 *
 * <p>撤回是"可见性事实"而不是删除：行与正文都保留（争议可核查），只把对外呈现改成占位。
 *
 * <p>{@code quotedContentId} 携带被引用内容时，投递前必须对<b>收件人</b>重新过一次内容访问判定：
 * 发送者当时有权，不代表收件人有权（认证状态不同、策略可能已变更）。
 */
public final class DirectMessage {

    /** 撤回后的统一占位文案：不区分"谁撤回的"，避免旁观者从文案推断撤回方。 */
    public static final String REVOKED_PLACEHOLDER = "[消息已撤回]";

    /** 90 day retention destruction safe placeholder; original body and quote are not exposed. */
    public static final String DESTROYED_PLACEHOLDER = "[\u6D88\u606F\u5DF2\u9500\u6BC1]";

    private final PublicId id;
    private final PublicId conversationId;
    private final PublicId senderId;
    private final PublicId recipientId;
    private final long tenantId;
    private final Instant createdAt;
    private final String scopedIdempotencyKey;
    private final PublicId quotedContentId;
    /** 转发来源消息 ID（V113）：转发 = 在目标会话新建一条文本消息，正文与原消息一致；本列仅作展示/审计回链。 */
    private final PublicId forwardedFromMessageId;
    /** 引用的本会话消息 ID（V130）：只回链不复制正文；服务端校验同会话/同租户/未撤回未销毁。 */
    private final PublicId replyToMessageId;

    private String body;
    private boolean destroyed;
    private DirectMessageStatus status;
    private Instant revokedAt;
    private Instant deliveredAt;
    private Instant readAt;
    private long lockVersion;

    private DirectMessage(PublicId id, PublicId conversationId, PublicId senderId, PublicId recipientId,
                          long tenantId, PublicId quotedContentId, PublicId forwardedFromMessageId,
                          PublicId replyToMessageId, String body, DirectMessageStatus status,
                          String scopedIdempotencyKey, Instant createdAt, Instant revokedAt, Instant deliveredAt,
                          Instant readAt, long lockVersion) {
        this.id = Objects.requireNonNull(id, "id");
        this.conversationId = Objects.requireNonNull(conversationId, "conversationId");
        this.senderId = Objects.requireNonNull(senderId, "senderId");
        this.recipientId = Objects.requireNonNull(recipientId, "recipientId");
        this.scopedIdempotencyKey = Objects.requireNonNull(scopedIdempotencyKey, "scopedIdempotencyKey");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        if (tenantId < 0) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "私信租户非法");
        }
        if (status == DirectMessageStatus.REVOKED && revokedAt == null) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "撤回必须记录时间");
        }
        this.tenantId = tenantId;
        this.quotedContentId = quotedContentId;
        this.forwardedFromMessageId = forwardedFromMessageId;
        this.replyToMessageId = replyToMessageId;
        this.body = requireBody(body);
        this.status = status;
        this.revokedAt = revokedAt;
        this.deliveredAt = deliveredAt;
        this.readAt = readAt;
        this.lockVersion = lockVersion;
    }

    public static DirectMessage send(PublicId id, PublicId conversationId, PublicId senderId, PublicId recipientId,
                                     long tenantId, PublicId quotedContentId, String body,
                                     String scopedIdempotencyKey, Instant createdAt) {
        return send(id, conversationId, senderId, recipientId, tenantId, quotedContentId, null, null, body,
                scopedIdempotencyKey, createdAt);
    }

    /** 发送入口（V113）：{@code forwardedFromMessageId} 非空时标记此消息为转发自某条原消息。 */
    public static DirectMessage send(PublicId id, PublicId conversationId, PublicId senderId, PublicId recipientId,
                                     long tenantId, PublicId quotedContentId, PublicId forwardedFromMessageId,
                                     String body, String scopedIdempotencyKey, Instant createdAt) {
        return send(id, conversationId, senderId, recipientId, tenantId, quotedContentId, forwardedFromMessageId,
                null, body, scopedIdempotencyKey, createdAt);
    }

    /** 发送入口（V130）：{@code replyToMessageId} 非空时标记此消息引用本会话的某条消息。 */
    public static DirectMessage send(PublicId id, PublicId conversationId, PublicId senderId, PublicId recipientId,
                                     long tenantId, PublicId quotedContentId, PublicId forwardedFromMessageId,
                                     PublicId replyToMessageId, String body, String scopedIdempotencyKey,
                                     Instant createdAt) {
        return new DirectMessage(id, conversationId, senderId, recipientId, tenantId, quotedContentId,
                forwardedFromMessageId, replyToMessageId, body, DirectMessageStatus.SENT, scopedIdempotencyKey,
                createdAt, null, null, null, 1L);
    }

    public static DirectMessage restore(PublicId id, PublicId conversationId, PublicId senderId,
                                        PublicId recipientId, long tenantId, PublicId quotedContentId, String body,
                                        DirectMessageStatus status, String scopedIdempotencyKey, Instant createdAt,
                                        Instant revokedAt, Instant deliveredAt, Instant readAt, long lockVersion) {
        return restore(id, conversationId, senderId, recipientId, tenantId, quotedContentId, null, null, body,
                status, scopedIdempotencyKey, createdAt, revokedAt, deliveredAt, readAt, lockVersion);
    }

    /** 恢复入口（V113）：携带 {@code forwardedFromMessageId} 的持久化事实回放。 */
    public static DirectMessage restore(PublicId id, PublicId conversationId, PublicId senderId,
                                        PublicId recipientId, long tenantId, PublicId quotedContentId,
                                        PublicId forwardedFromMessageId, String body,
                                        DirectMessageStatus status, String scopedIdempotencyKey, Instant createdAt,
                                        Instant revokedAt, Instant deliveredAt, Instant readAt, long lockVersion) {
        return restore(id, conversationId, senderId, recipientId, tenantId, quotedContentId,
                forwardedFromMessageId, null, body, status, scopedIdempotencyKey, createdAt, revokedAt,
                deliveredAt, readAt, lockVersion);
    }

    /** 恢复入口（V130）：携带 {@code replyToMessageId} 的持久化事实回放。 */
    public static DirectMessage restore(PublicId id, PublicId conversationId, PublicId senderId,
                                        PublicId recipientId, long tenantId, PublicId quotedContentId,
                                        PublicId forwardedFromMessageId, PublicId replyToMessageId, String body,
                                        DirectMessageStatus status, String scopedIdempotencyKey, Instant createdAt,
                                        Instant revokedAt, Instant deliveredAt, Instant readAt, long lockVersion) {
        return restore(id, conversationId, senderId, recipientId, tenantId, quotedContentId, forwardedFromMessageId,
                replyToMessageId, body, status, scopedIdempotencyKey, createdAt, revokedAt, deliveredAt, readAt,
                lockVersion, false);
    }

    public static DirectMessage restore(PublicId id, PublicId conversationId, PublicId senderId,
                                        PublicId recipientId, long tenantId, PublicId quotedContentId,
                                        PublicId forwardedFromMessageId, PublicId replyToMessageId, String body,
                                        DirectMessageStatus status, String scopedIdempotencyKey, Instant createdAt,
                                        Instant revokedAt, Instant deliveredAt, Instant readAt, long lockVersion,
                                        boolean destroyed) {
        DirectMessage restored = new DirectMessage(id, conversationId, senderId, recipientId, tenantId, quotedContentId,
                forwardedFromMessageId, replyToMessageId, body, status, scopedIdempotencyKey, createdAt,
                revokedAt, deliveredAt, readAt, lockVersion);
        restored.destroyed = destroyed;
        return restored;
    }

    /**
     * 撤回：只有发送者、且必须在撤回窗口内；只挡已撤回（论坛 B2 / 裁决 D4）——
     * 此前还挡 READ，而收件人进会话即逐条置读，撤回功能事实失效；撤回是"呈现层占位"
     * 不是消息生命周期终止，已读不影响其语义。
     */
    public DirectMessage revoke(PublicId actorId, Instant now, Duration window) {
        if (!senderId.equals(actorId)) {
            throw new V2Exception(ErrorCode.ACCESS_DENIED, "只能撤回自己发送的消息");
        }
        if (status == DirectMessageStatus.REVOKED) {
            throw ErrorCode.CONFLICT.of("消息已撤回，不可重复撤回");
        }
        if (window != null && Duration.between(createdAt, now).compareTo(window) > 0) {
            throw ErrorCode.VALIDATION_FAILED.of("已超过可撤回时间窗口");
        }
        this.status = DirectMessageStatus.REVOKED;
        this.revokedAt = now;
        this.lockVersion++;
        return this;
    }

    public DirectMessage markDelivered(Instant now) {
        if (deliveredAt == null) {
            this.deliveredAt = now;
            this.lockVersion++;
        }
        return this;
    }

    public DirectMessage markRead(Instant now) {
        if (readAt == null) {
            this.readAt = now;
            this.status = DirectMessageStatus.READ;
            this.lockVersion++;
        }
        return this;
    }

    /** 对外呈现的正文：撤回后统一占位，双方看到的一致。 */
    public String renderedBody() {
        return status == DirectMessageStatus.REVOKED ? REVOKED_PLACEHOLDER : body;
    }

    public boolean destroyed() {
        return destroyed;
    }

    public boolean revoked() {
        return status == DirectMessageStatus.REVOKED;
    }

    public boolean carriesContent() {
        return quotedContentId != null;
    }

    private static String requireBody(String body) {
        if (body == null || body.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("私信正文不能为空");
        }
        if (body.codePointCount(0, body.length()) > 2_000) {
            throw ErrorCode.VALIDATION_FAILED.of("私信正文超过 2000 字");
        }
        return body;
    }

    public PublicId id() {
        return id;
    }

    public PublicId conversationId() {
        return conversationId;
    }

    public PublicId senderId() {
        return senderId;
    }

    public PublicId recipientId() {
        return recipientId;
    }

    public long tenantId() {
        return tenantId;
    }

    public PublicId quotedContentId() {
        return quotedContentId;
    }

    /** 转发来源消息 ID（V113）；普通发送消息返回 null。 */
    public PublicId forwardedFromMessageId() {
        return forwardedFromMessageId;
    }

    public PublicId replyToMessageId() {
        return replyToMessageId;
    }

    public DirectMessageStatus status() {
        return status;
    }

    public String scopedIdempotencyKey() {
        return scopedIdempotencyKey;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant revokedAt() {
        return revokedAt;
    }

    public Instant deliveredAt() {
        return deliveredAt;
    }

    public Instant readAt() {
        return readAt;
    }

    public long lockVersion() {
        return lockVersion;
    }

    public String persistedBodyForStorage() {
        return body;
    }
}
