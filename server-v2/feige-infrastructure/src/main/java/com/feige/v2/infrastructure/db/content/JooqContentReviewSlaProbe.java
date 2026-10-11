package com.feige.v2.infrastructure.db.content;

import java.util.Objects;

import com.feige.v2.content.port.ContentReviewSlaProbe;
import com.feige.v2.kernel.time.TimeProvider;

import org.jooq.DSLContext;
import org.jooq.Record1;
import org.jooq.Table;

import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

/**
 * {@link ContentReviewSlaProbe} 的 jOOQ 实现：一条整表计数（Gauge 轮询频率 15s 级）。
 *
 * <p>谓词一律向 {@link ContentReviewSlaSql} 要，本类不自己拼条件——这条读数与管理端
 * 概况卡片必须是同一个口径。软删在这里不需要额外过滤：删除走的是
 * {@code ContentStatus.DELETED} 状态迁移，状态谓词已经把它排除在外。
 */
public final class JooqContentReviewSlaProbe implements ContentReviewSlaProbe {

    private static final Table<?> CONTENT = table(name("content"));

    private final DSLContext dsl;
    private final TimeProvider time;

    public JooqContentReviewSlaProbe(DSLContext dsl, TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.time = Objects.requireNonNull(time, "time");
    }

    @Override
    public long overdueReviewCount() {
        Record1<Integer> row = dsl.selectCount()
                .from(CONTENT)
                .where(ContentReviewSlaSql.overdue(time.now()))
                .fetchOne();
        return row == null || row.value1() == null ? 0L : row.value1().longValue();
    }
}
