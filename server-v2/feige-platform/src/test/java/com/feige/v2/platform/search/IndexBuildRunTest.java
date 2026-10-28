package com.feige.v2.platform.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.Test;

class IndexBuildRunTest {

    private static final Instant T0 = Instant.parse("2026-05-01T00:00:00Z");
    private static final Instant T1 = Instant.parse("2026-05-01T00:05:00Z");

    @Test
    void start_isRunningWithZeroedCounters() {
        PublicId id = PublicId.random();
        IndexBuildRun run = IndexBuildRun.start(id, "idx_content_v1", "content", 3,
                IndexBuildRun.Phase.REBUILD, PublicId.random(), T0);

        assertThat(run.running()).isTrue();
        assertThat(run.state()).isEqualTo(IndexBuildRun.State.RUNNING);
        assertThat(run.docsIndexed()).isZero();
        assertThat(run.docsMismatched()).isZero();
        assertThat(run.docsRemaining()).isEqualTo(-1L);
        assertThat(run.cursor()).isEmpty();
        assertThat(run.version()).isEqualTo(1L);
    }

    @Test
    void constructorRejectsBadMappingVersion() {
        assertThatThrownBy(() -> new IndexBuildRun(PublicId.random(), "i", "a", 0,
                IndexBuildRun.Phase.REBUILD, IndexBuildRun.State.RUNNING, null, null,
                0, 0, T0, null, PublicId.random(), 1L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void advanceMovesCursorAndAccumulatesIndexedWithVersionBump() {
        IndexBuildRun run = IndexBuildRun.start(PublicId.random(), "i", "a", 1,
                IndexBuildRun.Phase.CATCH_UP, PublicId.random(), T0);
        PublicId cursor = PublicId.random();

        run.advance(cursor, 100, T1);
        run.advance(cursor, 50, T1);

        assertThat(run.cursor()).contains(cursor);
        assertThat(run.docsIndexed()).isEqualTo(150L);
        assertThat(run.version()).isEqualTo(3L);
    }

    @Test
    void expectAndMismatchTrackRemainingAndVersion() {
        IndexBuildRun run = IndexBuildRun.start(PublicId.random(), "i", "a", 1,
                IndexBuildRun.Phase.REBUILD, PublicId.random(), T0);
        run.expect(200);
        run.advance(PublicId.random(), 120, T1);
        run.recordMismatch(3);

        assertThat(run.docsExpected()).isEqualTo(200L);
        assertThat(run.docsRemaining()).isEqualTo(80L);
        assertThat(run.docsMismatched()).isEqualTo(3L);
    }

    @Test
    void remainingClampsToZeroWhenIndexedExceedsExpected() {
        IndexBuildRun run = IndexBuildRun.start(PublicId.random(), "i", "a", 1,
                IndexBuildRun.Phase.REBUILD, PublicId.random(), T0);
        run.expect(100);
        run.advance(PublicId.random(), 140, T1);
        assertThat(run.docsRemaining()).isZero();
    }

    @Test
    void succeedAndFailTransitionStateAndFinishTime() {
        IndexBuildRun run = IndexBuildRun.start(PublicId.random(), "i", "a", 1,
                IndexBuildRun.Phase.VERIFY, PublicId.random(), T0);
        run.succeed(T1);
        assertThat(run.state()).isEqualTo(IndexBuildRun.State.SUCCEEDED);
        assertThat(run.finishedAt()).isEqualTo(T1);
        assertThat(run.running()).isFalse();

        IndexBuildRun failed = IndexBuildRun.start(PublicId.random(), "i", "a", 1,
                IndexBuildRun.Phase.SWAP, PublicId.random(), T0);
        failed.fail(T1);
        assertThat(failed.state()).isEqualTo(IndexBuildRun.State.FAILED);
        assertThat(failed.finishedAt()).isEqualTo(T1);
    }
}
