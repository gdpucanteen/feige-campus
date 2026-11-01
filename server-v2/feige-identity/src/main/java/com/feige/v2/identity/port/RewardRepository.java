package com.feige.v2.identity.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.identity.domain.GrowthReward;
import com.feige.v2.identity.domain.RewardRedemption;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 积分兑换仓储端口（V135，{@code growth_reward} + {@code reward_redemption}）。
 *
 * <p><b>为什么限购与库存都躲在行锁后面</b>：一个人双击兑换、两个人抢最后一件，
 * 应用层"先数历史再判断"都会放行两次。{@link #lockForRedeem} 先把同一奖励的并发兑换串起来，
 * 之后 {@link #countQuotaUsed} 与 {@link #claimStock} 的读数才与写入同序；
 * 而客户端重放另有一条唯一键（{@code uk_redemption_idem}）兜底。
 *
 * <p>扣分、库存自增、兑换行三者必须同事务：任一步失败整体回滚，不写补偿代码。
 */
public interface RewardRepository {

    /** 按校内奖励码取目录行（跨校按"不存在"处理）。 */
    Optional<GrowthReward> findByCode(long tenantId, String code);

    Optional<GrowthReward> findById(long tenantId, PublicId id);

    /**
     * 用户侧目录：只出 {@code state=ACTIVE} 且此刻落在可售窗口内的行，按创建顺序（id 升序）。
     * 目录是校内小集合（上限 {@code MAX_CATALOG}），一次拉全、不翻页。
     */
    List<GrowthReward> listOpenFor(long tenantId, Instant now, int limit);

    /** 管理端目录：含下架行，可按状态收窄，一次拉全（≤ {@code MAX_CATALOG}），新行在前（id 倒序）。 */
    CursorPage<GrowthReward> pageCatalog(long tenantId, String state, PublicId cursor, int limit);

    /** 落目录行；撞 {@code uk_reward_code}（同校同码已存在）返回 false。 */
    boolean insertReward(GrowthReward reward);

    /** 按版本 CAS 改写目录（改价/改库存/上下架）。 */
    boolean updateReward(GrowthReward reward, long expectedVersion);

    /**
     * 兑换前锁住目录行（{@code SELECT ... FOR UPDATE}）：把同一奖励的并发兑换串起来。
     * 返回 false = 该行不存在（不属于本租户）。
     */
    boolean lockForRedeem(long tenantId, PublicId rewardId);

    /** 某人在某奖励上已占用的额度（未撤销的兑换行数）；必须在 {@link #lockForRedeem} 之后调用。 */
    int countQuotaUsed(long tenantId, PublicId accountId, PublicId rewardId);

    /**
     * 原子占一件：{@code UPDATE growth_reward SET stock_used = stock_used + 1
     * WHERE id=? AND tenant_id=? AND state='ACTIVE' AND (stock_total IS NULL OR stock_used < stock_total)
     *   AND (starts_at IS NULL OR starts_at <= ?) AND (expires_at IS NULL OR expires_at > ?)}。
     * 返回 true = 本次占掉一件。
     */
    boolean claimStock(PublicId rewardId, long tenantId, Instant now);

    /** 撤销兑换时还库存（下限 0）；只碰本租户行。 */
    boolean releaseStock(PublicId rewardId, long tenantId, Instant now);

    /** 落兑换行；撞 {@code uk_redemption_idem}（客户端重放）或 {@code uk_redemption_claim}（码碰撞）返回 false。 */
    boolean insertRedemption(RewardRedemption redemption);

    /** 按版本 CAS 推进兑换状态（核销 REDEEMED→FULFILLED、撤销 REDEEMED→CANCELLED）；false = 并发已改。 */
    boolean updateRedemption(RewardRedemption redemption, long expectedVersion);

    Optional<RewardRedemption> findRedemptionByIdem(long tenantId, PublicId accountId, String idemKey);

    Optional<RewardRedemption> findRedemptionById(long tenantId, PublicId id);

    /** 按核销码查（管理端扫码核销入口）。 */
    Optional<RewardRedemption> findRedemptionByClaimCode(long tenantId, String claimCode);

    /** 兑换记录游标分页：本人视图传 accountId，管理端视图传 null 看全校。 */
    CursorPage<RewardRedemption> pageRedemptions(long tenantId, PublicId accountId, String state,
                                                 PublicId cursor, int limit);

    /**
     * 本人对各奖励已占用的额度（一次分组计数，未撤销行）：目录页据此显示"已兑 N/限 M 次"。
     * 这是展示读数，限购裁决仍走 {@link #lockForRedeem} + {@link #countQuotaUsed}。
     */
    java.util.Map<PublicId, Integer> quotaUsedBy(long tenantId, PublicId accountId);

    /** 管理端目录上限：一所学校的奖励数量以十位数计，一次拉全、不翻页。 */
    int MAX_CATALOG = 100;
}
