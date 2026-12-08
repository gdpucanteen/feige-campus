package com.feige.v2.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.contracts.access.ActionRequest;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.SchoolUserSanctionService;
import com.feige.v2.identity.port.SchoolUserSanctionRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class SchoolUserSanctionServiceTest {

    @Test
    void oneRequestScopeLoadsAllCurrentSanctionsOnceAndDoesNotLeakAcrossActors() {
        var now = Instant.parse("2026-11-30T04:00:00Z");
        var subject = PublicId.random();
        var reads = new AtomicInteger();
        SchoolUserSanctionRepository repository = (school, account, at) -> {
            reads.incrementAndGet();
            assertThat(school).isEqualTo(51L);
            assertThat(account).isEqualTo(subject);
            assertThat(at).isEqualTo(now);
            return Set.of(BusinessAction.FORUM_POST_NORMAL, BusinessAction.DM_MESSAGE_SEND);
        };
        TimeProvider clock = () -> now;
        var service = new SchoolUserSanctionService(repository, clock);
        var actor = ActiveTenant.of(51L, subject);
        var pageRestriction = service.forRequestScope(actor);

        assertThat(pageRestriction.denied(new ActionRequest(actor, BusinessAction.FORUM_POST_NORMAL, null, null))).isTrue();
        assertThat(pageRestriction.denialOutcome(new ActionRequest(actor, BusinessAction.FORUM_POST_NORMAL, null, null)))
                .isEqualTo(com.feige.v2.contracts.access.ActionDecision.Outcome.USER_SANCTION_DENIED);
        assertThat(pageRestriction.denied(new ActionRequest(actor, BusinessAction.DM_MESSAGE_SEND, null, null))).isTrue();
        assertThat(pageRestriction.denied(new ActionRequest(actor, BusinessAction.FORUM_SEARCH, null, null))).isFalse();
        assertThat(service.denialOutcome(new ActionRequest(actor, BusinessAction.FORUM_POST_NORMAL, null, null)))
                .isEqualTo(com.feige.v2.contracts.access.ActionDecision.Outcome.USER_SANCTION_DENIED);
        var otherActor = ActiveTenant.of(51L, PublicId.random());
        assertThat(pageRestriction.denied(new ActionRequest(otherActor, BusinessAction.DM_MESSAGE_SEND, null, null))).isFalse();
        assertThat(reads).hasValue(1);
    }

}
