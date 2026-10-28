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
        String route,
        boolean masked,
        String targetType,
        PublicId targetId,
        String sourceEventId,
        Instant readAt,
        Instant createdAt) {

    /** V126 运营推送的 sourceEventId 前缀："admin-push:<taskId>"。频率限流按此前缀统计。 */
    public static final String ADMIN_PUSH_EVENT_PREFIX = "admin-push:";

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
        return dedupeKeyOf(actorId, action, targetType, targetId, null);
    }

    /**
     * 带去重令牌的构造（论坛 P1-3 逐消息口径）：令牌非空时键尾再拼一段 {@code ":token"}——
     * 同一 (收件人, 操作者, 动作, 目标) 内需要逐事实区分的场景（DM 传消息 ID）各自成键、
     * 各自触达渠道；导航语义仍由 targetId 承担。令牌只进键，不参与任何校验。
     */
    public static String dedupeKeyOf(PublicId actorId, String action, String targetType, PublicId targetId,
                                     String dedupeToken) {
        Objects.requireNonNull(action, "action");
        String actor = actorId == null ? "system" : actorId.value();
        String target = targetId == null ? targetType == null ? "none" : targetType : targetId.value();
        String base = actor + ":" + action + ":" + (targetType == null ? "-" : targetType) + ":" + target;
        return dedupeToken == null ? base : base + ":" + dedupeToken;
    }

    public NotificationFact maskedAs(String placeholderTitle, String placeholderBody) {
        return new NotificationFact(id, tenantId, recipientId, dedupeKey, kind, placeholderTitle,
                placeholderBody, route, true, targetType, targetId, sourceEventId, readAt, createdAt);
    }
}
