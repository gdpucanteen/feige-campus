package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy;
import com.feige.v2.commerce.port.LegacyContentOverdueActionPort;
import com.feige.v2.commerce.port.SecondhandLegacyNoticePolicyRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.Test;

class ApprovedLegacyContentOverdueActionTest {
    private static final long TENANT = 90123L;
    private static final Instant LOCK_REQUESTED_AT = Instant.parse("2026-12-07T00:00:00Z");

    @Test
    void approvalExpiryWhileWaitingForPolicyLockBlocksFinalAction() {
        var policies = mock(SecondhandLegacyNoticePolicyRepository.class);
        var actions = mock(LegacyContentOverdueActionPort.class);
        var time = TimeProvider.mutable(LOCK_REQUESTED_AT);
        var policy = new SecondhandLegacyNoticePolicy(true, 168, 3, 30,
                SecondhandLegacyNoticePolicy.OverdueAction.SOFT_DELETE);
        var request = request(LOCK_REQUESTED_AT.minus(Duration.ofDays(30)), LOCK_REQUESTED_AT);
        when(policies.lockForOverdueAction(TENANT)).thenAnswer(invocation -> {
            // Simulate waiting on a concurrent policy transaction until after the approval expires.
            time.advance(Duration.ofSeconds(2));
            return Optional.of(new SecondhandLegacyNoticePolicyRepository.Snapshot(policy, 7));
        });
        when(policies.hasActiveSoftDeleteApproval(TENANT, 7, LOCK_REQUESTED_AT.plusSeconds(2)))
                .thenReturn(false);
        var service = new ApprovedLegacyContentOverdueAction(policies, actions, UnitOfWork.passthrough(), time);

        assertThat(service.apply(request)).isFalse();
        verify(policies).hasActiveSoftDeleteApproval(TENANT, 7, LOCK_REQUESTED_AT.plusSeconds(2));
        verify(actions, never()).apply(any());
    }

    @Test
    void actionReceivesCurrentTimeAfterLockAndRevalidatesDeadline() {
        var policies = mock(SecondhandLegacyNoticePolicyRepository.class);
        var actions = mock(LegacyContentOverdueActionPort.class);
        var time = TimeProvider.mutable(LOCK_REQUESTED_AT);
        var policy = new SecondhandLegacyNoticePolicy(true, 168, 3, 30,
                SecondhandLegacyNoticePolicy.OverdueAction.SOFT_DELETE);
        var request = request(LOCK_REQUESTED_AT.minus(Duration.ofDays(30)), LOCK_REQUESTED_AT);
        when(policies.lockForOverdueAction(TENANT)).thenAnswer(invocation -> {
            time.advance(Duration.ofSeconds(2));
            return Optional.of(new SecondhandLegacyNoticePolicyRepository.Snapshot(policy, 7));
        });
        when(policies.hasActiveSoftDeleteApproval(TENANT, 7, LOCK_REQUESTED_AT.plusSeconds(2)))
                .thenReturn(true);
        when(actions.apply(any())).thenReturn(true);
        var service = new ApprovedLegacyContentOverdueAction(policies, actions, UnitOfWork.passthrough(), time);

        assertThat(service.apply(request)).isTrue();
        var captor = org.mockito.ArgumentCaptor.forClass(LegacyContentOverdueActionPort.Request.class);
        verify(actions).apply(captor.capture());
        assertThat(captor.getValue().actedAt()).isEqualTo(LOCK_REQUESTED_AT.plusSeconds(2));
        assertThat(captor.getValue().responseDeadline()).isEqualTo(LOCK_REQUESTED_AT);
    }

    private static LegacyContentOverdueActionPort.Request request(Instant firstNotice, Instant deadline) {
        return new LegacyContentOverdueActionPort.Request(
                LegacyContentOverdueActionPort.ContentFamily.FORUM_COMMENT,
                TENANT, PublicId.random(), firstNotice, deadline, LOCK_REQUESTED_AT,
                PublicId.random(), 7);
    }
}
