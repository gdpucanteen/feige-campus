package com.feige.v2.bootstrap.load;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

class V2OpenLoopLoadHarnessTest {

    @Test
    void allocatesMixedErrandReadsAtAnExactEightyFifteenFiveRatio() {
        EnumMap<V2OpenLoopLoadHarness.ErrandReadRoute, Integer> counts =
                new EnumMap<>(V2OpenLoopLoadHarness.ErrandReadRoute.class);
        for (int iteration = 0; iteration < 1_000; iteration++) {
            counts.merge(V2OpenLoopLoadHarness.errandReadRouteFor(iteration), 1, Integer::sum);
        }

        assertThat(counts).containsExactlyInAnyOrderEntriesOf(Map.of(
                V2OpenLoopLoadHarness.ErrandReadRoute.SELF_LIST, 800,
                V2OpenLoopLoadHarness.ErrandReadRoute.OPEN_PLAZA, 150,
                V2OpenLoopLoadHarness.ErrandReadRoute.SEARCH, 50));
    }

    @Test
    void distributesSelfListTrafficAcrossPublisherAndRiderIdentities() {
        EnumMap<V2OpenLoopLoadHarness.ErrandReadActor, Integer> selfListActors =
                new EnumMap<>(V2OpenLoopLoadHarness.ErrandReadActor.class);
        for (int iteration = 0; iteration < 1_000; iteration++) {
            if (V2OpenLoopLoadHarness.errandReadRouteFor(iteration)
                    == V2OpenLoopLoadHarness.ErrandReadRoute.SELF_LIST) {
                selfListActors.merge(V2OpenLoopLoadHarness.errandReadActorFor(iteration), 1, Integer::sum);
            }
        }

        assertThat(selfListActors).containsExactlyInAnyOrderEntriesOf(Map.of(
                V2OpenLoopLoadHarness.ErrandReadActor.PUBLISHER, 400,
                V2OpenLoopLoadHarness.ErrandReadActor.RIDER, 400));
    }

    @Test
    void schedulesEveryArrivalAndRecordsDispatchQueueAndRoundTripLatency() {
        var result = new V2OpenLoopLoadHarness().run("steady", 100, Duration.ofMillis(200), 8,
                iteration -> {
                    TimeUnit.MILLISECONDS.sleep(2);
                    return 200;
                });

        assertThat(result.offered()).isEqualTo(20);
        assertThat(result.completed()).isEqualTo(20);
        assertThat(result.dropped()).isZero();
        assertThat(result.outcomes()).containsEntry("200", 20);
        assertThat(Arrays.stream(result.dispatchDelayMicros()).allMatch(value -> value >= 0)).isTrue();
        assertThat(Arrays.stream(result.queueDelayMicros()).allMatch(value -> value >= 0)).isTrue();
        assertThat(result.roundTripMicros()).hasSize(20);
        assertThat(Arrays.stream(result.roundTripMicros()).allMatch(value -> value >= 1_000)).isTrue();
        assertThat(result.p99RoundTripMicros()).isGreaterThanOrEqualTo(result.p95RoundTripMicros());
    }

    @Test
    void reportsOverloadDropsInsteadOfSilentlyReducingArrivalRate() {
        var result = new V2OpenLoopLoadHarness().run("overloaded", 100, Duration.ofMillis(200), 1,
                iteration -> {
                    TimeUnit.MILLISECONDS.sleep(60);
                    return 200;
                });

        assertThat(result.offered()).isEqualTo(20);
        assertThat(result.completed() + result.dropped()).isEqualTo(result.offered());
        assertThat(result.dropped()).isGreaterThan(0);
        assertThat(result.outcomes()).containsEntry("CLIENT_DROPPED", result.dropped());
        assertThat(result.actualArrivalRps()).isBetween(80.0, 120.0);
    }

    @Test
    void retainsTimeoutsAsAnExplicitOutcome() {
        var result = new V2OpenLoopLoadHarness().run("timeout", 1, Duration.ofMillis(1), 1,
                iteration -> { throw new java.util.concurrent.TimeoutException("read timeout"); });

        assertThat(result.offered()).isEqualTo(1);
        assertThat(result.completed()).isEqualTo(1);
        assertThat(result.timedOut()).isEqualTo(1);
        assertThat(result.outcomes()).containsEntry("EX:TimeoutException", 1);
    }

    @Test
    void countsJavaHttpClientTimeoutAsTimeout() {
        var result = new V2OpenLoopLoadHarness().run("http-timeout", 1, Duration.ofMillis(1), 1,
                iteration -> { throw new java.net.http.HttpTimeoutException("request timed out"); });

        assertThat(result.timedOut()).isEqualTo(1);
        assertThat(result.outcomes()).containsEntry("EX:TimeoutException", 1);
    }
}


