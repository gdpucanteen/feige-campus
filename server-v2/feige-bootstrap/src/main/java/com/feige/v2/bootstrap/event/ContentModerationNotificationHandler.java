package com.feige.v2.bootstrap.event;

import java.util.Optional;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import com.feige.v2.content.domain.ContentRecord;
import com.feige.v2.content.port.ContentRepository;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.notification.NotificationDelivery;

/**
 * 内容管理动作事件（feige.v2.notify.queue）→ 作者本人通知。
 *
 * <p>2026-11-01 PM 审查补链：此前管理员对帖子执行置顶/加精/折叠/隐藏（管理删帖）/恢复时，
 * 作者只能自己去作者中心翻状态——没有任何主动触达。本处理器消费 content.moderated 事件，
 * 作者按 contentId 回查（匿名内容的真实作者不出事件总线，与审核结论处理器同口径）。
 *
 * <p>文案按动作分档：置顶/加精是好消息（恭喜口径），折叠/隐藏带必填理由（治理口径），
 * 恢复（解除隐藏）按"已恢复展示"。站内事实先落库（幂等），微信渠道未配置时降级为仅站内。
 */
public final class ContentModerationNotificationHandler {

    static final String KIND_CONTENT_MODERATION = "CONTENT_MODERATION";
    static final String ROUTE_MY_POSTS = "/v2/pages/my-posts/index";

    private final ContentRepository contents;
    private final NotificationApplicationService notifications;

    public ContentModerationNotificationHandler(ContentRepository contents,
                                                NotificationApplicationService notifications) {
        this.contents = contents;
        this.notifications = notifications;
    }

    public String onContentModerated(DomainEventEnvelope<?> envelope) {
        JsonNode payload = EventPayloads.payloadOf(envelope);
        PublicId contentId = EventPayloads.requirePublicId(payload, "contentId");
        long tenantId = EventPayloads.requireTenant(envelope);
        long revision = EventPayloads.requireLong(payload, "revision");
        String moderation = EventPayloads.requireText(payload, "moderation");
        String reason = EventPayloads.optionalText(payload, "reason");
        PublicId moderatorId = Optional.ofNullable(EventPayloads.optionalText(payload, "moderatorId"))
                .map(PublicId::parse)
                .orElse(null);

        Optional<ContentRecord> found = contents.findRecordById(contentId);
        if (found.isEmpty()) {
            return "content-moderated:missing";
        }
        ContentRecord content = found.get();
        if (content.tenantId() != tenantId) {
            // 事件信封与内容租户错位：宁可结单也不跨租户投递（伪造/串租户事件的最后一道闸）
            return "content-moderated:tenant-mismatch";
        }
        if (content.deletedAt() != null) {
            // 事件排队期间作者已删除内容：不再为一个不可查看的条目发管理通知
            return "content-moderated:deleted";
        }

        String subject = content.title() == null || content.title().isBlank()
                ? "你的内容" : "《" + truncate(content.title(), 40) + "》";
        final String title;
        final String body;
        switch (moderation) {
            case "PIN" -> {
                title = "内容被置顶";
                body = subject + "已被管理员置顶" + withReason(reason);
            }
            case "FEATURED" -> {
                title = "内容被加精";
                body = subject + "已被管理员加精" + withReason(reason);
            }
            case "COLLAPSE" -> {
                title = "内容被折叠";
                body = subject + "已被管理员折叠" + withReason(reason);
            }
            case "HIDE" -> {
                title = "内容被管理员处理";
                body = subject + "已被管理员处理（隐藏/删除）" + withReason(reason);
            }
            case "UNHIDE" -> {
                title = "内容已恢复展示";
                body = subject + "已恢复展示" + withReason(reason);
            }
            // 发射端只发五类（见 ContentApplicationService#moderateInTx）；
            // 出现其他枚举名按未知动作结单，不投递也不抛错（消费端向前兼容）。
            default -> {
                return "content-moderated:unknown-action:" + moderation;
            }
        }

        NotificationApplicationService.NotificationOutcome outcome = notifications.notifyRecipient(
                new NotificationApplicationService.NotificationCommand(
                        tenantId, content.authorId(), moderatorId, "CONTENT_MODERATED",
                        KIND_CONTENT_MODERATION, "content", contentId,
                        null,
                        envelope.eventId(),
                        title, body, ROUTE_MY_POSTS,
                        null, null,
                        Set.of(NotificationDelivery.Channel.WEBSOCKET,
                                NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                                NotificationDelivery.Channel.WECHAT_OFFICIAL),
                        envelope.traceId(), revision + ":" + moderation));
        return "content-moderated:" + outcome.status();
    }

    private static String withReason(String reason) {
        return reason == null || reason.isBlank() ? "" : "：" + truncate(reason, 300);
    }

    private static String truncate(String text, int maxCodePoints) {
        if (text.codePointCount(0, text.length()) <= maxCodePoints) {
            return text;
        }
        int end = text.offsetByCodePoints(0, maxCodePoints);
        return text.substring(0, end) + "…";
    }
}
