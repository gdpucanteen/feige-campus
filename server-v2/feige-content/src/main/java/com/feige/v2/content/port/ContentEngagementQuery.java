package com.feige.v2.content.port;

import com.feige.v2.kernel.id.PublicId;

/**
 * 内容热度分查询（论坛审查 2026-10-01 Phase 2）。
 *
 * <p>搜索镜像的 {@code engagement_score} 此前写死为 0，镜像按分数排序名存实亡（恒等于
 * id 倒序）。本端口在镜像 upsert 时点算真实热度：浏览 + 3×生效表态 + 5×在楼回复。
 * 互动增量要等下一次 upsert（编辑/策略重索引）才进分——这是"索引时点算"的如实边界，
 * 不是实时热度；实时热度需要消费侧增量刷新（{@code stats.counterIncremented} 管线），另批登记。
 */
public interface ContentEngagementQuery {

    /** 单条内容的互动热度分；无任何事实时为 0，恒非负。 */
    long scoreOf(PublicId contentId);
}
