package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.instant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireInstant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.SearchBuildRunRepository;
import com.feige.v2.platform.search.IndexBuildRun;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code search_index_build_run} 的 jOOQ 仓储（V6 + V16 补 version 列，GLOBAL 表）。
 *
 * <p><b>BLOCKED 说明（ES 环境未接入）</b>：索引构建的执行器——ES REST 客户端、索引模板/别名
 * swap、蓝绿索引切换（{@code SearchPort} 的实现侧）——属于 BLOCKED 项，待 ES 测试环境就绪后
 * 由独立适配器实现。本仓储只负责<b>构建事实的持久化</b>：重建游标断点、docs 计数、执行状态。
 * MySQL 镜像降级检索（{@link JooqSearchMirrorStore}）不依赖本表，ES 未接入期间检索照常工作；
 * 但"全量重建"入口在 ES 执行器落地前必须显式失败，不得空转变绿。
 *
 * <p>实现约束：
 * <ul>
 *   <li><b>游标持久化在行上</b>：{@code advance()} 每批写完调用，崩溃后从
 *       {@code cursor_content_id} 续跑，不从头再来；游标列是 BINARY(16) 大端（UUIDv7 时间序）。</li>
 *   <li><b>CAS</b>：{@code WHERE id=? AND version=?}（V16 补列）。两个重建协程同时推进游标时
 *       后提交者影响行数为 0，丢批不可发生。</li>
 *   <li><b>并发保护查询</b>：{@link #running} 按 (alias_name, phase) 查 RUNNING 行，同一别名
 *       不允许两个重建同时 swap；{@link #latest} 按 (index_name, phase) 取最近一次执行。</li>
 * </ul>
 */
public final class JooqSearchBuildRunRepository implements SearchBuildRunRepository {

    private static final Table<?> BUILD_RUN = table(name("search_index_build_run"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<String> INDEX_NAME = field(name("index_name"), String.class);
    private static final Field<String> ALIAS_NAME = field(name("alias_name"), String.class);
    private static final Field<Integer> MAPPING_VERSION = field(name("mapping_version"), Integer.class);
    private static final Field<String> PHASE = field(name("phase"), String.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<byte[]> CURSOR_CONTENT_ID = field(name("cursor_content_id"), byte[].class);
    private static final Field<Long> DOCS_EXPECTED = field(name("docs_expected"), Long.class);
    private static final Field<Long> DOCS_INDEXED = field(name("docs_indexed"), Long.class);
    private static final Field<Long> DOCS_MISMATCHED = field(name("docs_mismatched"), Long.class);
    private static final Field<LocalDateTime> STARTED_AT = field(name("started_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> FINISHED_AT = field(name("finished_at"), LocalDateTime.class);
    private static final Field<byte[]> OPERATOR_ID = field(name("operator_id"), byte[].class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);

    private static final Field<?>[] COLUMNS = {ID, INDEX_NAME, ALIAS_NAME, MAPPING_VERSION, PHASE, STATE,
            CURSOR_CONTENT_ID, DOCS_EXPECTED, DOCS_INDEXED, DOCS_MISMATCHED, STARTED_AT, FINISHED_AT,
            OPERATOR_ID, VERSION};

    private final DSLContext dsl;

    public JooqSearchBuildRunRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public void append(IndexBuildRun run) {
        Objects.requireNonNull(run, "run");
        dsl.insertInto(BUILD_RUN)
                .set(ID, bytes(run.id()))
                .set(INDEX_NAME, run.indexName())
                .set(ALIAS_NAME, run.aliasName())
                .set(MAPPING_VERSION, run.mappingVersion())
                .set(PHASE, run.phase().name())
                .set(STATE, run.state().name())
                .set(CURSOR_CONTENT_ID, bytes(run.cursorContentId()))
                .set(DOCS_EXPECTED, run.docsExpected())
                .set(DOCS_INDEXED, run.docsIndexed())
                .set(DOCS_MISMATCHED, run.docsMismatched())
                .set(STARTED_AT, utc(run.startedAt()))
                .set(FINISHED_AT, utc(run.finishedAt()))
                .set(OPERATOR_ID, bytes(run.operatorId()))
                .set(VERSION, run.version())
                .execute();
    }

    @Override
    public boolean update(IndexBuildRun run, long expectedVersion) {
        Objects.requireNonNull(run, "run");
        requireNextVersion(run.version(), expectedVersion + 1, "IndexBuildRun", run.id().value());
        return dsl.update(BUILD_RUN)
                .set(STATE, run.state().name())
                .set(CURSOR_CONTENT_ID, bytes(run.cursorContentId()))
                .set(DOCS_EXPECTED, run.docsExpected())
                .set(DOCS_INDEXED, run.docsIndexed())
                .set(DOCS_MISMATCHED, run.docsMismatched())
                .set(FINISHED_AT, utc(run.finishedAt()))
                .set(VERSION, expectedVersion + 1)
                .where(ID.eq(bytes(run.id())))
                .and(VERSION.eq(expectedVersion))
                .execute() == 1;
    }

    @Override
    public Optional<IndexBuildRun> findById(PublicId id) {
        Objects.requireNonNull(id, "id");
        return fetchOne(ID.eq(bytes(id)));
    }

    @Override
    public Optional<IndexBuildRun> latest(String indexName, String phase) {
        Objects.requireNonNull(indexName, "indexName");
        Objects.requireNonNull(phase, "phase");
        return dsl.select(COLUMNS)
                .from(BUILD_RUN)
                .where(INDEX_NAME.eq(indexName).and(PHASE.eq(phase)))
                .orderBy(STARTED_AT.desc(), ID.desc())
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<IndexBuildRun> running(String aliasName, String phase) {
        Objects.requireNonNull(aliasName, "aliasName");
        Objects.requireNonNull(phase, "phase");
        return fetchOne(ALIAS_NAME.eq(aliasName).and(PHASE.eq(phase))
                .and(STATE.eq(IndexBuildRun.State.RUNNING.name())));
    }

    private Optional<IndexBuildRun> fetchOne(Condition condition) {
        return dsl.select(COLUMNS)
                .from(BUILD_RUN)
                .where(condition)
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    private IndexBuildRun map(Record row) {
        PublicId runId = requireColumn(id(row.get(ID)), "id", "IndexBuildRun", null);
        return new IndexBuildRun(runId,
                requireColumn(row.get(INDEX_NAME), "index_name", "IndexBuildRun", runId),
                requireColumn(row.get(ALIAS_NAME), "alias_name", "IndexBuildRun", runId),
                requireColumn(row.get(MAPPING_VERSION), "mapping_version", "IndexBuildRun", runId),
                IndexBuildRun.Phase.valueOf(requireColumn(row.get(PHASE), "phase", "IndexBuildRun", runId)),
                IndexBuildRun.State.valueOf(requireColumn(row.get(STATE), "state", "IndexBuildRun", runId)),
                id(row.get(CURSOR_CONTENT_ID)),
                row.get(DOCS_EXPECTED),
                row.get(DOCS_INDEXED) == null ? 0L : row.get(DOCS_INDEXED),
                row.get(DOCS_MISMATCHED) == null ? 0L : row.get(DOCS_MISMATCHED),
                requireInstant(row.get(STARTED_AT), "started_at", "IndexBuildRun", runId),
                instant(row.get(FINISHED_AT)),
                id(row.get(OPERATOR_ID)),
                requireColumn(row.get(VERSION), "version", "IndexBuildRun", runId));
    }
}
