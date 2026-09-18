package com.feige.v2.platform.search;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code search_index_build_run} 行（V6，GLOBAL）。
 *
 * <p>列对应：{@code id / index_name / alias_name / mapping_version / phase(REBUILD/CATCH_UP/VERIFY/SWAP) /
 * state(RUNNING/SUCCEEDED/FAILED) / cursor_content_id / docs_expected / docs_indexed / docs_mismatched /
 * started_at / finished_at / operator_id}。
 *
 * <p>游标持久化在行上，所以重建可以断点续跑；崩溃后重跑从 {@link #cursorContentId()} 继续，
 * 不从头再来 —— 这是大批量重建在生产可用性的前提。
 */
public final class IndexBuildRun {

    public enum Phase {
        REBUILD, CATCH_UP, VERIFY, SWAP
    }

    public enum State {
        RUNNING, SUCCEEDED, FAILED
    }

    private final PublicId id;
    private final String indexName;
    private final String aliasName;
    private final int mappingVersion;
    private final Phase phase;
    private State state;
    private PublicId cursorContentId;
    private Long docsExpected;
    private long docsIndexed;
    private long docsMismatched;
    private final Instant startedAt;
    private Instant finishedAt;
    private final PublicId operatorId;
    private long version;

    public IndexBuildRun(PublicId id, String indexName, String aliasName, int mappingVersion, Phase phase,
                         State state, PublicId cursorContentId, Long docsExpected, long docsIndexed,
                         long docsMismatched, Instant startedAt, Instant finishedAt, PublicId operatorId,
                         long version) {
        this.id = Objects.requireNonNull(id, "id");
        this.indexName = Objects.requireNonNull(indexName, "indexName");
        this.aliasName = Objects.requireNonNull(aliasName, "aliasName");
        this.phase = Objects.requireNonNull(phase, "phase");
        this.state = Objects.requireNonNull(state, "state");
        if (mappingVersion < 1) {
            throw new IllegalArgumentException("mapping_version 非法: " + mappingVersion);
        }
        this.mappingVersion = mappingVersion;
        this.cursorContentId = cursorContentId;
        this.docsExpected = docsExpected;
        this.docsIndexed = docsIndexed;
        this.docsMismatched = docsMismatched;
        this.startedAt = Objects.requireNonNull(startedAt, "startedAt");
        this.finishedAt = finishedAt;
        this.operatorId = operatorId;
        this.version = version;
    }

    public static IndexBuildRun start(PublicId id, String indexName, String aliasName, int mappingVersion,
                                      Phase phase, PublicId operatorId, Instant startedAt) {
        return new IndexBuildRun(id, indexName, aliasName, mappingVersion, phase, State.RUNNING,
                null, null, 0L, 0L, startedAt, null, operatorId, 1L);
    }

    public boolean running() {
        return state == State.RUNNING;
    }

    /** 推进游标：每批写完调用，保证崩溃后可续跑。 */
    public void advance(PublicId cursor, int indexed, Instant now) {
        this.cursorContentId = cursor;
        this.docsIndexed += indexed;
        this.version++;
    }

    public void expect(long docsExpected) {
        this.docsExpected = docsExpected;
        this.version++;
    }

    public void recordMismatch(long count) {
        this.docsMismatched += count;
        this.version++;
    }

    public void succeed(Instant now) {
        this.state = State.SUCCEEDED;
        this.finishedAt = now;
        this.version++;
    }

    /** 差异非零也可以"完成"，但必须标记失败供人工介入。 */
    public void fail(Instant now) {
        this.state = State.FAILED;
        this.finishedAt = now;
        this.version++;
    }

    public Optional<PublicId> cursor() {
        return Optional.ofNullable(cursorContentId);
    }

    public long docsRemaining() {
        return docsExpected == null ? -1L : Math.max(0L, docsExpected - docsIndexed);
    }

    public PublicId id() {
        return id;
    }

    public String indexName() {
        return indexName;
    }

    public String aliasName() {
        return aliasName;
    }

    public int mappingVersion() {
        return mappingVersion;
    }

    public Phase phase() {
        return phase;
    }

    public State state() {
        return state;
    }

    public PublicId cursorContentId() {
        return cursorContentId;
    }

    public Long docsExpected() {
        return docsExpected;
    }

    public long docsIndexed() {
        return docsIndexed;
    }

    public long docsMismatched() {
        return docsMismatched;
    }

    public Instant startedAt() {
        return startedAt;
    }

    public Instant finishedAt() {
        return finishedAt;
    }

    public PublicId operatorId() {
        return operatorId;
    }

    public long version() {
        return version;
    }
}
