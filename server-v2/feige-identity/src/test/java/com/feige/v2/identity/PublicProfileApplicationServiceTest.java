package com.feige.v2.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.feige.v2.contracts.access.ActionDecision;
import com.feige.v2.contracts.access.ActionDecisionPort;
import com.feige.v2.contracts.access.ActionRequest;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.PublicProfileApplicationService;
import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.IdentityPolicy;
import com.feige.v2.identity.port.AccountRepository;
import com.feige.v2.identity.port.IdempotentRequestLog;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class PublicProfileApplicationServiceTest {
    private static final Instant NOW = Instant.parse("2026-11-29T10:00:00Z");
    private static final PublicId OWNER = PublicId.parse("01991306-7c39-7000-8000-000000000001");
    private static final PublicId CREDENTIAL = PublicId.parse("01991306-7c39-7000-8000-000000000002");
    private final AccountRepository accounts = mock(AccountRepository.class);
    private final IdempotentRequestLog idempotency = mock(IdempotentRequestLog.class);
    private final ActionDecisionPort actions = mock(ActionDecisionPort.class);
    private final PublicProfileApplicationService service = new PublicProfileApplicationService(accounts,
            idempotency, actions, TimeProvider.fixed(NOW), UnitOfWork.passthrough());
    private final Account account = Account.register(OWNER, CREDENTIAL, 1001L, "原昵称", NOW);

    PublicProfileApplicationServiceTest() {
        when(actions.decide(any(ActionRequest.class))).thenAnswer(call -> {
            ActionRequest request = call.getArgument(0);
            return new ActionDecision(request.action().key, ActionDecision.Outcome.CONTINUE,
                    BusinessAction.Baseline.CONDITIONAL, 12);
        });
    }

    @Test
    void editsOnlyOwnDisplayNameWithVersionedSameSchoolCas() {
        when(accounts.findById(OWNER)).thenReturn(Optional.of(account));
        when(idempotency.tryReserve(any(), any(), eq(NOW))).thenReturn(true);
        when(accounts.update(any(Account.class), eq(1L))).thenAnswer(call -> call.getArgument(0));

        var result = service.update(ActiveTenant.of(1001L, OWNER), new PublicProfileApplicationService.Update(
                "新昵称", 1L, com.feige.v2.contracts.idempotency.IdempotencyKey.of("profile-edit-0001")));

        assertThat(result.displayName()).isEqualTo("新昵称");
        assertThat(result.version()).isEqualTo(2L);
        verify(accounts).update(any(Account.class), eq(1L));
        verify(idempotency).complete(any(), any(), any(), eq(NOW));
        verify(actions).require(eq(ActiveTenant.of(1001L, OWNER)), eq(null), eq(null),
                eq(BusinessAction.PROFILE_PUBLIC_EDIT));
    }

    @Test
    void replaysCompletedRequestAndRejectsSameKeyWithChangedBody() {
        when(accounts.findById(OWNER)).thenReturn(Optional.of(account));
        String key = com.feige.v2.contracts.idempotency.IdempotencyKey.of("profile-edit-0004")
                .scopedTo(OWNER, BusinessAction.PROFILE_PUBLIC_EDIT.key);
        String fingerprint;
        try {
            fingerprint = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest("1\n回放昵称".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        when(idempotency.find(key)).thenReturn(Optional.of(new IdempotentRequestLog.RecordedResult(
                fingerprint, "2:" + java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString("回放昵称".getBytes(java.nio.charset.StandardCharsets.UTF_8)), NOW)));

        var result = service.update(ActiveTenant.of(1001L, OWNER), new PublicProfileApplicationService.Update(
                "回放昵称", 1L, com.feige.v2.contracts.idempotency.IdempotencyKey.of("profile-edit-0004")));

        assertThat(result.displayName()).isEqualTo("回放昵称");
        verify(accounts, never()).update(any(), anyLong());
        assertThatThrownBy(() -> service.update(ActiveTenant.of(1001L, OWNER),
                new PublicProfileApplicationService.Update("另一个昵称", 1L,
                        com.feige.v2.contracts.idempotency.IdempotencyKey.of("profile-edit-0004"))))
                .isInstanceOf(V2Exception.class).extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.IDEMPOTENT_KEY_REUSED);
    }

    @Test
    void schoolActionDenialPreventsReservationAndAccountMutation() {
        when(accounts.findById(OWNER)).thenReturn(Optional.of(account));
        ActionDecisionPort deny = request -> new ActionDecision(request.action().key,
                ActionDecision.Outcome.DENIED, BusinessAction.Baseline.CONDITIONAL, 13L);
        var deniedService = new PublicProfileApplicationService(accounts, idempotency, deny,
                TimeProvider.fixed(NOW), UnitOfWork.passthrough());

        assertThatThrownBy(() -> deniedService.update(ActiveTenant.of(1001L, OWNER),
                new PublicProfileApplicationService.Update("被拒绝昵称", 1L,
                        com.feige.v2.contracts.idempotency.IdempotencyKey.of("profile-edit-deny-01"))))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
        verify(idempotency, never()).tryReserve(any(), any(), any());
        verify(accounts, never()).update(any(), anyLong());
    }

    @Test
    void rejectsCrossSchoolAndStaleVersionBeforeMutation() {
        when(accounts.findById(OWNER)).thenReturn(Optional.of(account));
        assertThatThrownBy(() -> service.update(ActiveTenant.of(1002L, OWNER),
                new PublicProfileApplicationService.Update("跨校", 1L,
                        com.feige.v2.contracts.idempotency.IdempotencyKey.of("profile-edit-0002"))))
                .isInstanceOf(V2Exception.class).extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
        assertThatThrownBy(() -> service.update(ActiveTenant.of(1001L, OWNER),
                new PublicProfileApplicationService.Update("旧版本", 2L,
                        com.feige.v2.contracts.idempotency.IdempotencyKey.of("profile-edit-0003"))))
                .isInstanceOf(V2Exception.class).extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        verify(accounts, never()).update(any(), anyLong());
    }
}
