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

    enum Admission { ALLOWED, ALREADY_WANTED, COOLDOWN, DAILY_LIMIT }

    /**
     * 在同一数据库事务内原子预留一次想要额度。实现对 (tenant,user,UTC日) 计数行加锁，
     * 已想要直接幂等返回；冷却与日额度都在锁内判定。调用方随后插入 want，失败由事务回滚预留。
     */
    Admission reserveWant(long tenantId, PublicId listingId, PublicId userId, Instant at,
                          boolean unlimited, Integer dailyLimit, int cooldownSeconds);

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

    /**
     * 某商品当前所有"想要"者的账号 ID（2026-11-07：降价通知扇出口）。
     *
     * <p>只用于事件扇出（尽力而为通知），不返回行数限制之外的语义；调用方负责排除卖家本人
     * （卖家不会想要自己的商品，但防御性排除一次更稳）。结果按 id 升序，便于通知可重放。
     */
    java.util.List<PublicId> wantUserIds(long tenantId, PublicId listingId);
}
