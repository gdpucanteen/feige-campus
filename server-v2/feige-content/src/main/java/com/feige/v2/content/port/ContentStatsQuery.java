package com.feige.v2.content.port;

import com.feige.v2.kernel.id.PublicId;

/**
 * 内容五格计数查询（V-14 假闭环修复 2026-11-02）：契约 {@code ContentStats} 的服务端读出口。
 *
 * <p>契约早已声明 {@code Content.stats}（五格 int64），前端整块渲染，服务端却从不下发——
 * 首屏恒 0。事实一直在库里，本端口只做投影，每个格子的口径都锚定它唯一的写入方，
 * 不另造第二套数法：
 *
 * <ul>
 *   <li><b>viewCount</b> ← {@code content_fact} kind=VIEW 且 counted=1
 *       （与 {@code JooqContentFactRepository#tally} 同口径；DENIED_READ 恒 counted=0 不进数）；</li>
 *   <li><b>commentCount</b> ← {@code content_comment} 未软删且 state≠DELETED
 *       （与 {@code JooqCommentThreadQueryAdapter#countOf} 同口径）；</li>
 *   <li><b>reactionCount</b> ← {@code content_reaction} 生效且公开计数档位
 *       （LIKE/THANKS/AGREE/INSIGHTFUL/FUNNY/SAD，与社交侧
 *       {@code ReactionApplicationService#totalCountOf} 的 publicCountable 口径一致；
 *       FAVORITE/REPOST/REPORT 是私人或非表态动作，不进"多少人点赞"）；</li>
 *   <li><b>repostCount</b> ← {@code content} 表 repost_of 指向本帖的 PUBLISHED 行
 *       （转发写侧是 {@code ContentApplicationService#repost}——UI 的转发走
 *       POST /contents/{id}/repost 落一条转发帖，不走 content_reaction REPOST 行，
 *       所以转发数的事实源是 content 表而不是 reaction 表）；</li>
 *   <li><b>favoriteCount</b> ← {@code content_reaction} kind=FAVORITE 生效行（收藏夹计数同源）。</li>
 * </ul>
 *
 * <p>本端口是<b>详情出口</b>的投影：一次装配一次点查。列表出口刻意不接（见
 * {@code V2ContentController} 类注释的登记）——content_fact 是全库增长最快的事实表，
 * 列表是系统最热读路径，逐页五格聚合的成本边界必须在立卡时对账，不得顺手加。
 */
public interface ContentStatsQuery {

    /** 单条内容的五格计数；任何格子无事实时为 0，恒非负。 */
    Stats statsOf(long tenantId, PublicId contentId);

    /**
     * 契约 {@code ContentStats} 的领域侧形状（字段名与契约逐字对齐）。
     *
     * <p>UV 维度（2026-11-06）：{@code viewerCount} = 独立浏览用户数（一个人反复看算一个，
     * 事实源 content_view_user）；{@code newViewerCount} = UTC 当日首次浏览该内容的用户数。
     * 两者与 {@code viewCount}（PV，每秒粒度幂等）并存——PV 管热度、UV 管"几个人看过"。
     */
    record Stats(long viewCount, long commentCount, long reactionCount, long actualReactionCount,
                 long repostCount, long favoriteCount,
                 long viewerCount, long newViewerCount) {

        public Stats(long viewCount, long commentCount, long reactionCount, long repostCount, long favoriteCount,
                     long viewerCount, long newViewerCount) {
            this(viewCount, commentCount, reactionCount, reactionCount, repostCount, favoriteCount,
                    viewerCount, newViewerCount);
        }

        /** 历史口径便捷构造（无 UV 维度）：既有调用方逐步迁移。 */
        public Stats(long viewCount, long commentCount, long reactionCount, long repostCount, long favoriteCount) {
            this(viewCount, commentCount, reactionCount, reactionCount, repostCount, favoriteCount, 0L, 0L);
        }
    }
}
