package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.commerce.domain.trade.SecondhandOffer;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 二手议价仓储（V131）。
 *
 * <p>两条裁决必须在 SQL 上：
 * <ul>
 *   <li>一人一商品同时只有一张有效报价：{@code uk_offer_active} 生成列唯一键；插入撞键返回 false，
 *       由服务层翻译成 409。</li>
 *   <li>接受/拒绝/消费按 {@code version + 期望状态} CAS；只按版本不够——过期的 PENDING 可能被
 *       并发的拒绝与接受各读到一次。</li>
 * </ul>
 */
public interface SecondhandOfferRepository {

    Optional<SecondhandOffer> findById(long tenantId, PublicId offerId);

    Optional<SecondhandOffer> findActive(long tenantId, PublicId listingId, PublicId buyerId);

    Optional<SecondhandOffer> activeExclusive(long tenantId, PublicId listingId, Instant now);

    int activeExclusiveUnits(long tenantId, PublicId buyerId, Instant now);

    boolean cancelledExclusiveAfter(long tenantId, PublicId buyerId, PublicId listingId, Instant cutoff);

    /** 撞 {@code uk_offer_active} 返回 false（并发重复还价）。 */
    boolean insert(SecondhandOffer offer);

    /** CAS：{@code version = expectedVersion AND state = expectedState}。 */
    boolean update(SecondhandOffer offer, long expectedVersion, SecondhandOffer.State expectedState);

    CursorPage<SecondhandOffer> pageForBuyer(long tenantId, PublicId buyerId,
                                             SecondhandOffer.State state, PublicId cursor, int limit);

    CursorPage<SecondhandOffer> pageForSeller(long tenantId, PublicId sellerId,
                                              SecondhandOffer.State state, PublicId cursor, int limit);

    /** 惰性过期：该租户下到期的 PENDING/ACCEPTED 收敛为 EXPIRED。 */
    int expireStale(long tenantId, Instant now);
}
