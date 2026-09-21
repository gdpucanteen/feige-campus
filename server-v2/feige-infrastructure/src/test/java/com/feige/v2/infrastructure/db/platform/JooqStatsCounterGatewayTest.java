package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.StatsCounterGateway.CounterRow;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqStatsCounterGateway} 的语句形状断言：increment/recompute 都是单条原子 upsert
 * （没有先 SELECT 再 UPDATE 的读改写路径）、扫描带租户收窄。
 */
class JooqStatsCounterGatewayTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<String> SUBJECT_TYPE = field(name("subject_type"), String.class);
    private static final Field<byte[]> SUBJECT_ID = field(name("subject_id"), byte[].class);
    private static final Field<String> METRIC = field(name("metric"), String.class);
    private static final Field<Long> VALUE = field(name("value"), Long.class);
    private static final Field<java.time.LocalDateTime> UPDATED_AT =
            field(name("updated_at"), java.time.LocalDateTime.class);

    private RecordingDatabase db;
    private JooqStatsCounterGateway gateway;
    private PublicId subjectId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        gateway = new JooqStatsCounterGateway(db.dsl(), Clock.fixed(T0, ZoneOffset.UTC));
        subjectId = PublicId.random();
    }

    @Test
    @DisplayName("increment：单条 INSERT .. ON DUPLICATE KEY UPDATE stats_counter.value = stats_counter.value + delta，无读改写")
    void incrementIsAtomicUpsert() {
        gateway.increment(7L, "CONTENT", subjectId, "likes", 3L);

        assertThat(db.executed()).hasSize(1);
        String sql = db.last().normalised();
        assertThat(sql).startsWith("insert into").contains("on duplicate key update");
        // 冲突分支里的当前行引用必须带表名：jOOQ 渲染出 `as excluded` 行别名后，不限定的
        // `value` 在 MySQL 8 上是歧义列（ERROR 1052），且空表首条 insert 也会报——见 §36 台账。
        assertThat(sql).contains("`stats_counter`.`value` + ?");
        // 建行分支只能绑定值：VALUES 列表里引用目标表的列在语义上就是错的（无行可加）。
        assertThat(valuesPart(sql)).doesNotContain("`value`");
    }

    @Test
    @DisplayName("recompute：绝对值覆盖（幂等），两个分支都是 value = ?，不做任何列运算")
    void recomputeIsAbsoluteUpsert() {
        gateway.recompute(7L, "CONTENT", subjectId, "likes", 42L);

        String sql = db.last().normalised();
        assertThat(sql).contains("on duplicate key update");
        assertThat(db.lastBindings()).contains(42L);
        assertThat(sql).doesNotContain("+");
        assertThat(valuesPart(sql)).doesNotContain("`value`");
    }

    @Test
    @DisplayName("value：缺行 = 0（尚无计数事实）")
    void valueDefaultsToZero() {
        assertThat(gateway.value(7L, "CONTENT", subjectId, "likes")).isZero();
        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`subject_id` = ?")
                .contains("`metric` = ?");
    }

    @Test
    @DisplayName("values：批量 IN 查询按租户 + 指标收窄；缺行补 0")
    void valuesBatch() {
        PublicId other = PublicId.random();
        db.enqueueRows(new Field<?>[] {SUBJECT_ID, VALUE},
                new Object[] {com.feige.v2.infrastructure.db.UuidBytes.toBytes(subjectId.uuid()), 9L});

        Map<PublicId, Long> values = gateway.values(7L, "CONTENT", List.of(subjectId, other), "likes");

        assertThat(values).containsEntry(subjectId, 9L).containsEntry(other, 0L);
        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`subject_id` in");
    }

    @Test
    @DisplayName("scan：按端口入参 tenantId 收窄（跨租户聚合另有 CrossTenantReadGateway）+ 游标键集")
    void scanNarrowedByTenant() {
        db.enqueueRows(new Field<?>[] {TENANT_ID, SUBJECT_TYPE, SUBJECT_ID, METRIC, VALUE, UPDATED_AT},
                new Object[] {7L, "CONTENT",
                        com.feige.v2.infrastructure.db.UuidBytes.toBytes(subjectId.uuid()), "likes", 1L,
                        java.time.LocalDateTime.ofInstant(T0, ZoneOffset.UTC)});

        List<CounterRow> rows = gateway.scan(7L, "CONTENT", null, 10);

        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`subject_type` = ?");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).tenantId()).isEqualTo(7L);
        assertThat(rows.get(0).subjectId()).isEqualTo(subjectId);

        gateway.scan(7L, "CONTENT", subjectId, 10);
        assertThat(db.wherePart()).contains("`subject_id` > ?");
    }

    /** {@code values (...)} 段：建行分支只能绑定值，不能引用目标表列。 */
    private static String valuesPart(String sql) {
        int values = sql.indexOf(" values ");
        int conflict = sql.indexOf(" as excluded");
        return values < 0 ? sql : sql.substring(values, conflict < 0 ? sql.length() : conflict);
    }
}
