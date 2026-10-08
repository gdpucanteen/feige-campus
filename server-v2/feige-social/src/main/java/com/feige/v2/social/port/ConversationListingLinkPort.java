package com.feige.v2.social.port;

import java.util.List;
import java.util.Map;
import java.util.Collections;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * 会话 ↔ 二手商品绑定端口（执行文档 §1.4：商品会话绑定商品 ID，后台可按商品反查会话）。
 *
 * <p>二手闲置复用论坛 IM，不建平行消息体系；绑定是会话上的一个<b>展示与追溯口径</b>——
 * 不改变会话的参与者模型（一对参与者在库内仍只有一个会话，重复从同一商品进入会复用既有会话
 * 并把绑定更新为最新商品）。绑定的写入只发生在"从商品详情发起咨询"这一条路径上，
 * 判定（商品可见、双方认证）在交付层用交易域服务完成后才调用本端口。
 */
public interface ConversationListingLinkPort {

    /** 绑定会话与商品；会话不存在或不属于该租户返回 false。 */
    boolean bind(long tenantId, PublicId conversationId, PublicId listingId);

    /** 批量读取会话的商品绑定：缺失的会话不出现在结果里。 */
    Map<PublicId, PublicId> listingIds(long tenantId, List<PublicId> conversationIds);

    /** 会话 → 全部历史绑定商品（V48 append-only，按绑定时间升序）；发送闸门只消费现行绑定，历史列表供审计与展示。 */
    default Map<PublicId, List<PublicId>> listingIdsForConversations(long tenantId, List<PublicId> conversationIds) {
        Map<PublicId, PublicId> primary = listingIds(tenantId, conversationIds);
        Map<PublicId, List<PublicId>> result = new java.util.HashMap<>();
        primary.forEach((conversationId, listingId) -> result.put(conversationId, List.of(listingId)));
        return Map.copyOf(result);
    }

    /** 按商品反查绑定的会话（二手订单事件定位 IM 会话用）。 */
    default List<PublicId> conversationIdsForListing(long tenantId, PublicId listingId) {
        return Collections.emptyList();
    }

    static Map<PublicId, PublicId> copy(Map<PublicId, PublicId> raw) {
        Objects.requireNonNull(raw, "raw");
        return Map.copyOf(raw);
    }
}
