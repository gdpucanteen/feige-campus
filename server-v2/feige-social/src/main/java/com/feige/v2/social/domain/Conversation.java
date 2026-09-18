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
 */
public final class Conversation {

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

    private Conversation(PublicId id, long tenantId, PublicId firstParticipant, PublicId secondParticipant,
                         Instant createdAt, Instant lastMessageAt, Instant updatedAt, long lockVersion) {
        this.id = Objects.requireNonNull(id, "id");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        if (tenantId < 0) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "会话租户非法");
        }
        if (firstParticipant == null || secondParticipant == null || firstParticipant.equals(secondParticipant)) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "会话必须是两个不同参与者的双向关系");
        }
        this.tenantId = tenantId;
        this.firstParticipant = firstParticipant;
        this.secondParticipant = secondParticipant;
        this.lastMessageAt = lastMessageAt;
        this.updatedAt = updatedAt == null ? createdAt : updatedAt;
        this.lockVersion = lockVersion;
    }

    public static Conversation open(PublicId id, long tenantId, PublicId first, PublicId second, Instant now) {
        return new Conversation(id, tenantId, first, second, now, null, now, 1L);
    }

    public static Conversation restore(PublicId id, long tenantId, PublicId first, PublicId second,
                                       Instant createdAt, Instant lastMessageAt, Instant updatedAt,
                                       long lockVersion) {
        return new Conversation(id, tenantId, first, second, createdAt, lastMessageAt, updatedAt, lockVersion);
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
