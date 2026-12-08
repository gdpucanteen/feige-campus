package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;

import com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy;
import com.feige.v2.commerce.port.SecondhandLegacyNoticePolicyRepository;
import com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.Test;

class SecondhandLegacyPolicyApprovalServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");
    private static final long TENANT = 101L;

    @Test
    void requestsCurrentSoftDeleteRevisionAndDoesNotAllowSelfApproval() {
        var repository = mock(SecondhandLegacyPolicyApprovalRepository.class);
        var policyRepository = mock(SecondhandLegacyNoticePolicyRepository.class);
        var policy = new SecondhandLegacyNoticePolicy(true, 168, 3, 30,
                SecondhandLegacyNoticePolicy.OverdueAction.SOFT_DELETE);
        when(policyRepository.lockForApprovalRequest(TENANT))
                .thenReturn(Optional.of(new SecondhandLegacyNoticePolicyRepository.Snapshot(policy, 8)));
        when(repository.hasPending(TENANT, 8, NOW)).thenReturn(false);
        when(repository.findByIdempotency(any(Long.class), any(PublicId.class),
                org.mockito.ArgumentMatchers.anyString())).thenReturn(Optional.empty());
        when(repository.findByDecisionIdempotency(any(Long.class), any(PublicId.class),
                org.mockito.ArgumentMatchers.anyString())).thenReturn(Optional.empty());
        when(repository.insert(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var service = new SecondhandLegacyPolicyApprovalService(repository,
                new SecondhandLegacyNoticePolicyService(policyRepository), UnitOfWork.passthrough(),
                TimeProvider.fixed(NOW));
        var requester = admin(PublicId.random());
        var created = service.request(requester, 8, "启用历史匿名内容软删除", "request_key_001");
        when(repository.findForUpdate(TENANT, created.id())).thenReturn(Optional.of(created));

        assertThat(created.policyRevision()).isEqualTo(8);
        assertThat(created.expiresAt()).isEqualTo(NOW.plusSeconds(30L * 86_400L));
        assertThatThrownBy(() -> service.decide(requester, created.id(),
                SecondhandLegacyPolicyApprovalRepository.Decision.APPROVE, "独立复核理由", "decision_key_01"))
                .hasMessageContaining("不能审批自己的");
        verify(repository, never()).decide(any(Long.class), any(), any(Long.class), any(), any(), any(), any(), any());
    }

    @Test
    void approvalIsRejectedWhenPolicyRevisionHasChanged() {
        var repository = mock(SecondhandLegacyPolicyApprovalRepository.class);
        var policyRepository = mock(SecondhandLegacyNoticePolicyRepository.class);
        var softDelete = new SecondhandLegacyNoticePolicy(true, 168, 3, 30,
                SecondhandLegacyNoticePolicy.OverdueAction.SOFT_DELETE);
        var request = new SecondhandLegacyPolicyApprovalRepository.Approval(PublicId.random(), TENANT, 8,
                PublicId.random(), "申请历史内容保留策略审批", "key-hash", "fingerprint",
                NOW.minusSeconds(60), NOW.plusSeconds(3600),
                SecondhandLegacyPolicyApprovalRepository.State.PENDING, null, null, null, null, 0);
        when(repository.findForUpdate(TENANT, request.id())).thenReturn(Optional.of(request));
        when(repository.findByDecisionIdempotency(any(Long.class), any(PublicId.class),
                org.mockito.ArgumentMatchers.anyString())).thenReturn(Optional.empty());
        when(policyRepository.find(TENANT)).thenReturn(Optional.of(
                new SecondhandLegacyNoticePolicyRepository.Snapshot(softDelete, 9)));
        var service = new SecondhandLegacyPolicyApprovalService(repository,
                new SecondhandLegacyNoticePolicyService(policyRepository), UnitOfWork.passthrough(),
                TimeProvider.fixed(NOW));

        assertThatThrownBy(() -> service.decide(admin(PublicId.random()), request.id(),
                SecondhandLegacyPolicyApprovalRepository.Decision.APPROVE, "复核当前策略版本", "decision_key_02"))
                .hasMessageContaining("策略已变更");
        verify(repository, never()).decide(any(Long.class), any(), any(Long.class), any(), any(), any(), any(), any());
    }

    @Test
    void sameDecisionKeyReplaysTheCommittedDecision() {
        var repository = mock(SecondhandLegacyPolicyApprovalRepository.class);
        var policyRepository = mock(SecondhandLegacyNoticePolicyRepository.class);
        var actorId = PublicId.random();
        var requesterId = PublicId.random();
        var approvalId = PublicId.random();
        var approval = new SecondhandLegacyPolicyApprovalRepository.Approval(approvalId, TENANT, 8,
                requesterId, "申请历史匿名内容保留策略审批", "request-key", "request-fingerprint",
                NOW.minusSeconds(60), NOW.plusSeconds(3600), SecondhandLegacyPolicyApprovalRepository.State.PENDING,
                null, null, null, null, 0);
        var approved = new SecondhandLegacyPolicyApprovalRepository.Approval(approvalId, TENANT, 8,
                requesterId, approval.requestReason(), approval.requestKeyHash(), approval.requestFingerprint(),
                approval.requestedAt(), approval.expiresAt(), SecondhandLegacyPolicyApprovalRepository.State.APPROVED,
                actorId, "独立复核理由", NOW, NOW.plusSeconds(90L * 86_400L), 1);
        var policy = new SecondhandLegacyNoticePolicy(true, 168, 3, 30,
                SecondhandLegacyNoticePolicy.OverdueAction.SOFT_DELETE);
        when(repository.findForUpdate(TENANT, approvalId)).thenReturn(Optional.of(approval), Optional.of(approved));
        when(repository.findByDecisionIdempotency(TENANT, actorId, hash("decision_key_03")))
                .thenReturn(Optional.empty(), Optional.of(new SecondhandLegacyPolicyApprovalRepository.DecisionReplay(
                        approvalId, hash(approvalId.value() + "\nAPPROVE\n独立复核理由"))));
        when(policyRepository.find(TENANT)).thenReturn(Optional.of(
                new SecondhandLegacyNoticePolicyRepository.Snapshot(policy, 8)));
        when(repository.decideIdempotently(any(Long.class), any(), any(Long.class), any(), any(), any(), any(),
                any(), any(), any())).thenReturn(true);
        when(repository.find(TENANT, approvalId)).thenReturn(Optional.of(approved));
        var service = new SecondhandLegacyPolicyApprovalService(repository,
                new SecondhandLegacyNoticePolicyService(policyRepository), UnitOfWork.passthrough(),
                TimeProvider.fixed(NOW));
        var reviewer = admin(actorId);

        assertThat(service.decide(reviewer, approvalId, SecondhandLegacyPolicyApprovalRepository.Decision.APPROVE,
                "独立复核理由", "decision_key_03")).isEqualTo(approved);
        assertThat(service.decide(reviewer, approvalId, SecondhandLegacyPolicyApprovalRepository.Decision.APPROVE,
                "独立复核理由", "decision_key_03")).isEqualTo(approved);
        verify(repository).decideIdempotently(any(Long.class), any(), any(Long.class), any(), any(), any(), any(),
                any(), eq(hash("decision_key_03")), eq(hash(approvalId.value() + "\nAPPROVE\n独立复核理由")));
    }

    @Test
    void decisionKeyCannotBeReusedForAnotherApprovalOrDecisionPayload() {
        var repository = mock(SecondhandLegacyPolicyApprovalRepository.class);
        var policyRepository = mock(SecondhandLegacyNoticePolicyRepository.class);
        var actorId = PublicId.random();
        var approvalId = PublicId.random();
        var current = new SecondhandLegacyPolicyApprovalRepository.Approval(approvalId, TENANT, 8,
                PublicId.random(), "申请历史匿名内容保留策略审批", "request-key", "request-fingerprint",
                NOW.minusSeconds(60), NOW.plusSeconds(3600), SecondhandLegacyPolicyApprovalRepository.State.PENDING,
                null, null, null, null, 0);
        when(repository.findForUpdate(TENANT, approvalId)).thenReturn(Optional.of(current));
        when(repository.findByDecisionIdempotency(TENANT, actorId, hash("decision_key_04")))
                .thenReturn(Optional.of(new SecondhandLegacyPolicyApprovalRepository.DecisionReplay(
                        PublicId.random(), "different-fingerprint")));
        var service = new SecondhandLegacyPolicyApprovalService(repository,
                new SecondhandLegacyNoticePolicyService(policyRepository), UnitOfWork.passthrough(),
                TimeProvider.fixed(NOW));

        assertThatThrownBy(() -> service.decide(admin(actorId), approvalId,
                SecondhandLegacyPolicyApprovalRepository.Decision.APPROVE, "批准理由", "decision_key_04"))
                .hasMessageContaining("不能用于不同的审批决定");
        verify(repository, never()).decideIdempotently(any(Long.class), any(), any(Long.class), any(), any(), any(),
                any(), any(), any(), any());
    }

    private static ActiveTenant admin(PublicId actor) {
        return new ActiveTenant(actor, TENANT, TENANT, ActorRole.SCHOOL_ADMIN, 1L, java.util.Set.of());
    }

    private static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
