package com.feige.v2.social.port;

import com.feige.v2.kernel.id.PublicId;

/**
 * 二手商品可见性闸（V65 批次）：收藏夹对 LISTING 目标的读路径唯一事实源。
 *
 * <p>社交上下文只见端口不见交易模块（与 {@link ContentAccessQueryPort} 同一口径）；
 * 实现侧（装配层）直读 {@code secondhand_listing}：同租户 + {@code ON_SALE} + 未软删。
 * 口径与收藏 CONTENT 条目的闸门一致——已下架/已售出/跨校的商品不再出现在收藏夹条目里，
 * 也不允许把收藏事实写到看不见的商品上。
 */
public interface SecondhandListingVisibilityPort {

    /** 商品对当前租户可见（存在、同租户、ON_SALE、未软删）。 */
    boolean visibleInTenant(long tenantId, PublicId listingId);
}
