package com.feige.v2.kernel.id;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 单调 UUIDv7 的并发与回拨判据（fullaudit-20261006 D-FA-095 的回归钉）。
 *
 * <p>2026-10-30 修：旧实现 get 后 set 不是原子操作——同毫秒并发会拿到相同 counter，
 * 两个 id 的 rand_a 相等，{@code ORDER BY id} 的创建序承诺落空。CAS 循环保证每个 id
 * 拿到同毫秒内唯一序号；系统时钟路径回拨时钳到已发出的最大毫秒。
 */
class PublicIdMonotonicTest {

    private static final long BASE_MS = 1_700_000_000_000L;

    @Test
    @DisplayName("同毫秒并发发号：counter 唯一（3200 < 4096，不触发跳毫秒）")
    void concurrentSameMillisecondIdsKeepUniqueCounters() throws Exception {
        int threads = 16;
        int perThread = 200;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<List<PublicId>>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    List<PublicId> ids = new ArrayList<>(perThread);
                    SecureRandom random = new SecureRandom();
                    for (int i = 0; i < perThread; i++) {
                        ids.add(PublicId.random(BASE_MS, random));
                    }
                    return ids;
                }));
            }
            start.countDown();
            Set<Long> mostSignificant = new HashSet<>();
            int total = 0;
            for (Future<List<PublicId>> future : futures) {
                for (PublicId id : future.get()) {
                    assertThat(mostSignificant.add(id.uuid().getMostSignificantBits()))
                            .as("同一毫秒的 UUIDv7 高位必须唯一（counter 不得被并发写回旧值）")
                            .isTrue();
                    total++;
                }
            }
            assertThat(total).isEqualTo(threads * perThread);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("系统时钟回拨：发号毫秒不回退，创建序仍然前进")
    void systemClockRollbackDoesNotRewindOrdering() {
        SecureRandom random = new SecureRandom();
        PublicId before = PublicId.randomAt(5_000_000_000L, random);
        PublicId afterRollback = PublicId.randomAt(1_000_000_000L, random);

        assertThat(afterRollback.createdAtMillis())
                .as("回拨后的毫秒取 max(now, 已发出的最大毫秒)，不许倒流")
                .isGreaterThanOrEqualTo(before.createdAtMillis());
        assertThat(PublicId.compare(before, afterRollback))
                .as("回拨后新 id 必须排在旧 id 之后（同一毫秒内按 counter 递增）")
                .isNegative();
    }
}
