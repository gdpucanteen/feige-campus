package com.feige.v2.bootstrap.load;

import java.time.Duration;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Fixed-arrival load sampler. In-flight work is bounded; excess arrivals are recorded as client drops. */
public final class V2OpenLoopLoadHarness {

    enum ErrandReadRoute {
        SELF_LIST,
        OPEN_PLAZA,
        SEARCH
    }

    enum ErrandReadActor {
        PUBLISHER,
        RIDER
    }

    /** One deterministic 20-arrival cycle allocates 16/3/1 requests to self-list/plaza/search. */
    static ErrandReadRoute errandReadRouteFor(int iteration) {
        if (iteration < 0) {
            throw new IllegalArgumentException("iteration must not be negative");
        }
        return switch (iteration % 20) {
            case 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15 -> ErrandReadRoute.SELF_LIST;
            case 16, 17, 18 -> ErrandReadRoute.OPEN_PLAZA;
            default -> ErrandReadRoute.SEARCH;
        };
    }

    /** Split the 80% self-list share evenly by authenticated owner identity. */
    static ErrandReadActor errandReadActorFor(int iteration) {
        if (iteration < 0) {
            throw new IllegalArgumentException("iteration must not be negative");
        }
        if (errandReadRouteFor(iteration) != ErrandReadRoute.SELF_LIST) {
            throw new IllegalArgumentException("only self-list requests have an owner actor");
        }
        return iteration % 20 < 8 ? ErrandReadActor.PUBLISHER : ErrandReadActor.RIDER;
    }

    @FunctionalInterface
    public interface Call {
        int invoke(int iteration) throws Exception;
    }

    public record Result(String scenario, int targetRps, int offered, int completed, int dropped,
                         long actualArrivalWindowMicros, long wallMillis, Map<String, Integer> outcomes,
                         long[] dispatchDelayMicros, long[] queueDelayMicros, long[] roundTripMicros) {
        public Result {
            outcomes = Map.copyOf(outcomes);
            dispatchDelayMicros = sortedCopy(dispatchDelayMicros);
            queueDelayMicros = sortedCopy(queueDelayMicros);
            roundTripMicros = sortedCopy(roundTripMicros);
        }

        @Override
        public long[] dispatchDelayMicros() {
            return Arrays.copyOf(dispatchDelayMicros, dispatchDelayMicros.length);
        }

        @Override
        public long[] queueDelayMicros() {
            return Arrays.copyOf(queueDelayMicros, queueDelayMicros.length);
        }

        @Override
        public long[] roundTripMicros() {
            return Arrays.copyOf(roundTripMicros, roundTripMicros.length);
        }

        public int timedOut() {
            return outcomes.getOrDefault("EX:TimeoutException", 0);
        }

        public double actualArrivalRps() {
            return actualArrivalWindowMicros <= 0 ? 0 : offered * 1_000_000.0 / actualArrivalWindowMicros;
        }

        public double completionRps() {
            return wallMillis <= 0 ? 0 : completed * 1_000.0 / wallMillis;
        }

        public long p95DispatchDelayMicros() {
            return percentile(dispatchDelayMicros, 0.95);
        }

        public long p95QueueDelayMicros() {
            return percentile(queueDelayMicros, 0.95);
        }

        public long p99DispatchDelayMicros() {
            return percentile(dispatchDelayMicros, 0.99);
        }

        public long p99QueueDelayMicros() {
            return percentile(queueDelayMicros, 0.99);
        }

        public long p99RoundTripMicros() {
            return percentile(roundTripMicros, 0.99);
        }

        public String summary() {
            return String.format("%s | target=%d rps offered=%d completed=%d dropped=%d timeouts=%d "
                            + "arrival=%.1f rps completion=%.1f rps dispatchP95=%.1fms queueP95=%.1fms "
                            + "RTTP95=%.1fms RTTp99=%.1fms outcomes=%s",
                    scenario, targetRps, offered, completed, dropped, timedOut(), actualArrivalRps(), completionRps(),
                    p95DispatchDelayMicros() / 1_000.0, p95QueueDelayMicros() / 1_000.0,
                    p95RoundTripMicros() / 1_000.0, p99RoundTripMicros() / 1_000.0,
                    new java.util.TreeMap<>(outcomes));
        }
        public long p95RoundTripMicros() {
            return percentile(roundTripMicros, 0.95);
        }

        private static long[] sortedCopy(long[] values) {
            long[] copy = Arrays.copyOf(values, values.length);
            Arrays.sort(copy);
            return copy;
        }

        private static long percentile(long[] values, double fraction) {
            if (values.length == 0) {
                return 0;
            }
            int index = (int) Math.ceil(fraction * values.length) - 1;
            return values[Math.clamp(index, 0, values.length - 1)];
        }
    }

    /**
     * Schedules arrivals at a fixed rate. This deliberately does not queue late work: when all permits
     * are occupied, that planned arrival is counted as CLIENT_DROPPED instead of silently lowering load.
     * The supplied call must enforce its own HTTP/connect/read timeout; TimeoutException is counted.
     */
    public Result run(String scenario, int targetRps, Duration duration, int maxInFlight, Call call) {
        if (scenario == null || scenario.isBlank()) {
            throw new IllegalArgumentException("scenario is required");
        }
        if (targetRps < 1 || duration == null || duration.isZero() || duration.isNegative() || maxInFlight < 1) {
            throw new IllegalArgumentException("targetRps, positive duration and maxInFlight are required");
        }
        long durationNanos = duration.toNanos();
        long planned = Math.floorDiv(Math.multiplyExact(durationNanos, targetRps) + 999_999_999L,
                1_000_000_000L);
        if (planned > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("sample count exceeds supported limit: " + planned);
        }
        int offered = Math.toIntExact(planned);
        long intervalNanos = Math.max(1, 1_000_000_000L / targetRps);
        long[] dispatchDelays = new long[offered];
        List<Long> queueDelays = Collections.synchronizedList(new ArrayList<>());
        List<Long> roundTrips = Collections.synchronizedList(new ArrayList<>());
        Map<String, Integer> outcomes = new ConcurrentHashMap<>();
        AtomicInteger completed = new AtomicInteger();
        AtomicInteger dropped = new AtomicInteger();
        java.util.concurrent.atomic.AtomicLong firstDispatch = new java.util.concurrent.atomic.AtomicLong(Long.MAX_VALUE);
        java.util.concurrent.atomic.AtomicLong lastDispatch = new java.util.concurrent.atomic.AtomicLong(Long.MIN_VALUE);
        Semaphore permits = new Semaphore(maxInFlight);
        long start = System.nanoTime();
        ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();

        try {
            for (int iteration = 0; iteration < offered; iteration++) {
                long plannedAt = start + iteration * intervalNanos;
                parkUntil(plannedAt);
                long dispatchedAt = System.nanoTime();
                dispatchDelays[iteration] = Math.max(0, dispatchedAt - plannedAt) / 1_000;
                firstDispatch.accumulateAndGet(dispatchedAt, Math::min);
                lastDispatch.accumulateAndGet(dispatchedAt, Math::max);
                if (!permits.tryAcquire()) {
                    dropped.incrementAndGet();
                    outcomes.merge("CLIENT_DROPPED", 1, Integer::sum);
                    continue;
                }
                final int requestNumber = iteration;
                final long dispatchTime = dispatchedAt;
                pool.submit(() -> {
                    long requestStart = System.nanoTime();
                    queueDelays.add(Math.max(0, requestStart - dispatchTime) / 1_000);
                    try {
                        String outcome = String.valueOf(call.invoke(requestNumber));
                        outcomes.merge(outcome, 1, Integer::sum);
                    } catch (Throwable failure) {
                        String name = isTimeout(failure)
                                ? "TimeoutException" : failure.getClass().getSimpleName();
                        outcomes.merge("EX:" + name, 1, Integer::sum);
                    } finally {
                        roundTrips.add(Math.max(0, System.nanoTime() - requestStart) / 1_000);
                        completed.incrementAndGet();
                        permits.release();
                    }
                });
            }
            pool.shutdown();
            if (!pool.awaitTermination(15, TimeUnit.MINUTES)) {
                pool.shutdownNow();
                throw new IllegalStateException("open-loop in-flight requests exceeded 15 minute drain limit");
            }
            long wallMillis = Math.max(1, (System.nanoTime() - start) / 1_000_000);
            long arrivalWindowMicros = Math.max(1, (lastDispatch.get() - firstDispatch.get() + intervalNanos) / 1_000);
            return new Result(scenario, targetRps, offered, completed.get(), dropped.get(),
                    arrivalWindowMicros, wallMillis, outcomes, dispatchDelays,
                    toArray(queueDelays), toArray(roundTrips));
        } catch (InterruptedException interrupted) {
            pool.shutdownNow();
            Thread.currentThread().interrupt();
            throw new IllegalStateException("open-loop sampler interrupted", interrupted);
        } finally {
            if (!pool.isShutdown()) {
                pool.shutdownNow();
            }
        }
    }

    public static void appendToReport(Result result, String environment) {
        String path = System.getProperty("v2.load.report");
        if (path == null || path.isBlank()) {
            return;
        }
        JsonMapper mapper = new JsonMapper();
        try {
            Path file = Path.of(path);
            Files.createDirectories(file.toAbsolutePath().getParent());
            ObjectNode root = Files.isReadable(file) && file.toFile().length() > 0
                    ? mapper.readValue(file.toFile(), ObjectNode.class) : mapper.createObjectNode();
            root.put("environment", environment);
            root.put("recordedAt", java.time.Instant.now().toString());
            ArrayNode runs = root.withArray("openLoopRuns");
            ObjectNode run = mapper.createObjectNode();
            run.put("scenario", result.scenario());
            run.put("targetRps", result.targetRps());
            run.put("actualArrivalRps", result.actualArrivalRps());
            run.put("completionRps", result.completionRps());
            run.put("offered", result.offered());
            run.put("completed", result.completed());
            run.put("dropped", result.dropped());
            run.put("timeouts", result.timedOut());
            run.put("wallMillis", result.wallMillis());
            run.put("dispatchP95Ms", result.p95DispatchDelayMicros() / 1_000.0);
            run.put("queueP95Ms", result.p95QueueDelayMicros() / 1_000.0);
            run.put("roundTripP95Ms", result.p95RoundTripMicros() / 1_000.0);
            run.put("roundTripP99Ms", result.p99RoundTripMicros() / 1_000.0);
            run.set("outcomes", mapper.valueToTree(new java.util.TreeMap<>(result.outcomes())));
            run.set("dispatchDelayMicros", mapper.valueToTree(result.dispatchDelayMicros()));
            run.set("queueDelayMicros", mapper.valueToTree(result.queueDelayMicros()));
            run.set("roundTripMicros", mapper.valueToTree(result.roundTripMicros()));
            runs.add(run);
            Files.writeString(file, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root));
        } catch (java.io.IOException | tools.jackson.core.JacksonException failure) {
            throw new IllegalStateException("open-loop load report write failed: " + path, failure);
        }
    }
    private static boolean isTimeout(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof TimeoutException
                    || current instanceof java.net.http.HttpTimeoutException
                    || current instanceof java.net.SocketTimeoutException) {
                return true;
            }
        }
        return false;
    }
    private static void parkUntil(long deadlineNanos) throws InterruptedException {
        long remaining;
        while ((remaining = deadlineNanos - System.nanoTime()) > 0) {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            LockSupport.parkNanos(remaining);
        }
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
    }

    private static long[] toArray(List<Long> values) {
        synchronized (values) {
            return values.stream().mapToLong(Long::longValue).toArray();
        }
    }
}








