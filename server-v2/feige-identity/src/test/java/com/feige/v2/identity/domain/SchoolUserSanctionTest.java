package com.feige.v2.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.kernel.id.PublicId;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SchoolUserSanctionTest {

    private static final Instant NOW = Instant.parse("2026-11-30T04:00:00Z");
    private static final PublicId SUBJECT = PublicId.random();
    private static final PublicId OPERATOR = PublicId.random();

    @Test
    void overlappingSanctionsRemainEffectiveUntilEachOwnExpiryOrRevocation() {
        var first = sanction(Set.of(BusinessAction.FORUM_POST_NORMAL), NOW.minusSeconds(60),
                NOW.plusSeconds(60), null);
        var second = sanction(Set.of(BusinessAction.FORUM_POST_NORMAL, BusinessAction.DM_MESSAGE_SEND),
                NOW.minusSeconds(30), NOW.plusSeconds(300), null);
        var expired = sanction(Set.of(BusinessAction.FORUM_SEARCH), NOW.minusSeconds(120), NOW, null);
        var revoked = sanction(Set.of(BusinessAction.DM_OPEN), NOW.minusSeconds(120), null, NOW.minusSeconds(1));

        var effective = SchoolUserSanction.effectiveActions(List.of(first, second, expired, revoked), NOW);

        assertThat(effective).containsExactlyInAnyOrder(
                BusinessAction.FORUM_POST_NORMAL, BusinessAction.DM_MESSAGE_SEND);
        assertThat(first.activeAt(NOW)).isTrue();
        assertThat(second.activeAt(NOW)).isTrue();
        assertThat(expired.activeAt(NOW)).isFalse();
        assertThat(revoked.activeAt(NOW)).isFalse();
    }

    private static SchoolUserSanction sanction(Set<BusinessAction> actions, Instant startsAt,
            Instant endsAt, Instant revokedAt) {
        return new SchoolUserSanction(PublicId.random(), 51L, SUBJECT, actions, startsAt, endsAt,
                "公开理由", "仅限案件经办人查看的证据", "case-11d", OPERATOR, 1L,
                startsAt, revokedAt);
    }
}
