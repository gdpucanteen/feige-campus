package com.feige.v2.infrastructure.db.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.content.port.ContentStatsQuery;
import com.feige.v2.kernel.id.PublicId;

/**
 * {@link JooqContentStatsQuery} 的 SQL 断言（V-14）：五格一条 SQL 一次取回，
 * 每个格子的谓词与它的口径锚点逐字对齐——
 * <ul>
 *   <li>viewCount 只数 counted=1（DENIED_READ 天然排除）；</li>
 *   <li>commentCount 排除软删与 DELETED；</li>
 *   <li>reactionCount 只取生效的公开计数档位（FAVORITE/REPOST/REPORT 不进）；</li>
 *   <li>repostCount 走 content.repost_of 且只数 PUBLISHED（转发事实源是 content 表）；</li>
 *   <li>favoriteCount 是生效 FAVORITE。</li>
 * </ul>
 * 与 {@link JooqContentFactRepositoryTest} 同一边界：这里验证语句形状与绑定值，
 * 真 MySQL 的聚合数字由 Docker 集成测试负责。
 */
class JooqContentStatsQueryTest {

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqContentStatsQuery query = new JooqContentStatsQuery(db.dsl());

    private static String normalised(String sql) {
        return sql.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }

    @Test
    @DisplayName("七格一条 SQL：五表七个标量子查询（V148 增 UV 两格），content_id 绑定七次")
    void oneStatementFiveSubqueries() {
        Field<Long> views = DSL.field(DSL.name("views"), Long.class);
        Field<Long> comments = DSL.field(DSL.name("comments"), Long.class);
        Field<Long> reactions = DSL.field(DSL.name("reactions"), Long.class);
        Field<Long> adjustment = DSL.field(DSL.name("adjustment"), Long.class);
        Field<Long> reposts = DSL.field(DSL.name("reposts"), Long.class);
        Field<Long> favorites = DSL.field(DSL.name("favorites"), Long.class);
        Field<Long> viewers = DSL.field(DSL.name("viewers"), Long.class);
        Field<Long> newViewers = DSL.field(DSL.name("new_viewers"), Long.class);
        db.enqueueRows(new Field<?>[] {views, comments, reactions, adjustment, reposts, favorites, viewers, newViewers},
                new Object[] {12L, 34L, 56L, 4L, 2L, 8L, 9L, 3L});

        PublicId contentId = PublicId.random();
        ContentStatsQuery.Stats stats = query.statsOf(91L, contentId);

        assertThat(stats.viewCount()).isEqualTo(12L);
        assertThat(stats.commentCount()).isEqualTo(34L);
        assertThat(stats.reactionCount()).isEqualTo(60L);
        assertThat(stats.actualReactionCount()).isEqualTo(56L);
        assertThat(stats.repostCount()).isEqualTo(2L);
        assertThat(stats.favoriteCount()).isEqualTo(8L);
        assertThat(stats.viewerCount()).as("V148 UV 维度").isEqualTo(9L);
        assertThat(stats.newViewerCount()).as("V148 当日 UV 维度").isEqualTo(3L);

        assertThat(db.statementCount()).isEqualTo(1);
        String sql = normalised(db.lastSql());
        assertThat(sql).startsWith("select");
        assertThat(sql).contains("from content_fact");
        assertThat(sql).contains("from content_comment");
        assertThat(countOccurrences(sql, "content_reaction")).isEqualTo(2);
        assertThat(countOccurrences(sql, "from content ")).isEqualTo(1);
        assertThat(sql).contains("from content_view_user");
        // 内容 ID 以字节形式绑进全部七个子查询
        Object[] bindings = db.lastBindings();
        byte[] id = com.feige.v2.infrastructure.db.UuidBytes.toBytes(contentId.uuid());
        int bound = 0;
        for (Object binding : bindings) {
            if (binding instanceof byte[] bytes && java.util.Arrays.equals(bytes, id)) {
                bound++;
            }
        }
        assertThat(bound).isEqualTo(8);
    }

    @Test
    @DisplayName("口径谓词逐字对齐：counted=1 / 未删评论 / 生效公开档位 / PUBLISHED 转发 / 生效收藏")
    void predicatesMatchTheirOwners() {
        Field<Long> v1 = DSL.field(DSL.name("v1"), Long.class);
        Field<Long> v2 = DSL.field(DSL.name("v2"), Long.class);
        Field<Long> v3 = DSL.field(DSL.name("v3"), Long.class);
        Field<Long> v4 = DSL.field(DSL.name("v4"), Long.class);
        Field<Long> v5 = DSL.field(DSL.name("v5"), Long.class);
        Field<Long> v6 = DSL.field(DSL.name("v6"), Long.class);
        Field<Long> v7 = DSL.field(DSL.name("v7"), Long.class);
        Field<Long> v8 = DSL.field(DSL.name("v8"), Long.class);
        db.enqueueRows(new Field<?>[] {v1, v2, v3, v4, v5, v6, v7, v8},
                new Object[] {0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L});

        query.statsOf(91L, PublicId.random());

        String sql = normalised(db.lastSql());
        // view：与 JooqContentFactRepository.tally 同口径，只数真实浏览
        assertThat(sql).contains("from content_fact f where f.content_id = ? and f.kind = 'view' and f.counted = 1");
        // comment：与 JooqCommentThreadQueryAdapter.countOf 同口径
        assertThat(sql).contains("from content_comment c where c.content_id = ? "
                + "and c.deleted_at is null and c.state <> 'deleted'");
        // reaction：生效 + 公开计数档位；FAVORITE/REPOST/REPORT 都不在清单里
        assertThat(sql).contains("from content_reaction r where r.target_id = ? and r.target_type = 'content' "
                + "and r.revoked_at is null and r.kind in ('like','thanks','agree','insightful','funny','sad')");
        // repost：转发事实源是 content.repost_of，且只数可见转发
        assertThat(sql).contains("from content p where p.repost_of = ? "
                + "and p.state = 'published' and p.deleted_at is null");
        // favorite：生效收藏事实
        assertThat(sql).contains("from content_reaction r where r.target_id = ? and r.target_type = 'content' "
                + "and r.revoked_at is null and r.kind = 'favorite'");
        // viewerCount（UV 2026-11-06）：一人一行
        assertThat(sql).contains("from content_view_user v where v.content_id = ?");
        // newViewerCount：UTC 当日首次浏览
        assertThat(sql).contains("from content_view_user v where v.content_id = ? "
                + "and v.first_view_at >= date(utc_timestamp())");
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int index = 0;
        while ((index = haystack.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }
}
