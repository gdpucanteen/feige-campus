package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.search.IndexBuildRun;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqSearchBuildRunRepository} 的语句形状断言：append 满列落执行事实、
 * 游标推进/结单以 V16 补的 version 列做 CAS、并发保护查询按 (alias, phase, RUNNING)。
 */
class JooqSearchBuildRunRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final String RUN_ID = "019517ef-dddd-7abc-8def-0123456789ab";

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

    /** 仓储投影里的列顺序。 */
    private static final Field<?>[] ROW = {ID, INDEX_NAME, ALIAS_NAME, MAPPING_VERSION, PHASE, STATE,
            CURSOR_CONTENT_ID, DOCS_EXPECTED, DOCS_INDEXED, DOCS_MISMATCHED, STARTED_AT, FINISHED_AT,
            OPERATOR_ID, VERSION};

    private RecordingDatabase db;
    private JooqSearchBuildRunRepository repository;
    private PublicId runId;
    private PublicId operatorId;
    private PublicId cursorId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        repository = new JooqSearchBuildRunRepository(db.dsl());
        runId = PublicId.parse(RUN_ID);
        operatorId = PublicId.random();
        cursorId = PublicId.random();
    }

    private IndexBuildRun started() {
        return IndexBuildRun.start(runId, "content_v3", "content", 3, IndexBuildRun.Phase.REBUILD,
                operatorId, T0);
    }

    @Test
    @DisplayName("append：满列落构建事实（RUNNING 起步、游标为空、操作者可追溯）")
    void appendWritesFullRow() {
        repository.append(started());

        assertThat(db.lastSql()).startsWithIgnoringCase("insert into `search_index_build_run`");
        assertThat(db.lastBindings()).contains("content_v3", "content", "REBUILD", "RUNNING", 1L);
    }

    @Test
    @DisplayName("update：游标推进/结单 CAS 落在 id + version，版本不连续即拒绝")
    void updateCas() {
        IndexBuildRun run = started();
        run.advance(cursorId, 100, T0.plusSeconds(10));

        assertThat(repository.update(run, 1L)).isTrue();
        assertThat(db.setPart()).contains("`cursor_content_id` = ?").contains("`docs_indexed` = ?")
                .contains("`state` = ?");
        assertThat(db.lastBindings()).contains(100L, 2L);
        assertThat(db.wherePart()).contains("`id` = ?").contains("`version` = ?");

        IndexBuildRun finished = started();
        finished.advance(cursorId, 100, T0);
        finished.succeed(T0.plusSeconds(60));
        assertThat(repository.update(finished, 2L)).isTrue();
        assertThat(db.lastBindings()).contains("SUCCEEDED", 3L);

        IndexBuildRun stale = started();
        assertThatThrownBy(() -> repository.update(stale, 9L))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("乐观锁版本不连续");
    }

    @Test
    @DisplayName("findById：游标/期望数/差异计数按行还原")
    void findByIdRestoresCursor() {
        db.enqueueRows(ROW, new Object[] {UuidBytes(), "content_v3", "content", 3, "REBUILD", "RUNNING",
                UuidBytes(cursorId.value()), 500L, 100L, 2L, UTC_T0, null, UuidBytes(operatorId.value()), 2L});

        IndexBuildRun run = repository.findById(runId).orElseThrow();

        assertThat(db.wherePart()).contains("`id` = ?");
        assertThat(run.cursorContentId()).isEqualTo(cursorId);
        assertThat(run.docsExpected()).isEqualTo(500L);
        assertThat(run.docsIndexed()).isEqualTo(100L);
        assertThat(run.docsMismatched()).isEqualTo(2L);
        assertThat(run.docsRemaining()).isEqualTo(400L);
        assertThat(run.version()).isEqualTo(2L);
    }

    private static byte[] UuidBytes() {
        return UuidBytes(RUN_ID);
    }

    private static byte[] UuidBytes(String uuid) {
        java.util.UUID parsed = java.util.UUID.fromString(uuid);
        return java.nio.ByteBuffer.allocate(16).putLong(parsed.getMostSignificantBits())
                .putLong(parsed.getLeastSignificantBits()).array();
    }

    @Test
    @DisplayName("latest：按 (index_name, phase) 取最近一次执行（started_at 倒序）")
    void latestOrdersByStartedAtDesc() {
        db.enqueueRows(ROW);
        assertThat(repository.latest("content_v3", "REBUILD")).isEmpty();
        assertThat(db.wherePart()).contains("`index_name` = ?").contains("`phase` = ?");
        assertThat(db.lastSql()).containsIgnoringCase("order by").containsIgnoringCase("desc");
    }

    @Test
    @DisplayName("running：并发保护按 (alias_name, phase, state=RUNNING) 查——同一别名不允许两个重建 swap")
    void runningFiltersState() {
        db.enqueueRows(ROW);
        assertThat(repository.running("content", "REBUILD")).isEmpty();
        assertThat(db.wherePart()).contains("`alias_name` = ?").contains("`phase` = ?")
                .contains("`state` = ?");
        assertThat(db.lastBindings()).contains("RUNNING");
    }
}
