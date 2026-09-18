package com.feige.v2.platform.notification;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code notification} 事实行（V1）的平台侧视图。
 *
 * <p>列对应：{@code id / tenant_id / recipient_id / dedupe_key / kind / title_ciphertext /
 * body_ciphertext / masked / target_type / target_id / read_at / created_at}，
 * 唯一键 {@code uk_notification_dedupe (recipient_id, dedupe_key)}。
 *
 * <p>{@link #dedupeKey()} 的构造规则直接决定验收语义
 * （表注释："actorId+action+targetId，不同操作者不得被合并"）：
 * <pre>dedupeKey = actorId + ":" + action + ":" + targetType + ":" + targetId</pre>
 * 因此"同一个人对同一目标点两次赞"= 1 条事实，"两个人分别点赞同一内容"= 2 条事实。
 *
 * <p>{@link #masked()} 为真时 {@code title/body} 只可能是占位文案 —— 写入前必须已经过
 * 内容访问策略判定（见 {@code body_ciphertext} 列注释）。
 */
public record NotificationFact(
        PublicId id,
        long tenantId,
        PublicId recipientId,
        String dedupeKey,
        String kind,
        String title,
        String body,
        boolean masked,
        String targetType,
        PublicId targetId,
        String sourceEventId,
        Instant readAt,
        Instant createdAt) {

    public NotificationFact {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(recipientId, "recipientId");
        if (dedupeKey == null || dedupeKey.isBlank()) {
            throw new IllegalArgumentException("通知事实必须携带 dedupe_key");
        }
        if (dedupeKey.length() > 160) {
            throw new IllegalArgumentException("dedupe_key 超过列宽 160");
        }
    }

    /** 去重键的唯一构造入口，禁止调用方手拼。 */
    public static String dedupeKeyOf(PublicId actorId, String action, String targetType, PublicId targetId) {
        Objects.requireNonNull(action, "action");
        String actor = actorId == null ? "system" : actorId.value();
        String target = targetId == null ? targetType == null ? "none" : targetType : targetId.value();
        return actor + ":" + action + ":" + (targetType == null ? "-" : targetType) + ":" + target;
    }

    public NotificationFact maskedAs(String placeholderTitle, String placeholderBody) {
        return new NotificationFact(id, tenantId, recipientId, dedupeKey, kind, placeholderTitle,
                placeholderBody, true, targetType, targetId, sourceEventId, readAt, createdAt);
    }
}
