package com.feige.v2.infrastructure.db.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import com.feige.v2.content.domain.ContentStatus;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link JooqContentReviewSlaProbe} 的语句形状与取值断言。
 *
 * <p>这三格读数同时也是管理端概况卡片"已超时"的口径（{@code ContentReviewSlaSql}）；
 * {@code JooqAdminReadGatewayTest} 用同一张清单再钉一遍那个调用点，两处抄本一旦分叉，
 * 先红的是尺子。
 */
class JooqContentReviewSlaProbeTest {

    private static final Instant T0 = Instant.parse("2026-10-11T06:00:00Z");

    private RecordingDatabase db;
    private JooqContentReviewSlaProbe probe;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        probe = new JooqContentReviewSlaProbe(db.dsl(), () -> T0);
    }

    @Test
    @DisplayName("超时计数：状态为 UNDER_REVIEW、到期时刻非空、且该时刻已过（三个绑定期都要在）")
    void countsOnlyExpiredReviews() {
        db.enqueueRows(new Field<?>[] {field(name("cnt"), Long.class)}, new Object[] {3L});

        assertThat(probe.overdueReviewCount()).isEqualTo(3L);

        String where = db.wherePart();
        assertThat(where).contains("`state` =");
        assertThat(where).contains("`review_due_at` is not null");
        assertThat(where).contains("`review_due_at` <");
        // 值向枚举本身要：给 ContentStatus 改名后这里必须跟着红，而不是继续拼一个死字符串
        assertThat(db.lastBindings())
                .containsExactly(ContentStatus.UNDER_REVIEW.name(), LocalDateTime.ofInstant(T0, ZoneOffset.UTC));
    }

    /**
     * Gauge 是整表口径，与管理端卡片（按租户收窄）刻意不同。
     *
     * <p>这条 {@code doesNotContain} 不是空转：同一个 where 片段在上一条断言里已经要求出现
     * 三个条件，所以下面这句读的是"这一整条语句确实渲染出来了、里面没有租户列"，
     * 而不是"SQL 是空串所以什么都不包含"。
     */
    @Test
    @DisplayName("探针不加租户谓词：监控是平台全局视角（租户维度走 SQL 对账，不进 label）")
    void probeAggregatesAcrossTenants() {
        db.enqueueRows(new Field<?>[] {field(name("cnt"), Long.class)}, new Object[] {1L});

        probe.overdueReviewCount();

        String sql = db.lastSql().toLowerCase();
        assertThat(sql).contains("from `content`");
        assertThat(sql).contains("`review_due_at`");
        assertThat(sql).doesNotContain("tenant_id");
    }

    @Test
    @DisplayName("没有超时行时报 0，不是 null、也不是异常")
    void zeroWhenNothingOverdue() {
        db.enqueueRows(new Field<?>[] {field(name("cnt"), Long.class)});

        assertThat(probe.overdueReviewCount()).isZero();
    }

    @Test
    @DisplayName("到期时刻列名写错不会在假 DSL 里暴露，因此口径常量的名字本身也要钉住")
    void reviewDueColumnIsTheV69ColumnName() {
        db.dsl().selectCount().from(table(name("content"))).where(ContentReviewSlaSql.overdue(T0)).fetchOne();

        assertThat(db.wherePart()).contains("`review_due_at`");
        assertThat(db.wherePart()).doesNotContain("`submitted_at`");
        assertThat(ContentReviewSlaSql.REVIEW_DUE_AT.getName()).isEqualTo("review_due_at");
    }
}
