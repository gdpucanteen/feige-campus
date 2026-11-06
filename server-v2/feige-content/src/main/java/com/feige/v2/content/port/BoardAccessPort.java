package com.feige.v2.content.port;

import com.feige.v2.kernel.id.PublicId;

/**
 * 板块可达性查询端口（论坛审查 P2-12）：发布/转发侧对 boardId 的存在性+租户+active 校验。
 *
 * <p>此前 boardId 全链零校验（任意 UUIDv7 可落库成"幽灵板块流"）。端口缺席（测试台架/
 * 降级形态）时按可选能力口径放行并登记在案——与 TopicQueryPort 缺席时发布不校验话题
 * 同一惯例（{@code ContentTopicReferencesTest.missingPortKeepsLegacyBehavior}）；生产装配
 * 必须接线（V2ContentConfiguration），装配即强制。
 */
public interface BoardAccessPort {

    /** @return true = boardId 在该租户下存在且 active。 */
    boolean activeBoardExists(long tenantId, PublicId boardId);
}
