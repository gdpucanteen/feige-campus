package com.feige.v2.social.port;

import java.util.List;
import java.util.Map;
import java.util.Collections;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * 会话 ↔ 二手商品绑定端口（执行文档 §1.4：商品会话绑定商品 ID，后台可按商品反查会话）。
 *
 * <p>二手闲置复用消息设施；普通私信与每件商品的咨询分别建会话。当前商品范围由
 * {@code conversation.listing_id} 固定，历史绑定表只作追溯，不能把旧混合消息归类为商品消息。
 * 判定（商品可见、双方认证）在交付层用交易域服务完成后才调用本端口。
 */
public interface ConversationListingLinkPort {

    /** 绑定会话与商品；会话不存在或不属于该租户返回 false。 */
    boolean bind(long tenantId, PublicId conversationId, PublicId listingId);

    /** Serializes product conversation creation with order creation on the same listing row. */
    default void lockListingScope(long tenantId, PublicId listingId) { }

    /** Resolve the immutable seller identity within the current school and listing. */
    default boolean isListingSeller(long tenantId, PublicId listingId, PublicId actorId) {
        throw com.feige.v2.kernel.error.ErrorCode.CAPABILITY_NOT_CONFIGURED.of("商品卖家身份查询未配置");
    }

    /** Links orders already placed by these participants when a product conversation is opened. */
    default void bindMatchingOrders(long tenantId, PublicId conversationId) { }

    /** Returns the immutable order-to-conversation association for audited order reads. */
    default java.util.Optional<PublicId> conversationIdForOrder(long tenantId, PublicId orderId) {
        return java.util.Optional.empty();
    }

    /** Checks the immutable order/conversation link under the trusted tenant. */
    default boolean isOrderConversation(long tenantId, PublicId orderId, PublicId conversationId) {
        return conversationIdForOrder(tenantId, orderId).filter(conversationId::equals).isPresent();
    }

    /** Permanently attributes one newly persisted message to its order in the same transaction. */
    default void bindMessageToOrder(long tenantId, PublicId orderId, PublicId conversationId,
                                   PublicId messageId) {
        throw new UnsupportedOperationException("order-scoped message attribution is not configured");
    }

    /** Existing attribution used to make idempotent replays reject scope changes. */
    default java.util.Optional<PublicId> orderIdForMessage(long tenantId, PublicId messageId) {
        return java.util.Optional.empty();
    }

    /** True when this product conversation is linked to more than one order. */
    boolean hasMultipleOrdersForConversation(long tenantId, PublicId conversationId);

    /** 批量读取会话的商品绑定：缺失的会话不出现在结果里。 */
    Map<PublicId, PublicId> listingIds(long tenantId, List<PublicId> conversationIds);

    /** 会话 → 全部历史绑定商品（V48 append-only，按绑定时间升序）；发送闸门只消费现行绑定，历史列表供审计与展示。 */
    default Map<PublicId, List<PublicId>> listingIdsForConversations(long tenantId, List<PublicId> conversationIds) {
        Map<PublicId, PublicId> primary = listingIds(tenantId, conversationIds);
        Map<PublicId, List<PublicId>> result = new java.util.HashMap<>();
        primary.forEach((conversationId, listingId) -> result.put(conversationId, List.of(listingId)));
        return Map.copyOf(result);
    }

    /** 按商品反查当前明确归属的会话；旧历史绑定不能作为消息归属证据。 */
    default List<PublicId> conversationIdsForListing(long tenantId, PublicId listingId) {
        return Collections.emptyList();
    }

    /** 有界反查；生产实现必须在 SQL 中限制，档案读不得先拉全量再截断。 */
    default List<PublicId> conversationIdsForListing(long tenantId, PublicId listingId, int limit) {
        return conversationIdsForListing(tenantId, listingId).stream().limit(limit).toList();
    }

    static Map<PublicId, PublicId> copy(Map<PublicId, PublicId> raw) {
        Objects.requireNonNull(raw, "raw");
        return Map.copyOf(raw);
    }
}
