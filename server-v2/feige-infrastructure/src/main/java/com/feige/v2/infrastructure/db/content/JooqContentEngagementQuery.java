package com.feige.v2.infrastructure.db.content;

import java.util.Objects;

import com.feige.v2.content.port.ContentEngagementQuery;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Record;

import static org.jooq.impl.DSL.field;

/**
 * 热度分的三计数一次取回（论坛审查 2026-10-01 Phase 2）：浏览 UV（{@code content_fact} VIEW，
 * 按 actor 去重且只算 {@code counted = 1}）+ 生效表态（{@code content_reaction}）+
 * 在楼回复（{@code content_comment} 仅 PUBLISHED）。
 * 三个子查询全部落在索引列（content_id/target_id）上，单行返回；镜像批量重算 2500 行时
 * 即 2500 次点查——成本如实登记在 {@code ContentEngagementQuery} 的边界说明里。
 *
 * <p>浏览必须按人算：同一个人反复刷新会各留一条事实行（幂等键含秒级时间戳），按行计数
 * 等于允许自己刷自己；被策略拒绝的读取留痕 {@code counted = 0}，它不参与任何计数。
 */
public final class JooqContentEngagementQuery implements ContentEngagementQuery {

    private final DSLContext dsl;

    public JooqContentEngagementQuery(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public long scoreOf(PublicId contentId) {
        byte[] id = UuidBytes.toBytes(contentId.uuid());
        Record row = dsl.select(
                        field("(select count(distinct f.actor_id) from content_fact f where f.content_id = {0}"
                                        + " and f.kind = 'VIEW' and f.counted = 1)",
                                Long.class, id),
                        field("(select count(*) from content_reaction r where r.target_id = {0} "
                                        + "and r.target_type = 'CONTENT' and r.revoked_at is null)",
                                Long.class, id),
                        field("(select count(*) from content_comment c where c.content_id = {0} "
                                        + "and c.parent_id is not null and c.state = 'PUBLISHED')",
                                Long.class, id))
                .fetchOne();
        long views = row == null ? 0L : row.get(0, Long.class);
        long reactions = row == null ? 0L : row.get(1, Long.class);
        long replies = row == null ? 0L : row.get(2, Long.class);
        return views + 3 * reactions + 5 * replies;
    }
}
