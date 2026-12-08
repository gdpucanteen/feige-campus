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
    @Test
    void warmedDetailRequiresCurrentSchoolDecisionOnEveryRead() {
        var world = new ContentFixtures.World();
        var author = com.feige.v2.kernel.id.PublicId.random();
        var viewer = ContentFixtures.viewer(com.feige.v2.kernel.id.PublicId.random(),
                com.feige.v2.contracts.tenant.ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A);
        var id = world.publishPublished(author, viewer.verification(), ContentFixtures.SCHOOL_A, false,
                com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility.PUBLIC, "缓存中的正文");
        assertThat(world.outlets.detail(viewer, id).body().allowed()).isTrue();
        world.outlets.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().key, com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED,
                request.action().verified, 9));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> world.outlets.detail(viewer, id))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
    }

    private static final Instant T0 = Instant.parse("2026-10-30T00:00:00Z");

    @Test
    void newReaderPolicyVersionRefreshesAnAlreadyWarmReplica() {
        var world = new ContentFixtures.World();
        var post = world.publishVerifiedAuthorPost(com.feige.v2.kernel.id.PublicId.random(), false,
                com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility.PUBLIC);
        var reader = com.feige.v2.kernel.id.PublicId.random();
        var school = ContentFixtures.SCHOOL_A;
        world.policies.set(school, SchoolAccessPolicyMode.OFF);
        var before = new com.feige.v2.contracts.access.ViewerAccess(reader,
                com.feige.v2.contracts.tenant.ActorRole.STUDENT, school,
                com.feige.v2.contracts.access.VerificationStatus.UNVERIFIED, null,
                world.policies.findPolicy(school).orElseThrow().policyVersion());
        assertThat(world.outlets.detail(before, post).body().allowed()).isTrue();
        world.policies.set(school, SchoolAccessPolicyMode.VERIFIED_ONLY);
        var after = new com.feige.v2.contracts.access.ViewerAccess(reader, before.role(), school,
                before.verification(), null, world.policies.findPolicy(school).orElseThrow().policyVersion());
        assertThat(world.outlets.detail(after, post).body().allowed()).isFalse();
    }

    @Test
    @DisplayName("同租户连续读取只查一次库；显式失效后重新读；TTL 到期也重新读")
    void cachesPerTenantUntilInvalidatedOrExpired() {
        CountingPolicyRepository repository = new CountingPolicyRepository();
        TimeProvider.MutableTimeProvider clock = TimeProvider.mutable(T0);
        ContentAccessPolicy policy = new ContentAccessPolicy(repository,
                new ContentFixtures.InMemoryAuthorPort(), new AccessPolicyEngine(), clock);

        var viewer = com.feige.v2.contracts.access.ViewerAccess.anonymous(7L, 1L);
        assertThat(policy.policyOf(7L, viewer).mode()).isEqualTo(SchoolAccessPolicyMode.OFF);
        assertThat(repository.reads).as("首次读取必须查库").isEqualTo(1);

        policy.policyOf(7L, viewer);
        assertThat(repository.reads).as("第二次同租户读取命中快照，不再查库").isEqualTo(1);

        policy.policyOf(8L);
        assertThat(repository.reads).as("不同租户各自独立缓存").isEqualTo(2);

        policy.invalidatePolicy(7L);
        policy.policyOf(7L, viewer);
        assertThat(repository.reads).as("策略变更事件失效后必须重读").isEqualTo(3);

        clock.advance(Duration.ofSeconds(6));
        policy.policyOf(7L, viewer);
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
