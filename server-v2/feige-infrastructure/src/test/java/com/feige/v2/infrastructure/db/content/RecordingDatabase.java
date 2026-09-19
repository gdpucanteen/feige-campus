package com.feige.v2.infrastructure.db.content;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Result;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.tools.jdbc.MockConnection;
import org.jooq.tools.jdbc.MockDataProvider;
import org.jooq.tools.jdbc.MockResult;

/**
 * 身份仓储单测用的"假连接"：不接数据库，只记录实际执行的 SQL 与绑定值，并按队列返回影响行数/结果行。
 *
 * <p>为什么走 {@link MockConnection} 而不是只渲染 SQL 字符串：本包的关键断言都是
 * "绑定值本身"层面的——CAS 谓词绑的是期望版本而不是对象版本、密文列里绑的是谁的 AAD、
 * 查找走 HMAC 列而不是密文列。只看 SQL 文本这些全都验不出来。
 *
 * <p>注意这与"连真实 MySQL"不是同一件事：这里验证的是生成的语句形状与参数，
 * 方言行为（唯一索引冲突、NULL 与 {@code !=} 的三值逻辑、DATETIME(6) 精度）由集成测试负责。
 */
final class RecordingDatabase {

    /** 一次被执行的语句：SQL 文本 + 按序绑定值。 */
    record Executed(String sql, Object[] bindings) {

        String normalised() {
            return sql.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
        }

        /** 语句里 {@code where} 之后的部分：CAS 谓词必须落在这里，而不是先查后改。 */
        String wherePart() {
            String normalised = normalised();
            int where = normalised.lastIndexOf(" where ");
            return where < 0 ? "" : normalised.substring(where);
        }

        /** {@code set} 到 {@code where} 之间的部分：不可变快照列不得出现在这里。 */
        String setPart() {
            String normalised = normalised();
            int set = normalised.indexOf(" set ");
            if (set < 0) {
                return "";
            }
            int where = normalised.lastIndexOf(" where ");
            return where > set ? normalised.substring(set, where) : normalised.substring(set);
        }
    }

    private final List<Executed> executed = new ArrayList<>();
    private final Deque<MockResult> queue = new ArrayDeque<>();
    private final Deque<RuntimeException> failures = new ArrayDeque<>();
    private final DSLContext dsl;

    RecordingDatabase(SQLDialect dialect) {
        MockDataProvider provider = context -> {
            executed.add(new Executed(context.sql(), normalize(context.bindings())));
            // 约束类失败（1062/连接断）只可能发生在 DML 上：失败队列对 SELECT 不可见，
            // 否则"先探测后插入"的仓储里，失败会被首条 SELECT 抢走而永远到不了被测的 INSERT。
            boolean probing = context.sql().trim().regionMatches(true, 0, "select", 0, 6);
            RuntimeException failure = probing ? null : failures.poll();
            if (failure != null) {
                throw failure;
            }
            MockResult next = queue.poll();
            if (next != null) {
                return new MockResult[]{next};
            }
            // 未预置响应时：SELECT 给空结果集，DML 给"影响 1 行"，让"忘了排队"表现为断言失败而不是挂住。
            return new MockResult[]{context.sql().trim().regionMatches(true, 0, "select", 0, 6)
                    ? new MockResult(0, emptyResult())
                    : new MockResult(1)};
        };
        this.dsl = DSL.using(new MockConnection(provider), dialect);
    }

    /**
     * jOOQ 在绑定 {@code DATETIME(6)} 参数时会把 {@link java.time.LocalDateTime} 过一遍 JDBC 的
     * {@link java.sql.Timestamp}；这里还原成 {@code LocalDateTime}，让断言可以按聚合里的时刻写。
     */
    private static Object[] normalize(Object[] bindings) {
        if (bindings == null) {
            return new Object[0];
        }
        Object[] copy = Arrays.copyOf(bindings, bindings.length);
        for (int index = 0; index < copy.length; index++) {
            if (copy[index] instanceof java.sql.Timestamp timestamp) {
                copy[index] = timestamp.toLocalDateTime();
            }
        }
        return copy;
    }

    DSLContext dsl() {
        return dsl;
    }

    List<Executed> executed() {
        return List.copyOf(executed);
    }

    Executed last() {
        return executed.get(executed.size() - 1);
    }

    /** 按执行序号取语句：主查询后还有话题/媒体 hydrate 时，断言必须打在主查询上。 */
    Executed at(int index) {
        return executed.get(index);
    }

    String sqlAt(int index) {
        return at(index).sql();
    }

    Object[] bindingsAt(int index) {
        return at(index).bindings();
    }

    String wherePartAt(int index) {
        return at(index).wherePart();
    }

    /** 清空已记录语句与队列，供同一测试内分段计数。 */
    void reset() {
        executed.clear();
        queue.clear();
        failures.clear();
    }

    String lastSql() {
        return last().sql();
    }

    Object[] lastBindings() {
        return last().bindings();
    }

    int statementCount() {
        return executed.size();
    }

    /** 语句里 {@code where} 之后的部分：CAS 谓词必须落在这里，而不是先查后改。 */
    String wherePart() {
        return last().wherePart();
    }

    /** 语句里 {@code set} 与 {@code where} 之间的部分：版本自增必须落在这里。 */
    String setPart() {
        String sql = last().normalised();
        int set = sql.indexOf(" set ");
        int where = sql.lastIndexOf(" where ");
        return set < 0 ? "" : sql.substring(set, where < 0 ? sql.length() : where);
    }

    /**
     * 预置一次“数据库判定的唯一键冲突”：下一条语句抛出真库会给出的那层包装。
     *
     * <p>不再用“0 行受影响”模拟冲突——那是 INSERT IGNORE 的伪装语义，真库里列宽溢出、
     * 非空违规同样给 0 行，用它模拟会把一个真 bug 测成“已存在”。
     */
    /** 预置一次任意失败，用来验证"只有唯一键冲突才被翻译"。 */
    void enqueueFailure(RuntimeException failure) {
        failures.add(failure);
    }

    void enqueueDuplicateKey(String indexName) {
        failures.add(new org.jooq.exception.DataAccessException("DML failed",
                new java.sql.SQLIntegrityConstraintViolationException(
                        "Duplicate entry for key '" + indexName + "'", "23000", 1062)));
    }

    /** 预置一条 DML 的影响行数（0 用来驱动 CAS 冲突分支）。 */
    void enqueueUpdateCount(int rows) {
        queue.add(new MockResult(rows));
    }

    /** 预置一次"空结果集"的 SELECT 响应：表达"先探测（空）→ 写入冲突 → 重读（有行）"的多语句时序。 */
    void enqueueEmptySelect() {
        queue.add(new MockResult(0, emptyResult()));
    }

    /** 预置一次查询返回的行。 */
    void enqueueRows(Field<?>[] fields, Object[]... tuples) {
        Result<Record> result = dsl.newResult(fields);
        for (Object[] tuple : tuples) {
            result.add(record(fields, tuple));
        }
        queue.add(new MockResult(tuples.length, result));
    }

    /**
     * 预置一次 exists 探测的结果。
     *
     * <p>这里必须返回<b>恰好一行</b>（值为 1 或 0）而不是"命中才有一行"：仓储用的是
     * {@code dsl.fetchExists(dsl.selectOne()...)}，jOOQ 把它渲染成
     * {@code select exists (select 1 as `one` from ... )}，这条语句在 MySQL 上永远返回一行 0/1。
     * 早先"不存在 = 空结果集"的写法模拟的是库里不可能出现的形状，jOOQ 会对 {@code null} 拆箱，
     * 于是 {@code exists=false} 分支抛 NullPointerException 而不是返回 false。
     */
    void enqueueExists(boolean exists) {
        Field<?>[] marker = {DSL.field(DSL.name("1"), Integer.class)};
        Result<Record> result = dsl.newResult(marker);
        result.add(record(marker, new Object[] {exists ? 1 : 0}));
        queue.add(new MockResult(1, result));
    }

    /**
     * 按位置填一行：{@code Record.set(Field<T>, T)} 在字段类型是 {@code Field<?>} 时无法通过泛型检查，
     * 这里按原始类型逐列赋值——测试数据本身就是我们提供的列顺序，不需要再校验一次。
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private Record record(Field<?>[] fields, Object[] tuple) {
        Record record = dsl.newRecord(fields);
        for (int index = 0; index < fields.length; index++) {
            record.set((Field) fields[index], tuple[index]);
        }
        return record;
    }

    private Result<Record> emptyResult() {
        return dsl.newResult(new Field<?>[] {DSL.field(DSL.name("empty"), String.class)});
    }

    static Field<?>[] fields(Field<?>... columns) {
        return Arrays.copyOf(columns, columns.length);
    }
}
