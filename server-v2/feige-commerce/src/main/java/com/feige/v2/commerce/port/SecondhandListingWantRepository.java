package com.feige.v2.commerce.port;

import java.time.Instant;

import com.feige.v2.kernel.id.PublicId;

/**
 * 二手商品"想要"仓储端口（{@code secondhand_listing_want}，V65）。
 *
 * <p>"想要"是交易意图事实：{@code (tenant_id, listing_id, user_id)} 唯一——
 * 重复想要撞唯一键幂等返回（{@code false}），取消想要删行（表因此不是 append_only）。
 * wantCount 不落计数列，由 {@link com.feige.v2.commerce.port.SecondhandListingRepository#wantCountsIn}
 * 或 {@link #countWant} 从事实推导，不做读改写。
 */
public interface SecondhandListingWantRepository {

    /**
     * 登记一条"想要"。唯一键冲突（已想要）返回 {@code false}——幂等重放由应用层按
     * "返回当前状态"处理，不产生第二条事实，也不报错。
     */
    boolean insertWant(long tenantId, PublicId listingId, PublicId userId, Instant at);

    /** 取消"想要"：未想要时影响 0 行返回 {@code false}（取消是幂等的，应用层不把 false 当错误）。 */
    boolean deleteWant(long tenantId, PublicId listingId, PublicId userId);

    /** 当前查看者是否已想要。 */
    boolean existsWant(long tenantId, PublicId listingId, PublicId userId);

    /** 商品的想要人数（公开计数，detail/单条路径用；列表路径走批量端口）。 */
    long countWant(long tenantId, PublicId listingId);
}
