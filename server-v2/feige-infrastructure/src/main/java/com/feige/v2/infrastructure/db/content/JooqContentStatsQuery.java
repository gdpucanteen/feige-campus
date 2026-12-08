package com.feige.v2.infrastructure.db.content;

import java.util.Objects;

import com.feige.v2.content.port.ContentStatsQuery;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Record;

import static org.jooq.impl.DSL.field;

/**
 * {@link ContentStatsQuery} 的 jOOQ 实现（V-14）：五格计数一条 SQL 一次取回（5 个标量子查询）。
 *
 * <p>四个子查询全部落在索引列上：{@code content_fact} 走 {@code idx_content_fact_content_kind
 * (content_id, kind)}（V51）、{@code content_comment} / {@code content_reaction} 走各自的
 * content_id / (target_type, target_id, kind) 索引。唯一例外是<b>转发数</b>：
 * {@code content.repost_of} 没有索引（db/migration 本轮禁改，加索引须另立迁移），该子查询
 * 按 state 过滤后在表内过滤 repost_of——单帖详情出口每次装配一次，现网数据量下可接受；
 * 若内容表增长到不可接受，须先补 {@code (repost_of, state)} 索引再谈更宽的出口（如列表），
 * 成本边界在此如实登记，不做隐式扩散。
 *
 * <p>口径锚点见端口注释；本类不定义任何新口径，只把四张表的既有判读合成一行。
 */
public final class JooqContentStatsQuery implements ContentStatsQuery {

    private final DSLContext dsl;

    public JooqContentStatsQuery(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Stats statsOf(long tenantId, PublicId contentId) {
        Objects.requireNonNull(contentId, "contentId");
        byte[] id = UuidBytes.toBytes(contentId.uuid());
        Record row = dsl.select(
                        // viewCount：只数真实浏览（counted=1）；DENIED_READ 恒 counted=0，天然排除
                        field("(select count(*) from content_fact f where f.content_id = {0} "
                                + "and f.kind = 'VIEW' and f.counted = 1)", Long.class, id),
                        // commentCount：未软删且 state≠DELETED（与详情评论线程 countOf 同口径）
                        field("(select count(*) from content_comment c where c.content_id = {0} "
                                + "and c.deleted_at is null and c.state <> 'DELETED')", Long.class, id),
                        // reactionCount：生效 + 公开计数档位（FAVORITE/REPOST/REPORT 不进"点赞数"）
                        field("(select count(*) from content_reaction r where r.target_id = {0} "
                                + "and r.target_type = 'CONTENT' and r.revoked_at is null "
                                + "and r.kind in ('LIKE','THANKS','AGREE','INSIGHTFUL','FUNNY','SAD'))",
                                Long.class, id),
                        field("(select coalesce(max(a.adjustment), 0) from reaction_display_adjustment a "
                                + "where a.tenant_id = {0} and a.target_type = 'CONTENT' and a.target_id = {1})",
                                Long.class, tenantId, id),
                        // repostCount：转发帖事实源是 content.repost_of（UI 转发不走 reaction 表）
                        field("(select count(*) from content p where p.repost_of = {0} "
                                + "and p.state = 'PUBLISHED' and p.deleted_at is null)", Long.class, id),
                        // favoriteCount：生效收藏事实
                        field("(select count(*) from content_reaction r where r.target_id = {0} "
                                + "and r.target_type = 'CONTENT' and r.revoked_at is null "
                                + "and r.kind = 'FAVORITE')", Long.class, id),
                        // viewerCount（UV 2026-11-06）：独立浏览用户，一人一行（content_view_user PK）
                        field("(select count(*) from content_view_user v where v.content_id = {0})",
                                Long.class, id),
                        // newViewerCount：UTC 当日首次浏览的用户数（first_view_at 当日窗口）
                        field("(select count(*) from content_view_user v where v.content_id = {0} "
                                + "and v.first_view_at >= DATE(UTC_TIMESTAMP()))", Long.class, id))
                .fetchOne();
        if (row == null) {
            return new Stats(0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L);
        }
        long actual = row.get(2, Long.class);
        long display;
        try { display = Math.max(0, Math.addExact(actual, row.get(3, Long.class))); }
        catch (ArithmeticException ex) { throw new IllegalStateException("display reaction count overflow", ex); }
        return new Stats(row.get(0, Long.class), row.get(1, Long.class), display, actual,
                row.get(4, Long.class), row.get(5, Long.class), row.get(6, Long.class), row.get(7, Long.class));
    }
}
