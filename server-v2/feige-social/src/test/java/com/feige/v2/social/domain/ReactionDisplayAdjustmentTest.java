package com.feige.v2.social.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.Test;

class ReactionDisplayAdjustmentTest {
    private ReactionDisplayAdjustment adjustment(long delta) {
        return new ReactionDisplayAdjustment(7L, ReactionTargetType.CONTENT, PublicId.random(),
                delta, 1L, PublicId.random(), Instant.EPOCH);
    }

    @Test void displayTracksRealChangesAndClampsAtZero() {
        assertThat(adjustment(5).displayCount(3)).isEqualTo(8);
        assertThat(adjustment(5).displayCount(4)).isEqualTo(9);
        assertThat(adjustment(-5).displayCount(3)).isZero();
        assertThat(adjustment(-5).displayCount(8)).isEqualTo(3);
    }

    @Test void invalidCountsAndOverflowAreRejected() {
        assertThatThrownBy(() -> adjustment(0).displayCount(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> adjustment(Long.MAX_VALUE).displayCount(1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void nonForumTargetsAndInvalidScopeAreRejected() {
        assertThatThrownBy(() -> new ReactionDisplayAdjustment(7L, ReactionTargetType.LISTING,
                PublicId.random(), 0, 1, PublicId.random(), Instant.EPOCH)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReactionDisplayAdjustment(-1L, ReactionTargetType.CONTENT,
                PublicId.random(), 0, 1, PublicId.random(), Instant.EPOCH)).isInstanceOf(IllegalArgumentException.class);
    }
}
