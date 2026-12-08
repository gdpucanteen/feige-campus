package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 交易通知端口：接单成功、发货、放款、退款结果等触达用户的通知。
 *
 * <p>通知是"尽力而为"的旁路，不得成为状态迁移的前置条件；模板渲染在 platform 上下文，
 * 交易域只提供模板键与参数，避免把文案写进领域代码。
 *
 * <p>目标双维度（2026-11-07）：{@code targetType="order"}（默认，历史全部通知）回链到订单；
 * {@code targetType="listing"} 回链到商品（如"你想要的商品降价了"——此时还没有订单）。
 * {@code relatedId} 在两种语义下都是那根跳转目标的 UUID：订单场景=orderId，商品场景=listingId。
 */
public interface NotificationPort {

    void notify(Notice notice);

    String TARGET_ORDER = "order";
    String TARGET_LISTING = "listing";
    String TARGET_CAMPAIGN = "campaign";
    String TARGET_LEGACY_COMMENT = "legacy_comment";
    String TARGET_LEGACY_LISTING = "legacy_listing";
    String TARGET_LEGACY_FORUM_COMMENT = "legacy_forum_comment";

    record Notice(long tenantId, PublicId recipientId, String templateKey,
                  PublicId relatedId, Map<String, String> params, Instant at,
                  String targetType) {

        /** 订单维度便捷构造（历史全部调用点）：targetType 默认 "order"。 */
        public Notice(long tenantId, PublicId recipientId, String templateKey,
                      PublicId relatedOrderId, Map<String, String> params, Instant at) {
            this(tenantId, recipientId, templateKey, relatedOrderId, params, at, TARGET_ORDER);
        }

        public Notice {
            recipientId = Objects.requireNonNull(recipientId, "recipientId");
            relatedId = Objects.requireNonNull(relatedId, "relatedId");
            templateKey = Invariant.requireText(templateKey, ErrorCode.VALIDATION_FAILED, "通知缺少模板键");
            params = params == null ? Map.of() : Map.copyOf(params);
            at = Objects.requireNonNull(at, "at");
            targetType = (targetType == null || targetType.isBlank()) ? TARGET_ORDER : targetType;
            if (tenantId <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("通知缺少租户归属");
            }
            if (!TARGET_ORDER.equals(targetType) && !TARGET_LISTING.equals(targetType)
                    && !TARGET_LEGACY_COMMENT.equals(targetType)
                    && !TARGET_LEGACY_LISTING.equals(targetType)
                    && !TARGET_LEGACY_FORUM_COMMENT.equals(targetType)
                    && !TARGET_CAMPAIGN.equals(targetType)) {
                throw ErrorCode.VALIDATION_FAILED.of("通知 targetType 不受支持: " + targetType);
            }
        }

        /** 添加只参与站内通知唯一键、不参与标题/正文渲染的事件区分符。 */
        public Notice withDedupeDiscriminator(String discriminator) {
            String value = Invariant.requireText(discriminator, ErrorCode.VALIDATION_FAILED,
                    "通知去重区分符不能为空");
            java.util.HashMap<String, String> nextParams = new java.util.HashMap<>(params);
            nextParams.put("_dedupeDiscriminator", value);
            return new Notice(tenantId, recipientId, templateKey, relatedId, nextParams, at, targetType);
        }

        /** 商品维度便捷构造（无订单的事件，如降价通知想要者）。 */
        public static Notice listing(long tenantId, PublicId recipientId, String templateKey,
                                     PublicId listingId, Map<String, String> params, Instant at) {
            return new Notice(tenantId, recipientId, templateKey, listingId, params, at, TARGET_LISTING);
        }

        /** 历史匿名商品留言提醒，targetId 是留言 ID，客户端应打开本人私有管理页。 */
        public static Notice legacyComment(long tenantId, PublicId recipientId, PublicId commentId, Instant at) {
            return legacyComment(tenantId, recipientId, commentId, 1, at);
        }

        public static Notice legacyComment(long tenantId, PublicId recipientId, PublicId commentId,
                                           int reminderOrdinal, Instant at) {
            return new Notice(tenantId, recipientId, "secondhand.legacy.comment", commentId, java.util.Map.of(),
                    at, TARGET_LEGACY_COMMENT).withReminderOrdinal(reminderOrdinal);
        }

        /** 历史匿名商品作者提醒，点击后进入本人商品管理页。 */
        public static Notice legacyListing(long tenantId, PublicId recipientId, PublicId listingId, Instant at) {
            return legacyListing(tenantId, recipientId, listingId, 1, at);
        }

        public static Notice legacyListing(long tenantId, PublicId recipientId, PublicId listingId,
                                           int reminderOrdinal, Instant at) {
            return new Notice(tenantId, recipientId, "secondhand.legacy.listing", listingId, java.util.Map.of(),
                    at, TARGET_LEGACY_LISTING).withReminderOrdinal(reminderOrdinal);
        }

        /** 论坛历史匿名评论/回复提醒，点击后进入本人私有的历史评论管理页。 */
        public static Notice legacyForumComment(long tenantId, PublicId recipientId, PublicId commentId,
                                                Instant at) {
            return legacyForumComment(tenantId, recipientId, commentId, 1, at);
        }

        public static Notice legacyForumComment(long tenantId, PublicId recipientId, PublicId commentId,
                                                int reminderOrdinal, Instant at) {
            return new Notice(tenantId, recipientId, "forum.legacy.comment", commentId, java.util.Map.of(),
                    at, TARGET_LEGACY_FORUM_COMMENT).withReminderOrdinal(reminderOrdinal);
        }

        private Notice withReminderOrdinal(int ordinal) {
            Invariant.check(ordinal >= 1 && ordinal <= 10, ErrorCode.VALIDATION_FAILED,
                    "历史匿名提醒序号必须在 1~10 之间");
            return new Notice(tenantId, recipientId, templateKey, relatedId,
                    java.util.Map.of("_legacyReminderOrdinal", Integer.toString(ordinal)), at, targetType);
        }
    }
}
