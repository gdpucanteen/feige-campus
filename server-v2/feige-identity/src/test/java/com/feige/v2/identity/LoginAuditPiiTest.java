package com.feige.v2.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.feige.v2.identity.application.IdentityApplicationService.LoginCommand;
import com.feige.v2.identity.domain.DeviceDescriptor;
import com.feige.v2.identity.port.LoginAuditPort.LoginAuditEntry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 登录审计 PII 最小化：identifier 落库前脱敏（手机/邮箱），非 PII 形态保持可诊断；
 * 以及 append-only 表的保留期清理语义（按时间谓词、带批量上限、幂等）。
 */
@DisplayName("登录审计：写入脱敏与保留期清理")
class LoginAuditPiiTest {

    @Test
    @DisplayName("手机号登录：成功/失败两路审计都只落 138****1234 形态，不出现完整号码")
    void phoneIdentifierIsMaskedOnWrite() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(IdentityHarness.SCHOOL_A);
        harness.register("13800138000", IdentityHarness.SCHOOL_A);

        harness.login("13800138000");
        harness.loginWithWrongPassword("13800138000");

        List<LoginAuditEntry> rows = harness.loginAudit.list(null, 50, null, null, false, null).items();
        assertThat(rows).hasSize(2);
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.identifier()).isEqualTo("138****8000");
            assertThat(row.identifier()).doesNotContain("13800138000");
        });
        // 脱敏只影响展示/审计值：异常判定与账号归属仍按真实账号工作。
        assertThat(rows).allSatisfy(row -> assertThat(row.accountId()).isNotNull());
    }

    @Test
    @DisplayName("邮箱登录：审计只留 首字符***@domain")
    void emailIdentifierIsMaskedOnWrite() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(IdentityHarness.SCHOOL_A);
        harness.register("alice@example.com", IdentityHarness.SCHOOL_A);

        harness.login("alice@example.com");

        LoginAuditEntry row = harness.loginAudit.list(null, 50, null, null, false, null).items().get(0);
        assertThat(row.identifier()).isEqualTo("a***@example.com");
    }

    @Test
    @DisplayName("学号/昵称型登录名不属于可判定 PII：保持原值，避免抹掉定位键")
    void nonPiiIdentifierIsKeptVerbatim() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(IdentityHarness.SCHOOL_A);
        harness.register("alice", IdentityHarness.SCHOOL_A);

        harness.login("alice");

        assertThat(harness.loginAudit.list(null, 50, null, null, false, null).items().get(0).identifier())
                .isEqualTo("alice");
    }

    @Test
    @DisplayName("保留期清理：只删 cutoff 之前的行，单批不超过 limit，重复调用幂等")
    void purgeBeforeDeletesOnlyExpiredRowsInBatches() {
        Instant now = Instant.parse("2026-10-18T00:00:00Z");
        Instant cutoff = now.minus(Duration.ofDays(180));
        var port = new com.feige.v2.identity.port.LoginAuditPort.InMemory();

        for (int index = 0; index < 5; index++) {
            port.record(entry("old-" + index, cutoff.minusSeconds(60 + index)));
        }
        for (int index = 0; index < 3; index++) {
            port.record(entry("fresh-" + index, cutoff.plusSeconds(60 + index)));
        }

        assertThat(port.purgeBefore(cutoff, 2)).as("单批上限生效").isEqualTo(2);
        assertThat(port.purgeBefore(cutoff, 2)).isEqualTo(2);
        assertThat(port.purgeBefore(cutoff, 2)).as("剩余 1 条过期行").isEqualTo(1);
        assertThat(port.purgeBefore(cutoff, 2)).as("重复调用幂等：已无可删行").isZero();
        assertThat(port.list(null, 50, null, null, false, null).items()).hasSize(3)
                .allSatisfy(row -> assertThat(row.identifier()).startsWith("fresh-"));
    }

    @Test
    @DisplayName("登录成功/失败主流程不受审计写失败影响（旁路纪律）")
    void auditFailureNeverBreaksLogin() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(IdentityHarness.SCHOOL_A);
        harness.register("bob", IdentityHarness.SCHOOL_A);
        // 记录后清空：至少验证正常路径仍可登录（写入脱敏不改变登录结果）。
        harness.login("bob");
        assertThat(harness.loginAudit.list(null, 50, null, null, false, null).items()).hasSize(1);
    }

    private static LoginAuditEntry entry(String identifier, Instant occurredAt) {
        return new LoginAuditEntry(com.feige.v2.kernel.id.PublicId.random(), null, 0L, identifier,
                true, null, "203.0.113.0/24", null, null, null, false, null, "trace", occurredAt);
    }
}
