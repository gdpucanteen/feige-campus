package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.MembershipStatus;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.identity.port.SecurityAlertPort;
import com.feige.v2.identity.port.TenantMembershipRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.notification.NotificationApplicationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 登录安全告警通知正文的 PII 口径：只出现脱敏登录名与 /24 IP，不出现完整手机号、
 * 设备 ID、昵称；投递失败不得向登录主流程抛错。
 */
@DisplayName("安全告警通知：正文去 PII + 失败旁路")
class AdminSecurityAlertNotifierTest {

    private static final PublicId ADMIN = PublicId.random();
    private static final PublicId ACCOUNT = PublicId.random();
    private static final Instant NOW = Instant.parse("2026-10-18T00:00:00Z");

    private static TenantMembership schoolAdmin(long schoolId) {
        return new TenantMembership(PublicId.random(), ADMIN, schoolId, ActorRole.SCHOOL_ADMIN,
                MembershipStatus.ACTIVE, 1L, false, ADMIN, NOW, null, null, 1L);
    }

    @Test
    @DisplayName("正文只带 138****8000 与 /24 IP：完整手机号/设备/昵称都不进通知")
    void bodyCarriesOnlyMaskedIdentifier() {
        NotificationApplicationService notifications = mock(NotificationApplicationService.class);
        TenantMembershipRepository memberships = mock(TenantMembershipRepository.class);
        when(memberships.listBySchool(101L, 50)).thenReturn(List.of(schoolAdmin(101L)));
        AdminSecurityAlertNotifier notifier = new AdminSecurityAlertNotifier(notifications, memberships);

        notifier.emit(new SecurityAlertPort.SecurityAlert(ACCOUNT, 101L, "13800138000", "张三",
                SecurityAlertPort.Kind.NEW_DEVICE, "device-secret-9f2", "203.0.113.0/24", NOW, "trace-1"));

        ArgumentCaptor<NotificationApplicationService.NotificationCommand> captor =
                ArgumentCaptor.forClass(NotificationApplicationService.NotificationCommand.class);
        verify(notifications).notifyRecipient(captor.capture());
        var command = captor.getValue();
        assertThat(command.kind()).isEqualTo(AdminSecurityAlertNotifier.KIND);
        assertThat(command.tenantId()).isEqualTo(101L);
        assertThat(command.recipientId()).isEqualTo(ADMIN);
        assertThat(command.body())
                .contains("138****8000")
                .contains("203.0.113.0/24")
                .doesNotContain("13800138000")
                .doesNotContain("device-secret-9f2")
                .doesNotContain("张三");
    }

    @Test
    @DisplayName("收件人解析/投递失败被旁路隔离：emit 不抛，登录主流程不受影响")
    void failureNeverEscapes() {
        NotificationApplicationService notifications = mock(NotificationApplicationService.class);
        TenantMembershipRepository memberships = mock(TenantMembershipRepository.class);
        when(memberships.listBySchool(anyLong(), anyInt())).thenThrow(new IllegalStateException("db down"));
        when(notifications.notifyRecipient(any())).thenThrow(new IllegalStateException("channel down"));
        AdminSecurityAlertNotifier notifier = new AdminSecurityAlertNotifier(notifications, memberships);

        assertThatCode(() -> notifier.emit(new SecurityAlertPort.SecurityAlert(ACCOUNT, 101L,
                "alice@example.com", "Alice", SecurityAlertPort.Kind.NEW_IP, "dev", "203.0.113.0/24",
                NOW, "trace-2"))).doesNotThrowAnyException();
    }
}
