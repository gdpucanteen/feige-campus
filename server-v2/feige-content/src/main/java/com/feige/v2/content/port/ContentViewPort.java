package com.feige.v2.content.port;

import java.time.Instant;

import com.feige.v2.kernel.id.PublicId;

/**
 * 内容独立浏览用户端口（UV/新用户维度，2026-11-06）。
 *
 * <p>事实表 {@code content_view_user} 一人一行：{@link #record} 首次插入成功 = 新浏览用户
 * （返回 true），重复浏览被主键挡住 = 老用户（false）。总浏览量（PV）仍由 content_fact VIEW
 * 维护、口径不变；本端口只承载"几个人看过"与"当日新增观看用户"两个新维度。
 *
 * <p>口径：匿名读者不记（与 VIEW 事实同口径——没有稳定标识，不污染"谁看过"）；租户谓词
 * 进 SQL；读取恒以 {@code content_id} 前缀点查（PK 前缀，成本与五格计数同量级）。
 */
public interface ContentViewPort {

    /**
     * 记一次浏览。
     *
     * @return true = 该用户首次浏览该内容（新浏览用户）；false = 已看过（重复浏览）
     */
    boolean record(long tenantId, PublicId contentId, PublicId accountId, Instant now);

    /** 该内容的独立浏览用户数（UV）。 */
    long countViewers(PublicId contentId);

    /** UTC 当日窗口（{@code since} 起）内首次浏览该内容的用户数（当日新增观看用户）。 */
    long countNewViewersSince(PublicId contentId, Instant since);
}
