package com.feige.v2.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.stubbing.Answer;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.HighRiskAction;
import com.feige.v2.identity.domain.LoginLockPolicy;
import com.feige.v2.identity.port.AccountRepository;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.identity.port.CredentialRepository;
import com.feige.v2.identity.port.LoginStateRepository;
import com.feige.v2.identity.port.OtpPort;
import com.feige.v2.identity.port.PasswordVerifier;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 管理员二次因子的失败预算（fullaudit-20261006 D-FA-021）：
 * 6 位 TOTP 是在线可爆破空间，requireSecondFactor 又是角色授予/凭据重置/会话清空等
 * 高风险动作的唯一 MFA 闸——没有尝试上限等于给持有管理员会话的攻击者无限重试预算。
 * 修复口径与登录口令完全一致：失败计数落 {@code principal_login_state}（多实例共享、
 * 重启不归零），连续 5 次锁 15 分钟；锁定预检直接短路，不再消耗验码调用。
 */
class AdminMfaSecondFactorThrottleTest {

    private static final Instant NOW = Instant.parse("2026-10-06T08:00:00Z");
    private static final long TENANT = 7L;
    private static final String SECRET_REF = "mfa-secret-ref-1";

    private final AccountRepository accounts = mock(AccountRepository.class);
    private final OtpPort otp = mock(OtpPort.class);
    private final AuditTrailPort audit = mock(AuditTrailPort.class);
    private final TimeProvider time = mock(TimeProvider.class);
    private final LoginStateRepository loginStates = LoginStateRepository.inMemory();

    private AdminMfaService service;
    private PublicId accountId;
    private ActiveTenant actor;

    @BeforeEach
    void wire() {
        service = new AdminMfaService(accounts, mock(CredentialRepository.class), mock(PasswordVerifier.class),
                otp, audit, time, Duration.ofMinutes(15), loginStates, LoginLockPolicy.standard());
        when(time.now()).thenReturn(NOW);
        accountId = PublicId.random();
        Account admin = Account.register(accountId, PublicId.random(), TENANT, "校级管理员", NOW)
                .bindMfa(SECRET_REF, NOW);
        when(accounts.findById(accountId)).thenReturn(Optional.of(admin));
        actor = new ActiveTenant(accountId, TENANT, TENANT, ActorRole.SCHOOL_ADMIN, 1L, Set.of());
    }

    private void submitOtp(String code) {
        service.requireSecondFactor(actor, RequestContext.of("trace-mfa-throttle"),
                HighRiskAction.ROLE_GRANT, code);
    }

    private void stubVerify(final boolean matches) {
        when(otp.verify(anyString(), anyString(), any())).thenAnswer(new Answer<Boolean>() {
            @Override
            public Boolean answer(InvocationOnMock invocation) {
                return matches;
            }
        });
    }

    @Test
    @DisplayName("连续 5 次错码后锁定：第 6 次锁定预检直接短路，不再消耗验码调用")
    void sixConsecutiveWrongCodesGetLockedOut() {
        stubVerify(false);

        for (int attempt = 1; attempt <= 5; attempt++) {
            final String code = "wrong-" + attempt;
            assertThatThrownBy(() -> submitOtp(code))
                    .isInstanceOf(V2Exception.class)
                    .hasMessageContaining("MFA 校验码不正确");
        }

        assertThatThrownBy(() -> submitOtp("wrong-6"))
                .as("第 6 次走锁定预检，文案与验码失败可区分")
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("已临时锁定");
        verify(otp, times(5)).verify(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("验码成功清零失败预算：错 4 次→对 1 次→再错从零起算，不误锁正常管理员")
    void successResetsFailureBudget() {
        stubVerify(false);
        for (int attempt = 1; attempt <= 4; attempt++) {
            final String code = "wrong-" + attempt;
            assertThatThrownBy(() -> submitOtp(code)).isInstanceOf(V2Exception.class);
        }

        stubVerify(true);
        submitOtp("123456");

        stubVerify(false);
        for (int attempt = 1; attempt <= 4; attempt++) {
            final String code = "again-" + attempt;
            assertThatThrownBy(() -> submitOtp(code))
                    .as("重置后的预算内失败仍是普通验码失败，不是锁定")
                    .hasMessageContaining("MFA 校验码不正确");
        }
        assertThat(loginStates.findByAccount(accountId)).isPresent();
        assertThat(loginStates.findByAccount(accountId).orElseThrow().isLockedAt(NOW)).isFalse();
    }
}
