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
            if (!TARGET_ORDER.equals(targetType) && !TARGET_LISTING.equals(targetType)) {
                throw ErrorCode.VALIDATION_FAILED.of("targetType 只支持 order/listing，收到 " + targetType);
            }
        }

        /** 商品维度便捷构造（无订单的事件，如降价通知想要者）。 */
        public static Notice listing(long tenantId, PublicId recipientId, String templateKey,
                                     PublicId listingId, Map<String, String> params, Instant at) {
            return new Notice(tenantId, recipientId, templateKey, listingId, params, at, TARGET_LISTING);
        }
    }
}
