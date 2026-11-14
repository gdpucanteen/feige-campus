package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.ImRetentionPolicyPort;
import com.feige.v2.social.port.ImRetentionPort;
import org.junit.jupiter.api.Test;

/**
 * {@link ImRetentionDestroyWorker}：保留天数与销毁开关必须逐租户取自策略端口。
 *
 * <p>钉住的回归点（V-63）：worker 曾把 90 天写死、且忽略销毁开关，
 * 管理端把设置改成 30 天或关掉销毁都不会改变清理行为。
 */
class ImRetentionDestroyWorkerTest {

    private static final long SCHOOL_30_DAYS = 5101L;
    private static final long SCHOOL_DESTROY_OFF = 5102L;
    private static final long SCHOOL_DEFAULT = 5103L;
    private static final long SCHOOL_POLICY_FAILS = 5104L;

    @Test
    void usesEachTenantsConfiguredRetentionDaysAsCutoff() {
        FakeRetention retention = new FakeRetention(List.of(SCHOOL_30_DAYS, SCHOOL_DEFAULT));
        FakePolicies policies = new FakePolicies()
                .with(SCHOOL_30_DAYS, new ImRetentionPolicyPort.Policy(30, true));
        ImRetentionDestroyWorker worker = new ImRetentionDestroyWorker(retention, policies, PublicId.random());

        worker.destroyExpiredMessages();

        Instant now = retention.observedNow;
        assertThat(retention.cutoffs.get(SCHOOL_30_DAYS))
                .isEqualTo(now.minus(Duration.ofDays(30)));
        assertThat(retention.cutoffs.get(SCHOOL_DEFAULT))
                .isEqualTo(now.minus(Duration.ofDays(90)));
        assertThat(retention.destroyCalls).containsExactly(SCHOOL_30_DAYS, SCHOOL_DEFAULT);
    }

    @Test
    void skipsTenantWhoseDestructionIsDisabled() {
        FakeRetention retention = new FakeRetention(List.of(SCHOOL_DESTROY_OFF));
        FakePolicies policies = new FakePolicies()
                .with(SCHOOL_DESTROY_OFF, new ImRetentionPolicyPort.Policy(30, false));
        ImRetentionDestroyWorker worker = new ImRetentionDestroyWorker(retention, policies, PublicId.random());

        worker.destroyExpiredMessages();

        assertThat(retention.cutoffs).doesNotContainKey(SCHOOL_DESTROY_OFF);
        assertThat(retention.destroyCalls).isEmpty();
    }

    @Test
    void policyReadFailureIsIsolatedPerTenantAndNeverFallsBackToNinetyDays() {
        FakeRetention retention = new FakeRetention(List.of(SCHOOL_POLICY_FAILS, SCHOOL_30_DAYS));
        FakePolicies policies = new FakePolicies()
                .with(SCHOOL_30_DAYS, new ImRetentionPolicyPort.Policy(30, true))
                .failingFor(SCHOOL_POLICY_FAILS);
        ImRetentionDestroyWorker worker = new ImRetentionDestroyWorker(retention, policies, PublicId.random());

        worker.destroyExpiredMessages();

        assertThat(retention.cutoffs).doesNotContainKey(SCHOOL_POLICY_FAILS);
        assertThat(retention.cutoffs.get(SCHOOL_30_DAYS))
                .isEqualTo(retention.observedNow.minus(Duration.ofDays(30)));
        assertThat(retention.destroyCalls).containsExactly(SCHOOL_30_DAYS);
    }

    private static final class FakePolicies implements ImRetentionPolicyPort {

        private final java.util.Map<Long, Policy> byTenant = new java.util.HashMap<>();
        private long failingTenant = -1L;

        FakePolicies with(long tenantId, Policy policy) {
            byTenant.put(tenantId, policy);
            return this;
        }

        FakePolicies failingFor(long tenantId) {
            failingTenant = tenantId;
            return this;
        }

        @Override
        public Policy policyFor(long tenantId) {
            if (tenantId == failingTenant) {
                throw new IllegalStateException("settings store unavailable");
            }
            return byTenant.getOrDefault(tenantId, Policy.DEFAULT);
        }
    }

    private static final class FakeRetention implements ImRetentionPort {

        private final List<Long> tenants;
        private final java.util.Map<Long, Instant> cutoffs = new java.util.HashMap<>();
        private final List<Long> destroyCalls = new ArrayList<>();
        private final java.util.Set<Long> served = new java.util.LinkedHashSet<>();
        private Instant observedNow = Instant.MIN;

        FakeRetention(List<Long> tenants) {
            this.tenants = tenants;
        }

        @Override
        public List<Long> tenantsWithExpired(Instant now) {
            observedNow = now;
            return tenants;
        }

        @Override
        public RetentionBatch findExpiredBatch(long tenantId, Instant cutoff, int limit) {
            cutoffs.put(tenantId, cutoff);
            // 只给一批：第二批起返回空批次，循环按"无到期即结束"收尾（与真实端口的幂等语义一致）。
            if (!served.add(tenantId)) {
                return new RetentionBatch(tenantId, List.of());
            }
            return new RetentionBatch(tenantId, List.of(new ExpiredMessage(PublicId.random(), PublicId.random(), null)));
        }

        @Override
        public int destroyBatch(RetentionBatch batch, Instant destroyedAt, String batchNo) {
            destroyCalls.add(batch.tenantId());
            return 1;
        }
    }
}
