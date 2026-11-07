package com.feige.v2.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.identity.application.IdentityApplicationService.LoginCommand;
import com.feige.v2.identity.domain.DeviceDescriptor;
import com.feige.v2.identity.port.LoginAuditPort.LoginAuditEntry;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.pagination.CursorPage;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 登录安全审计（login_audit）：每次成功/失败登录落结构化事实，新设备/新 IP 登录标记异常。
 */
class LoginAuditRecordTest {

    @Test
    @DisplayName("首次成功登录记 success=true 且标记异常（无历史同设备/同 IP）")
    void firstSuccessfulLoginIsFlaggedAnomalous() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(IdentityHarness.SCHOOL_A);
        harness.register("alice", IdentityHarness.SCHOOL_A);

        harness.login("alice");

        List<LoginAuditEntry> rows = harness.loginAudit.list(null, 50, null, null, false, null).items();
        assertThat(rows).hasSize(1);
        LoginAuditEntry row = rows.get(0);
        assertThat(row.success()).isTrue();
        assertThat(row.accountId()).isNotNull();
        assertThat(row.identifier()).isEqualTo("alice");
        assertThat(row.anomaly()).as("首次登录无历史同设备/同 IP → 异常").isTrue();
        assertThat(row.anomalyReason()).contains("新设备");
    }

    @Test
    @DisplayName("同设备同 IP 再次登录记 success=true 且不再标记异常")
    void repeatLoginFromSameDeviceIsNotAnomalous() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(IdentityHarness.SCHOOL_A);
        harness.register("bob", IdentityHarness.SCHOOL_A);

        harness.login("bob", "dev-bob", "fp-bob");
        harness.login("bob", "dev-bob", "fp-bob");

        CursorPage<LoginAuditEntry> page = harness.loginAudit.list(null, 50, null, true, false, null);
        assertThat(page.items()).hasSize(2);
        // 两次登录发生在同一时钟刻度，顺序不确定；按异常计数断言：仅首次为异常。
        long anomalous = page.items().stream().filter(LoginAuditEntry::anomaly).count();
        assertThat(anomalous).as("同设备重复登录：仅首次为异常").isEqualTo(1L);
    }

    @Test
    @DisplayName("密码错误记 success=false 并带原因；账号不存在记 accountId=null")
    void failedAttemptsRecordFailureReason() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(IdentityHarness.SCHOOL_A);
        harness.register("carol", IdentityHarness.SCHOOL_A);

        try {
            harness.services.identity().login(new LoginCommand("carol", "wrong-pass",
                    new DeviceDescriptor("dev-c", "fp-c", "c"), null, "203.0.113.5", "JUnit-UA"),
                    harness.trace("bad"));
        } catch (com.feige.v2.kernel.error.V2Exception expected) {
            assertThat(expected.errorCode()).isEqualTo(ErrorCode.AUTH_INVALID_CREDENTIALS);
        }

        try {
            harness.services.identity().login(new LoginCommand("ghost", "whatever",
                    new DeviceDescriptor("dev-g", "fp-g", "g"), null, "203.0.113.9", "JUnit-UA"),
                    harness.trace("ghost"));
        } catch (com.feige.v2.kernel.error.V2Exception expected) {
            assertThat(expected.errorCode()).isEqualTo(ErrorCode.AUTH_INVALID_CREDENTIALS);
        }

        List<LoginAuditEntry> rows = harness.loginAudit.list(null, 50, null, false, false, null).items();
        LoginAuditEntry wrongPassword = rows.stream().filter(r -> r.identifier().equals("carol")).findFirst().orElseThrow();
        assertThat(wrongPassword.success()).isFalse();
        assertThat(wrongPassword.failureReason()).contains("密码错误");
        assertThat(wrongPassword.ipPrefix()).isEqualTo("203.0.113.0/24");
        assertThat(wrongPassword.userAgent()).isEqualTo("JUnit-UA");

        LoginAuditEntry unknown = rows.stream().filter(r -> r.identifier().equals("ghost")).findFirst().orElseThrow();
        assertThat(unknown.success()).isFalse();
        assertThat(unknown.accountId()).as("登录名不存在时没有账号可挂").isNull();
        assertThat(unknown.failureReason()).contains("登录名不存在");
    }

    @Test
    @DisplayName("达到阈值锁定后，锁定期内正确登录记失败原因=账号处于锁定期")
    void lockedLoginRecordsLockReason() {
        IdentityHarness harness = IdentityHarness.withLock(3, Duration.ofMinutes(10));
        harness.seedSchool(IdentityHarness.SCHOOL_A);
        harness.register("dave", IdentityHarness.SCHOOL_A);

        for (int i = 1; i <= 3; i++) {
            harness.loginWithWrongPassword("dave");
        }
        try {
            harness.login("dave");
        } catch (com.feige.v2.kernel.error.V2Exception expected) {
            assertThat(expected.errorCode()).isEqualTo(ErrorCode.LOGIN_LOCKED);
        }

        List<LoginAuditEntry> rows = harness.loginAudit.list(null, 50, null, false, false, null).items();
        LoginAuditEntry locked = rows.stream()
                .filter(r -> !r.success() && r.failureReason() != null && r.failureReason().contains("锁定"))
                .findFirst().orElseThrow();
        assertThat(locked.success()).isFalse();
    }

    @Test
    @DisplayName("异常过滤只返回异常登录；租户收窄只返回本学校行")
    void listFiltersByAnomalyAndTenant() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(IdentityHarness.SCHOOL_A);
        harness.register("erin", IdentityHarness.SCHOOL_A);

        harness.login("erin"); // 异常
        harness.login("erin"); // 正常

        List<LoginAuditEntry> anomalies = harness.loginAudit.list(null, 50, null, null, true, null).items();
        assertThat(anomalies).hasSize(1);
        assertThat(anomalies.get(0).anomaly()).isTrue();

        List<LoginAuditEntry> schoolScoped = harness.loginAudit.list(null, 50, IdentityHarness.SCHOOL_A, null, false, null).items();
        assertThat(schoolScoped).hasSize(2);
        List<LoginAuditEntry> otherSchool = harness.loginAudit.list(null, 50, 999L, null, false, null).items();
        assertThat(otherSchool).isEmpty();
    }
}
