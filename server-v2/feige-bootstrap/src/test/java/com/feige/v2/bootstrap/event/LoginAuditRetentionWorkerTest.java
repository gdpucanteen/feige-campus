package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.feige.v2.identity.port.LoginAuditPort;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@link LoginAuditRetentionWorker}：保留期 cutoff、分批循环、失败旁路语义。 */
@DisplayName("登录审计保留期清理 worker")
class LoginAuditRetentionWorkerTest {

    private static final Instant NOW = Instant.parse("2026-10-18T00:00:00Z");

    @Test
    @DisplayName("按 retention-days 计算 cutoff，分批清到不足一批为止")
    void purgesInBatchesUntilDrained() {
        RecordingPort port = new RecordingPort(List.of(2, 2, 1));
        LoginAuditRetentionWorker worker = new LoginAuditRetentionWorker(port, TimeProvider.fixed(NOW), 180, 2);

        assertThat(worker.purgeExpired(NOW)).isEqualTo(5);

        Instant expectedCutoff = NOW.minus(Duration.ofDays(180));
        assertThat(port.cutoffs).hasSize(3).allSatisfy(cutoff -> assertThat(cutoff).isEqualTo(expectedCutoff));
        assertThat(port.limits).containsExactly(2, 2, 2);
    }

    @Test
    @DisplayName("单轮有上限：攒批只会循环有限次，不会因脏数据无限循环")
    void stopsWhenBatchKeepsReturningFull() {
        RecordingPort port = new RecordingPort(List.of());
        port.alwaysFull = 1000;
        LoginAuditRetentionWorker worker = new LoginAuditRetentionWorker(port, TimeProvider.fixed(NOW), 180, 1000);

        assertThat(worker.purgeExpired(NOW)).isEqualTo(50_000);
        assertThat(port.calls).isEqualTo(50);
    }

    @Test
    @DisplayName("清理失败只记 ERROR，不向调度线程抛出（旁路卫生动作）")
    void failureIsSwallowedByScheduledEntryPoint() {
        LoginAuditPort failing = new RecordingPort(List.of()) {
            @Override
            public int purgeBefore(Instant cutoff, int limit) {
                throw new IllegalStateException("db down");
            }
        };
        LoginAuditRetentionWorker worker =
                new LoginAuditRetentionWorker(failing, TimeProvider.fixed(NOW), 180, 1000);

        assertThatCode(worker::purgeExpiredLoginAudit).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("配置边界：保留天数必须 >=1、批量必须 1~10000（配错在装配期响，不是首轮清理才炸）")
    void rejectsIllegalConfiguration() {
        assertThatThrownBy(() -> new LoginAuditRetentionWorker(new RecordingPort(List.of()),
                TimeProvider.fixed(NOW), 0, 100)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LoginAuditRetentionWorker(new RecordingPort(List.of()),
                TimeProvider.fixed(NOW), 180, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LoginAuditRetentionWorker(new RecordingPort(List.of()),
                TimeProvider.fixed(NOW), 180, 10_001)).isInstanceOf(IllegalArgumentException.class);
    }

    /** 可编排每批返回值的端口替身；返回列表耗尽后按 0 结束。 */
    private static class RecordingPort implements LoginAuditPort {
        private final List<Integer> planned;
        final List<Instant> cutoffs = new ArrayList<>();
        final List<Integer> limits = new ArrayList<>();
        int calls;
        int alwaysFull;

        RecordingPort(List<Integer> planned) {
            this.planned = new ArrayList<>(planned);
        }

        @Override
        public int purgeBefore(Instant cutoff, int limit) {
            calls++;
            cutoffs.add(cutoff);
            limits.add(limit);
            if (alwaysFull > 0) {
                return limit;
            }
            return calls <= planned.size() ? planned.get(calls - 1) : 0;
        }

        @Override
        public void record(LoginAuditEntry entry) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean hasPriorSuccessfulLogin(PublicId accountId, String deviceFingerprint, String ipPrefix) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean hasPriorDeviceLogin(PublicId accountId, String deviceFingerprint) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean hasPriorIpLogin(PublicId accountId, String ipPrefix) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CursorPage<LoginAuditEntry> list(PublicId cursor, int limit, Long tenantId,
                                                Boolean successFilter, boolean anomalyOnly, PublicId accountIdFilter) {
            throw new UnsupportedOperationException();
        }
    }
}
