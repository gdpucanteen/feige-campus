package com.feige.v2.social.port;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.kernel.id.PublicId;

/**
 * 会话参与者个人偏好仓储（V125：置顶 + 免打扰）。
 *
 * <p>会话行 {@code conversation} 是"两人对"的关系事实；置顶/免打扰是<b>个人偏好</b>——
 * A 置顶不应让 B 也置顶。因此本端口按 (conversationId, participantId) 主键存一行偏好，
 * 没行 = 未置顶未免打扰（全部默认值）。
 *
 * <p>写入语义是 upsert：置顶/免打扰开关在首行时 INSERT，之后 UPDATE。重复置顶把
 * {@code pinned_at} 刷成当前时刻（微信口径：按"最近一次置顶动作"排序）；重复免打扰把
 * {@code muted_until} 刷成远期常量；取消置顶/免打扰把对应列置 NULL。
 */
public interface ConversationParticipantPrefRepository {

    /** 一条偏好视图（没行时全部为 null = 默认态）。 */
    record Pref(PublicId conversationId, PublicId participantId, long tenantId,
                Instant pinnedAt, Instant mutedUntil) {
        public boolean pinned() {
            return pinnedAt != null;
        }

        /** 免打扰生效中：muted_until 非空且晚于 now（远期常量 = 永久免打扰）。 */
        public boolean mutedNow(Instant now) {
            return mutedUntil != null && mutedUntil.isAfter(now);
        }
    }

    Optional<Pref> find(PublicId conversationId, PublicId participantId);

    /**
     * 置顶置位：{@code pinnedAt == null} 即取消置顶。upsert 语义（首行插入、既有行更新）。
     * 实现方必须带 tenant 谓词（与 find 同口径）。
     */
    void setPinnedAt(PublicId conversationId, PublicId participantId, long tenantId, Instant pinnedAt);

    /**
     * 免打扰置位：{@code mutedUntil == null} 即取消免打扰；非空 = 免打扰到该时刻
     * （当前产品只设远期常量 = 永久，列型为将来的"定时免打扰"留好接口）。upsert 语义。
     */
    void setMutedUntil(PublicId conversationId, PublicId participantId, long tenantId, Instant mutedUntil);

    /**
     * 列表渲染批量取偏好：我参与的若干会话里，我自己的偏好。用于会话列表把 pinned/muted
     * 标记随一行返回（N+1 收口：列表页一次取全，不逐会话查）。
     */
    Map<PublicId, Pref> findAllForParticipant(PublicId participantId, long tenantId,
                                              Set<PublicId> conversationIds);

    /**
     * 我当前免打扰生效中的会话 ID 集（unread-summary 红点总览排除用）。
     * 实现方必须带 tenant 谓词，且 {@code muted_until > now}。
     */
    Set<PublicId> mutedConversationIds(PublicId participantId, long tenantId, Instant now);
}
