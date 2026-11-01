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
 * 内容审核结论事件（feige.v2.notify.queue）→ 作者本人通知。
 *
 * <p>事件载荷刻意不带作者 ID：匿名内容的真实作者不能经事件总线外泄；
 * 收件人由本处理器按 contentId 回查内容记录得到，且校验记录租户与信封租户一致。
 *
 * <p>通过→"已通过审核"；驳回→带上审核原因并提示改完可重新提交（作者中心支持重提）。
 * 站内事实先落库（幂等），微信渠道未配置时由渠道适配器降级为仅站内。
 */
public final class ContentReviewNotificationHandler {

    static final String KIND_CONTENT_REVIEW = "CONTENT_REVIEW";
    static final String ROUTE_MY_POSTS = "/v2/pages/my-posts/index";

    private final ContentRepository contents;
    private final NotificationApplicationService notifications;

    public ContentReviewNotificationHandler(ContentRepository contents,
                                            NotificationApplicationService notifications) {
        this.contents = contents;
        this.notifications = notifications;
    }

    public String onContentReviewed(DomainEventEnvelope<?> envelope) {
        JsonNode payload = EventPayloads.payloadOf(envelope);
        PublicId contentId = EventPayloads.requirePublicId(payload, "contentId");
        long tenantId = EventPayloads.requireTenant(envelope);
        long revision = EventPayloads.requireLong(payload, "revision");
        boolean approved = requireBoolean(payload, "approved");
        PublicId reviewerId = Optional.ofNullable(EventPayloads.optionalText(payload, "reviewerId"))
                .map(PublicId::parse)
                .orElse(null);
        String reason = EventPayloads.optionalText(payload, "reason");

        Optional<ContentRecord> found = contents.findRecordById(contentId);
        if (found.isEmpty()) {
            return "content-reviewed:missing";
        }
        ContentRecord content = found.get();
        if (content.tenantId() != tenantId) {
            // 事件信封与内容租户错位：宁可结单也不跨租户投递（伪造/串租户事件的最后一道闸）
            return "content-reviewed:tenant-mismatch";
        }
        if (content.deletedAt() != null) {
            // 事件排队期间作者已删除内容：不再为一个不可查看的条目发"审核通过"
            return "content-reviewed:deleted";
        }

        String subject = content.title() == null || content.title().isBlank()
                ? "你的内容" : "《" + truncate(content.title(), 40) + "》";
        String body = approved
                ? subject + "已通过审核"
                : subject + "未通过审核" + (reason == null || reason.isBlank()
                        ? "，请修改后重新提交"
                        : "：" + truncate(reason, 300) + "，修改后可重新提交");

        NotificationApplicationService.NotificationOutcome outcome = notifications.notifyRecipient(
                new NotificationApplicationService.NotificationCommand(
                        tenantId, content.authorId(), reviewerId, "CONTENT_REVIEWED",
                        KIND_CONTENT_REVIEW, "content", contentId,
                        // contentId 传 null：正文是静态结论（不含内容摘要），无需收件人访问策略快照；
                        // 导航目标已由 targetId/route 承担。
                        null,
                        envelope.eventId(),
                        approved ? "内容审核通过" : "内容审核未通过", body, ROUTE_MY_POSTS,
                        // 去重令牌含修订号与结论：同一次结论重复投递只落一条，但"通过后再驳回"是另一条事实
                        null, null,
                        Set.of(NotificationDelivery.Channel.WEBSOCKET,
                                NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                                NotificationDelivery.Channel.WECHAT_OFFICIAL),
                        envelope.traceId(), revision + ":" + approved));
        return "content-reviewed:" + outcome.status();
    }

    private static boolean requireBoolean(JsonNode payload, String field) {
        JsonNode value = payload.get(field);
        if (value == null || !value.isBoolean()) {
            throw ErrorCode.VALIDATION_FAILED.of("事件负载字段 " + field + " 必须是布尔值");
        }
        return value.asBoolean();
    }

    private static String truncate(String text, int maxCodePoints) {
        if (text.codePointCount(0, text.length()) <= maxCodePoints) {
            return text;
        }
        int end = text.offsetByCodePoints(0, maxCodePoints);
        return text.substring(0, end) + "…";
    }
}
