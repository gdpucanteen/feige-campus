package com.feige.v2.social.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.port.CommentRepository;
import com.feige.v2.social.port.ContentAccessQueryPort;
import com.feige.v2.social.port.ReactionDisplayAdjustmentRepository;
import com.feige.v2.social.port.ReactionRepository;
import org.junit.jupiter.api.Test;

class ReactionDisplayAdjustmentApplicationServiceTest {
    private static final long TENANT = 19L;
    private static final PublicId TARGET = PublicId.random();
    private static final PublicId ADMIN = PublicId.random();

    @Test
    void successfulCorrectionEmitsOnlyLowCardinalityTargetAndOutcome() {
        var adjustments = mock(ReactionDisplayAdjustmentRepository.class);
        var reactions = mock(ReactionRepository.class);
        var comments = mock(CommentRepository.class);
        var contents = mock(ContentAccessQueryPort.class);
        var metrics = mock(V2Metrics.class);
        when(contents.tenantOf(TARGET)).thenReturn(Optional.of(TENANT));
        when(adjustments.find(TENANT, ReactionTargetType.CONTENT, TARGET)).thenReturn(Optional.empty());
        when(reactions.publicCount(TENANT, TARGET, ReactionTargetType.CONTENT)).thenReturn(5L);
        var service = new ReactionDisplayAdjustmentApplicationService(adjustments, reactions, comments, contents,
                UnitOfWork.passthrough(), TimeProvider.fixed(java.time.Instant.EPOCH));
        service.setMetrics(metrics);
        var ctx = new SocialCommandContext(new ActiveTenant(ADMIN, TENANT, TENANT, ActorRole.SCHOOL_ADMIN, 1L, null),
                VerificationStatus.VERIFIED, TENANT, IdempotencyKey.of("adjust-test-key"), 1L, "trace");

        var view = service.adjust(ctx, ReactionTargetType.CONTENT, TARGET, 3L, 0L);

        assertThat(view.actualReactionCount()).isEqualTo(5L);
        assertThat(view.reactionCount()).isEqualTo(8L);
        verify(adjustments).save(any(), eq(0L));
        verify(metrics).reactionDisplayAdjustment("CONTENT", "success");
    }
}
