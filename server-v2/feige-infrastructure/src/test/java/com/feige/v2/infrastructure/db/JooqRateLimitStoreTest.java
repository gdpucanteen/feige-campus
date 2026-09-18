package com.feige.v2.infrastructure.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

import com.feige.v2.infrastructure.ratelimit.RateLimitPolicy;
import com.feige.v2.platform.port.RateLimitDecision;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Result;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.tools.jdbc.MockConnection;
import org.jooq.tools.jdbc.MockDataProvider;
import org.jooq.tools.jdbc.MockResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link JooqRateLimitStore} 的语句形状与 CAS/1062 语义断言（与 db.identity 的 RecordingDatabase 同一套手法：
 * 不接真库，只记录 SQL 与绑定值）。
 *
 * <p>关键点：并发同键的正确性完全押在「UPDATE 带旧 updated_at 谓词、0 行即重读」上，
 * INSERT IGNORE 的伪装语义在这里同样被禁止——1062 只能由 {@link DuplicateKeys} 按真库异常判定。
 */
class JooqRateLimitStoreTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final String HASH = "a".repeat(64);

    private ScriptedDatabase db;
    private JooqRateLimitStore store;

    @BeforeEach
    void setUp() {
        db = new ScriptedDatabase();
        store = new JooqRateLimitStore(db.dsl());
    }

    @Test
    @DisplayName("首取无行：INSERT 一行满列（含 capacity/refill/tokens），裁决放行")
    void firstAcquireInsertsBucketAndAllows() {
        RateLimitPolicy policy = RateLimitPolicy.byScope(RateLimitPolicy.defaults(), "login");

        RateLimitDecision decision = store.tryAcquire("login", HASH, 7L, T0);

        assertThat(decision.allowed()).isTrue();
        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).startsWith("insert into `rate_limit_bucket`");
        assertThat(db.lastBindings()).contains("login", HASH, 7L, policy.capacity());
        // DECIMAL(10,4)：初值是 capacity - cost，按 DOWN 刻度落库
        assertThat(db.lastBindings()).contains(new java.math.BigDecimal("4.0000"));
    }

    @Test
    @DisplayName("并发首取撞 uk_bucket：显式 1062 判定 → 重读 → 改走 CAS 更新，而不是 INSERT IGNORE")
    void duplicateKeyOnInsertRetriesViaCasUpdate() {
        db.enqueueEmptySelect();                                   // 第 1 条：查无此行 → 走 INSERT
        db.enqueueDuplicateKey("uk_bucket");                       // 第 2 条：INSERT 撞唯一键（真库 1062）
        db.enqueueRows(JooqRateLimitStoreTestColumns.ROW,          // 第 3 条：重读命中并发创建者写的行
                JooqRateLimitStoreTestColumns.row(HASH, "4.0000", UTC_T0));
        db.enqueueUpdateCount(1);                                  // 第 4 条：CAS 更新成功

        RateLimitDecision decision = store.tryAcquire("login", HASH, 7L, T0);

        assertThat(decision.allowed()).isTrue();
        assertThat(db.statements()).as("select → insert(1062) → select → update").hasSize(4);
        assertThat(db.statement(1).toLowerCase(Locale.ROOT)).startsWith("insert into");
        String update = db.statement(3).toLowerCase(Locale.ROOT);
        assertThat(update).startsWith("update `rate_limit_bucket` set");
        assertThat(db.whereOf(3)).contains("`id` = ?").contains("`updated_at` = ?");
    }

    @Test
    @DisplayName("窗口滚动：旧行按流逝时间补满再扣，拒绝时给出按补充速率的 Retry-After")
    void refillThenRejectCarriesRetryAfter() {
        // sms 桶：capacity 3，refill 3/60；tokens=0 且 1 分钟没动 → 补满 3，cost 1 → 放行
        db.enqueueRows(JooqRateLimitStoreTestColumns.ROW,
                JooqRateLimitStoreTestColumns.row(HASH, "0.0000", UTC_T0));
        db.enqueueUpdateCount(1);

        RateLimitDecision refilled = store.tryAcquire("sms", HASH, null, T0.plusSeconds(60));
        assertThat(refilled.allowed()).isTrue();

        // 紧接着再取 4 次：第 2、3 次耗尽存量（各行一次 UPDATE），第 4 次拒绝
        for (int i = 0; i < 2; i++) {
            db.enqueueRows(JooqRateLimitStoreTestColumns.ROW,
                    JooqRateLimitStoreTestColumns.row(HASH, new java.math.BigDecimal(3 - i - 1) + ".0000",
                            UTC_T0.plusSeconds(60 + i)));
            db.enqueueUpdateCount(1);
            assertThat(store.tryAcquire("sms", HASH, null, T0.plusSeconds(61)).allowed()).isTrue();
        }
        db.enqueueRows(JooqRateLimitStoreTestColumns.ROW,
                JooqRateLimitStoreTestColumns.row(HASH, "0.0000", UTC_T0.plusSeconds(62)));

        RateLimitDecision rejected = store.tryAcquire("sms", HASH, null, T0.plusSeconds(62));

        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.retryAfterSeconds()).as("3 个令牌/60s：缺 1 个约等 20s").isGreaterThanOrEqualTo(19);
        String update = db.statement(db.statements().size() - 1);
        assertThat(update.toLowerCase(Locale.ROOT))
                .as("令牌数与时刻必须由 UPDATE 落库，不允许只读不写")
                .startsWith("update `rate_limit_bucket` set");
    }

    @Test
    @DisplayName("CAS 竞争：UPDATE 0 行后重读重试一次即收敛")
    void casConflictRetriesThenSucceeds() {
        db.enqueueRows(JooqRateLimitStoreTestColumns.ROW,
                JooqRateLimitStoreTestColumns.row(HASH, "4.0000", UTC_T0));
        db.enqueueUpdateCount(0);                                  // 第一轮被并发写者抢先
        db.enqueueRows(JooqRateLimitStoreTestColumns.ROW,
                JooqRateLimitStoreTestColumns.row(HASH, "3.5000", UTC_T0.plusNanos(1000)));
        db.enqueueUpdateCount(1);

        RateLimitDecision decision = store.tryAcquire("login", HASH, 7L, T0);

        assertThat(decision.allowed()).isTrue();
        assertThat(db.statements()).as("select → update(0) → select → update").hasSize(4);
    }

    @Test
    @DisplayName("连续竞争耗尽：返回拒绝而不是抛异常——同一个桶键被抢正是主体在并发打桶")
    void casExhaustedRejectsInsteadOfThrowing() {
        for (int attempt = 0; attempt < 3; attempt++) {
            db.enqueueRows(JooqRateLimitStoreTestColumns.ROW,
                    JooqRateLimitStoreTestColumns.row(HASH, "4.0000", UTC_T0));
            db.enqueueUpdateCount(0);
        }

        RateLimitDecision decision = store.tryAcquire("login", HASH, 7L, T0);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.retryAfterSeconds()).isEqualTo(1);
    }

    @Test
    @DisplayName("未登记的档位：IllegalArgumentException 响给调用方，装配错误不允许静默放行")
    void unknownScopeFailsLoudly() {
        assertThatThrownBy(() -> store.tryAcquire("no-such-scope", HASH, null, T0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no-such-scope");
        assertThat(db.statements()).as("未触库就应拒绝").isEmpty();
    }

    @Test
    @DisplayName("空/超长 principalHash 与空 scope 一律参数拒绝，不落库")
    void rejectsIllegalKeys() {
        assertThatThrownBy(() -> store.tryAcquire("login", " ", null, T0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.tryAcquire("login", "x".repeat(65), null, T0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.tryAcquire(null, HASH, null, T0))
                .isInstanceOf(NullPointerException.class);
        assertThat(db.statements()).isEmpty();
    }

    @Test
    @DisplayName("存储列名与 V2 DDL 完全一致（列序也对齐），由 bootstrap 的 schema 测试再对 DDL 原文复核")
    void columnNamesDeclared() {
        assertThat(JooqRateLimitStore.COLUMN_NAMES).containsExactly(
                "id", "scope", "principal_hash", "tenant_id",
                "capacity", "refill_per_second", "tokens", "updated_at");
    }

    /** 本包自用的脚本化假连接：单一 FIFO 队列按语句顺序消费预置的行/影响行数/失败。 */
    private static final class ScriptedDatabase {

        private record Executed(String sql, Object[] bindings) {

            String normalised() {
                return sql.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
            }
        }

        private final List<Executed> executed = new ArrayList<>();
        private final Deque<Object> script = new ArrayDeque<>();
        private final DSLContext dsl;

        private ScriptedDatabase() {
            MockDataProvider provider = context -> {
                executed.add(new Executed(context.sql(), context.bindings()));
                Object next = script.poll();
                if (next instanceof RuntimeException failure) {
                    throw failure;
                }
                if (next instanceof MockResult result) {
                    return new MockResult[] {result};
                }
                // 未预置时：SELECT 给空结果集，DML 给"影响 1 行"，"忘了排队"表现为断言失败而不是挂住
                return new MockResult[] {context.sql().trim().regionMatches(true, 0, "select", 0, 6)
                        ? new MockResult(0, emptyResult())
                        : new MockResult(1)};
            };
            this.dsl = DSL.using(new MockConnection(provider), SQLDialect.MYSQL);
        }

        DSLContext dsl() {
            return dsl;
        }

        /** 预置一次"查无此行"（默认行为也是它，显式排队用于对齐后续语句的顺序）。 */
        void enqueueEmptySelect() {
            script.add(new MockResult(0, emptyResult()));
        }

        void enqueueRows(Field<?>[] fields, Object[]... tuples) {
            Result<Record> result = dsl.newResult(fields);
            for (Object[] tuple : tuples) {
                Record record = dsl.newRecord(fields);
                for (int index = 0; index < fields.length; index++) {
                    @SuppressWarnings({"unchecked", "rawtypes"})
                    Field field = fields[index];
                    record.set(field, tuple[index]);
                }
                result.add(record);
            }
            script.add(new MockResult(tuples.length, result));
        }

        void enqueueUpdateCount(int rows) {
            script.add(new MockResult(rows));
        }

        void enqueueDuplicateKey(String indexName) {
            script.add(new org.jooq.exception.DataAccessException("DML failed",
                    new java.sql.SQLIntegrityConstraintViolationException(
                            "Duplicate entry for key '" + indexName + "'", "23000", 1062)));
        }

        List<String> statements() {
            return executed.stream().map(Executed::sql).toList();
        }

        String statement(int index) {
            return executed.get(index).sql();
        }

        String lastSql() {
            return executed.get(executed.size() - 1).sql();
        }

        Object[] lastBindings() {
            Object[] raw = executed.get(executed.size() - 1).bindings();
            Object[] copy = Arrays.copyOf(raw, raw.length);
            for (int i = 0; i < copy.length; i++) {
                if (copy[i] instanceof java.sql.Timestamp timestamp) {
                    copy[i] = timestamp.toLocalDateTime();
                }
            }
            return copy;
        }

        String whereOf(int index) {
            String sql = executed.get(index).normalised();
            int where = sql.lastIndexOf(" where ");
            return where < 0 ? "" : sql.substring(where);
        }

        private Result<Record> emptyResult() {
            return dsl.newResult(new Field<?>[] {DSL.field(DSL.name("empty"), String.class)});
        }
    }

    /** rate_limit_bucket 投影列（与 store 的 SELECT/INSERT 列序一致），供脚本化数据库填行。 */
    private static final class JooqRateLimitStoreTestColumns {

        private static final Field<?>[] ROW = {
                org.jooq.impl.DSL.field(org.jooq.impl.DSL.name("id"), byte[].class),
                org.jooq.impl.DSL.field(org.jooq.impl.DSL.name("tokens"), java.math.BigDecimal.class),
                org.jooq.impl.DSL.field(org.jooq.impl.DSL.name("updated_at"), LocalDateTime.class)};

        private static Object[] row(String principalHash, Object tokens, LocalDateTime updatedAt) {
            // SELECT 只投影 id/tokens/updated_at；id 是 BINARY(16)，行匹配走 updated_at
            return new Object[] {new byte[16], new java.math.BigDecimal(String.valueOf(tokens)), updatedAt};
        }
    }
}
