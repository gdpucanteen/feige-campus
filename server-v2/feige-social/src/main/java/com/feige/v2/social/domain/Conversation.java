package com.feige.v2.social.domain;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

/**
 * 私信会话（双方）。
 *
 * <p>会话是"关系事实"而不是消息集合的视图：租户、参与者、已读位点与路由状态都必须在同一处演进，
 * 否则跨实例路由与已读回执会出现两个真源。
 *
 * <p>{@code tenantId} 只有一个值：双方必须同校，应用层在建会话时校验，
 * 不一致直接 {@code TENANT_MISMATCH}（私信不存在合法的跨校通道）。
 *
 * <p><b>陌生消息请求态</b>（Threads requests 同型，2026-10-08 批次）：发起方未被对方关注时
 * 建立的会话落 {@code pendingRequest=true}，{@code openerId} 记发起方。请求态下发起方最多发
 * 3 条（{@code DM_REQUEST_LIMIT}，应用层硬闸）；接收方回复即视为接受，也可显式接受/隐藏。
 * 存量会话 {@code openerId=null} 恒非请求态。
 */
public final class Conversation {

    /** 请求态下发起方的发送上限（服务端硬闸口径，契约 DmConversation.pendingRequest 描述同步）。 */
    public static final int REQUEST_MESSAGE_LIMIT = 3;

    private final PublicId id;
    private final long tenantId;
    private final PublicId firstParticipant;
    private final PublicId secondParticipant;
    private final Instant createdAt;

    private final Map<PublicId, Instant> lastReadAt = new LinkedHashMap<>();
    private final Map<PublicId, RealtimeRouteToken> routes = new LinkedHashMap<>();
    private final Map<PublicId, Integer> undelivered = new LinkedHashMap<>();

    private Instant lastMessageAt;
    private Instant updatedAt;
    private long lockVersion;

    private boolean pendingRequest;
    private boolean requestHidden;
    private final PublicId openerId;

    private Conversation(PublicId id, long tenantId, PublicId firstParticipant, PublicId secondParticipant,
                         Instant createdAt, Instant lastMessageAt, Instant updatedAt, long lockVersion,
                         boolean pendingRequest, boolean requestHidden, PublicId openerId) {
        this.id = Objects.requireNonNull(id, "id");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        if (tenantId < 0) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "会话租户非法");
        }
        if (firstParticipant == null || secondParticipant == null || firstParticipant.equals(secondParticipant)) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "会话必须是两个不同参与者的双向关系");
        }
        if (pendingRequest && openerId == null) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "请求态会话必须登记发起方");
        }
        this.tenantId = tenantId;
        this.firstParticipant = firstParticipant;
        this.secondParticipant = secondParticipant;
        this.lastMessageAt = lastMessageAt;
        this.updatedAt = updatedAt == null ? createdAt : updatedAt;
        this.lockVersion = lockVersion;
        this.pendingRequest = pendingRequest;
        this.requestHidden = requestHidden;
        this.openerId = openerId;
    }

    public static Conversation open(PublicId id, long tenantId, PublicId first, PublicId second, Instant now) {
        return open(id, tenantId, first, second, now, false);
    }

    /** @param pendingRequest 请求态（发起方未被对方关注）；发起方即 first 参与者。 */
    public static Conversation open(PublicId id, long tenantId, PublicId opener, PublicId other, Instant now,
                                    boolean pendingRequest) {
        return new Conversation(id, tenantId, opener, other, now, null, now, 1L, pendingRequest, false, opener);
    }

    public static Conversation restore(PublicId id, long tenantId, PublicId first, PublicId second,
                                       Instant createdAt, Instant lastMessageAt, Instant updatedAt,
                                       long lockVersion) {
        return new Conversation(id, tenantId, first, second, createdAt, lastMessageAt, updatedAt, lockVersion,
                false, false, null);
    }

    /** 全字段还原（V65 起含请求态三事实）。 */
    public static Conversation restore(PublicId id, long tenantId, PublicId first, PublicId second,
                                       Instant createdAt, Instant lastMessageAt, Instant updatedAt,
                                       long lockVersion, boolean pendingRequest, boolean requestHidden,
                                       PublicId openerId) {
        return new Conversation(id, tenantId, first, second, createdAt, lastMessageAt, updatedAt, lockVersion,
                pendingRequest, requestHidden, openerId);
    }

    public boolean hasParticipant(PublicId actorId) {
        return firstParticipant.equals(actorId) || secondParticipant.equals(actorId);
    }

    public PublicId otherParticipant(PublicId actorId) {
        requireParticipant(actorId);
        return firstParticipant.equals(actorId) ? secondParticipant : firstParticipant;
    }

    public void requireParticipant(PublicId actorId) {
        if (!hasParticipant(actorId)) {
            throw new V2Exception(ErrorCode.ACCESS_DENIED, "不是该会话的参与者");
        }
    }

    public Conversation recordMessage(Instant now) {
        this.lastMessageAt = Objects.requireNonNull(now, "now");
        touch(now);
        return this;
    }

    /**
     * 已读位点只前进不回退：客户端可能重放旧位点（弱网重试），
     * 回退会把已读的消息重新点亮成未读。
     */
    public Conversation markRead(PublicId participantId, Instant readAt) {
        requireParticipant(participantId);
        Instant previous = lastReadAt.get(participantId);
        if (previous != null && !readAt.isAfter(previous)) {
            return this;
        }
        lastReadAt.put(participantId, readAt);
        touch(readAt);
        return this;
    }

    /**
     * 接受陌生消息请求：请求态摘除，双方回到正常收发。
     * 幂等（非请求态调用是同一状态）；接收方回复即接受走同一转移。
     */
    public Conversation acceptRequest(PublicId participantId, Instant now) {
        requireParticipant(participantId);
        if (!pendingRequest) {
            return this;
        }
        pendingRequest = false;
        touch(now);
        return this;
    }

    /** 隐藏请求：只有接收方可操作（发起方自己的请求不可自隐）。幂等。 */
    public Conversation hideRequest(PublicId participantId, Instant now) {
        requireParticipant(participantId);
        requireReceiver(participantId, "隐藏");
        requestHidden = true;
        touch(now);
        return this;
    }

    /** 取消隐藏：同隐藏的方向约束。幂等。 */
    public Conversation unhideRequest(PublicId participantId, Instant now) {
        requireParticipant(participantId);
        requireReceiver(participantId, "取消隐藏");
        requestHidden = false;
        touch(now);
        return this;
    }

    private void requireReceiver(PublicId participantId, String action) {
        if (isOpener(participantId)) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "发起方不能" + action + "自己发出的请求");
        }
    }

    public boolean pendingRequest() {
        return pendingRequest;
    }

    public boolean requestHidden() {
        return requestHidden;
    }

    public boolean isOpener(PublicId actorId) {
        return openerId != null && openerId.equals(actorId);
    }

    public PublicId openerId() {
        return openerId;
    }

    public Conversation registerRoute(RealtimeRouteToken token) {
        requireParticipant(token.recipientId());
        routes.put(token.recipientId(), token);
        return this;
    }

    public RealtimeRouteToken routeOf(PublicId participantId) {
        return routes.get(participantId);
    }

    /** 离线期间的消息条数：进入会话后由 flush 动作清零。 */
    public Conversation recordUndelivered(PublicId participantId) {
        requireParticipant(participantId);
        undelivered.merge(participantId, 1, Integer::sum);
        return this;
    }

    public int undeliveredCount(PublicId participantId) {
        return undelivered.getOrDefault(participantId, 0);
    }

    public int clearUndelivered(PublicId participantId) {
        Integer previous = undelivered.put(participantId, 0);
        return previous == null ? 0 : previous;
    }

    /** 未读数由 lastReadAt 位点推导，不另存计数器：两个真源必然漂移。 */
    public Instant lastReadAt(PublicId participantId) {
        return lastReadAt.get(participantId);
    }

    public java.util.Set<PublicId> participants() {
        return Set.of(firstParticipant, secondParticipant);
    }

    private void touch(Instant now) {
        this.updatedAt = now;
        this.lockVersion++;
    }

    public PublicId id() {
        return id;
    }

    public long tenantId() {
        return tenantId;
    }

    public PublicId firstParticipant() {
        return firstParticipant;
    }

    public PublicId secondParticipant() {
        return secondParticipant;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant lastMessageAt() {
        return lastMessageAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long lockVersion() {
        return lockVersion;
    }
}
