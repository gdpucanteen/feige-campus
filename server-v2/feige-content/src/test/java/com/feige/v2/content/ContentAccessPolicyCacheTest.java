package com.feige.v2.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.content.application.ContentAccessPolicy;
import com.feige.v2.content.domain.AccessPolicyEngine;
import com.feige.v2.content.domain.SchoolAccessPolicy;
import com.feige.v2.content.port.AccessPolicyRepository;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 策略快照缓存的两条承重事实：命中时不再查库；显式失效与 TTL 兜底都能让下一次读回到库里。
 * 缺任何一条，"策略变更后未失效"就会变成读不出来的线上事实。
 */
class ContentAccessPolicyCacheTest {

    private static final Instant T0 = Instant.parse("2026-10-30T00:00:00Z");

    @Test
    @DisplayName("同租户连续读取只查一次库；显式失效后重新读；TTL 到期也重新读")
    void cachesPerTenantUntilInvalidatedOrExpired() {
        CountingPolicyRepository repository = new CountingPolicyRepository();
        TimeProvider.MutableTimeProvider clock = TimeProvider.mutable(T0);
        ContentAccessPolicy policy = new ContentAccessPolicy(repository,
                new ContentFixtures.InMemoryAuthorPort(), new AccessPolicyEngine(), clock);

        assertThat(policy.policyOf(7L).mode()).isEqualTo(SchoolAccessPolicyMode.OFF);
        assertThat(repository.reads).as("首次读取必须查库").isEqualTo(1);

        policy.policyOf(7L);
        assertThat(repository.reads).as("第二次同租户读取命中快照，不再查库").isEqualTo(1);

        policy.policyOf(8L);
        assertThat(repository.reads).as("不同租户各自独立缓存").isEqualTo(2);

        policy.invalidatePolicy(7L);
        policy.policyOf(7L);
        assertThat(repository.reads).as("策略变更事件失效后必须重读").isEqualTo(3);

        clock.advance(Duration.ofSeconds(6));
        policy.policyOf(7L);
        assertThat(repository.reads).as("TTL 到期必须重读（事件丢失时的兜底上界）").isEqualTo(4);
    }

    private static final class CountingPolicyRepository implements AccessPolicyRepository {

        private int reads;

        @Override
        public Optional<SchoolAccessPolicy> findPolicy(long tenantId) {
            reads++;
            return Optional.of(new SchoolAccessPolicy(tenantId, SchoolAccessPolicyMode.OFF, 1L, T0));
        }
    }
}
