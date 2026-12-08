package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import com.feige.v2.commerce.application.SecondhandLegacyNoticePolicyService;
import com.feige.v2.commerce.application.SecondhandPayoutHoldService;
import com.feige.v2.commerce.application.SecondhandPolicyApplicationService;
import com.feige.v2.commerce.application.SecondhandSellerCountPreviewService;
import com.feige.v2.commerce.application.SecondhandSettingsApplicationService;
import com.feige.v2.commerce.application.SecondhandTradeNodeSettingsService;
import com.feige.v2.commerce.application.SecondhandTradeTimingService;
import com.feige.v2.commerce.domain.policy.SecondhandPayoutHoldSettings;
import com.feige.v2.commerce.port.SecondhandOrderOpenCasePort;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandPayoutHoldSettingsRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.port.OperationAuditGateway;
import com.feige.v2.testutil.V2TestSchemas;
import com.feige.v2.web.rest.admin.V2AdminSecondhandSettingsController;
import com.feige.v2.web.security.V2Principal;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
class SecondhandSettingsAuditAtomicityIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    @Test
    void auditFailureRollsBackPayoutHoldSettings() {
        var dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).isPositive();
        var dsl = V2TestSchemas.transactionalDsl(dataSource);
        var unitOfWork = new JooqUnitOfWork(dsl);
        V2TestSchemas.assertUnitOfWorkBoundaryIsLive(dataSource, dsl, unitOfWork,
                "secondhand_setting_audit_tx_probe");
        var jdbc = new JdbcTemplate(dataSource);
        var payoutSettings = new JooqSecondhandPayoutHoldSettingsRepository(dsl);
        var payoutHolds = new SecondhandPayoutHoldService(
                payoutSettings,
                mock(com.feige.v2.commerce.port.SecondhandPayoutHoldRepository.class),
                mock(SecondhandOrderOpenCasePort.class));
        var auditGateway = mock(OperationAuditGateway.class);
        doThrow(new IllegalStateException("audit unavailable")).when(auditGateway).append(any());
        Instant now = Instant.parse("2026-12-03T00:00:00Z");
        var controller = new V2AdminSecondhandSettingsController(
                mock(SecondhandPolicyApplicationService.class),
                mock(SecondhandSettingsApplicationService.class),
                mock(SecondhandSellerCountPreviewService.class), payoutHolds,
                mock(SecondhandTradeTimingService.class), mock(SecondhandTradeNodeSettingsService.class),
                mock(SecondhandLegacyNoticePolicyService.class),
                new AdminAuditService(auditGateway, TimeProvider.fixed(now)), TimeProvider.fixed(now), unitOfWork);
        PublicId actorId = PublicId.random();
        var actor = new ActiveTenant(actorId, 101L, 101L, ActorRole.PLATFORM_ADMIN, 1L, null);
        var claims = new TokenClaims("setting-audit-atomicity", actorId, PublicId.random(), 101L, 1L, 101L,
                ActorRole.PLATFORM_ADMIN, now, now.plusSeconds(3600));
        SecurityContextHolder.getContext().setAuthentication(new V2Principal(actor, claims));
        try {
            var request = new MockHttpServletRequest();
            request.addHeader("Idempotency-Key", "sh-setting-audit-atomicity-001");
            assertThatThrownBy(() -> controller.updatePayoutHold(
                    new V2AdminSecondhandSettingsController.PayoutHoldUpdateRequest(
                            3, 0L, "核对保存与审计原子性"), request))
                    .hasMessageContaining("audit unavailable");
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM secondhand_payout_hold_settings WHERE tenant_id = 101", Integer.class))
                    .isZero();

            assertThat(payoutSettings.saveVersioned(101L, SecondhandPayoutHoldSettings.of(3), actorId, now, 0L))
                    .isTrue();
            request.addHeader("Idempotency-Key", "sh-setting-audit-atomicity-002");
            assertThatThrownBy(() -> controller.updatePayoutHold(
                    new V2AdminSecondhandSettingsController.PayoutHoldUpdateRequest(
                            5, 1L, "核对已有配置回滚"), request))
                    .hasMessageContaining("audit unavailable");
            assertThat(jdbc.queryForObject(
                    "SELECT hold_days FROM secondhand_payout_hold_settings WHERE tenant_id = 101", Integer.class))
                    .isEqualTo(3);
            assertThat(jdbc.queryForObject(
                    "SELECT revision FROM secondhand_payout_hold_settings WHERE tenant_id = 101", Integer.class))
                    .isEqualTo(1);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
