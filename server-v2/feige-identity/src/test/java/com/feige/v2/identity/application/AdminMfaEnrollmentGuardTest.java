package com.feige.v2.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.Credential;
import com.feige.v2.identity.domain.LoginLockPolicy;
import com.feige.v2.identity.port.AccountRepository;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.identity.port.CredentialRepository;
import com.feige.v2.identity.port.LoginStateRepository;
import com.feige.v2.identity.port.OtpPort;
import com.feige.v2.identity.port.PasswordVerifier;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 管理员绑定 MFA 的口令二次证明：令牌被盗也不能绑攻击者的 TOTP。 */
@DisplayName("MFA 绑定前的口令证明")
class AdminMfaEnrollmentGuardTest {

    private static final Instant NOW = Instant.parse("2026-10-29T00:00:00Z");

    private final AccountRepository accounts = mock(AccountRepository.class);
    private final CredentialRepository credentials = mock(CredentialRepository.class);
    private final PasswordVerifier verifier = mock(PasswordVerifier.class);
    private final OtpPort otp = mock(OtpPort.class);
    private final AuditTrailPort audit = mock(AuditTrailPort.class);
    private final TimeProvider time = mock(TimeProvider.class);
    private final AdminMfaService service = new AdminMfaService(accounts, credentials, verifier, otp, audit, time,
            Duration.ofMinutes(10), LoginStateRepository.inMemory(), LoginLockPolicy.standard());

    private final PublicId accountId = PublicId.random();
    private final ActiveTenant actor = new ActiveTenant(accountId, 7L, 7L, ActorRole.SCHOOL_ADMIN, 1L, Set.of());

    @Test
    @DisplayName("当前口令错误：拒绝发放绑定票据，且不调用 OTP 生成")
    void wrongPasswordRefusesEnrollment() {
        wireAccount();
        when(verifier.matches("wrong-password", "digest")).thenReturn(false);

        assertThatThrownBy(() -> service.startEnrollment(actor, RequestContext.of("trace-mfa-guard"),
                "wrong-password"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.AUTH_INVALID_CREDENTIALS));
        verify(otp, never()).begin(any(), anyLong(), anyString(), any(), any());
    }

    @Test
    @DisplayName("当前口令正确：正常领取一次性绑定票据")
    void correctPasswordIssuesTicket() {
        wireAccount();
        when(verifier.matches("Passw0rd-2026", "digest")).thenReturn(true);
        when(otp.begin(eq(accountId), eq(7L), anyString(), eq(NOW), any()))
                .thenReturn(new OtpPort.Enrollment("mfa/" + accountId + "/x", "otpauth://totp/x",
                        NOW.plusSeconds(600)));

        AdminMfaService.EnrollmentView view = service.startEnrollment(actor,
                RequestContext.of("trace-mfa-guard"), "Passw0rd-2026");

        assertThat(view.provisioningUri()).isEqualTo("otpauth://totp/x");
    }

    private void wireAccount() {
        when(time.now()).thenReturn(NOW);
        Account admin = Account.register(accountId, PublicId.random(), 7L, "校级管理员", NOW);
        when(accounts.findById(accountId)).thenReturn(Optional.of(admin));
        when(credentials.findByAccountId(accountId)).thenReturn(Optional.of(Credential.issue(
                PublicId.random(), accountId, "admin", "digest", NOW)));
    }
}
