package com.feige.v2.commerce.port;

import java.time.Instant;

import com.feige.v2.kernel.id.PublicId;

/**
 * 二手商品独立浏览用户端口（UV/新用户维度，V149，2026-11-06）。
 *
 * <p>与内容域 {@code ContentViewPort} 同构对称：事实表一人一行，
 * {@link #record} 首次插入成功 = 新浏览用户；重复浏览被主键挡住 = 老用户。
 * 总浏览量（PV）仍由 {@code secondhand_listing.view_count} 列维护、口径不变。
 *
 * <p>口径：匿名访客不记（调用方裁决）；租户谓词进 SQL；失败由调用方兜底
 * （浏览数是展示性维度，不阻断详情读取）。
 */
public interface ListingViewPort {

    /**
     * 记一次浏览。
     *
     * @return true = 该用户首次浏览该商品（新浏览用户）；false = 已看过
     */
    boolean record(long tenantId, PublicId listingId, PublicId accountId, Instant now);

    /** 该商品的独立浏览用户数（UV）。 */
    long countViewers(PublicId listingId);

    /** UTC 当日窗口（{@code since} 起）内首次浏览该商品的用户数。 */
    long countNewViewersSince(PublicId listingId, Instant since);
}
