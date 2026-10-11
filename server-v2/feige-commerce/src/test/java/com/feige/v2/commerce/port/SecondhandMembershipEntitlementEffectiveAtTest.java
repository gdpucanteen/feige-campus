package com.feige.v2.commerce.port;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository.Entitlement;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 权益生效判定必须与真仓储 {@code findActive}（{@code ACTIVE ∧ expires_at > now}）同一口径（P3-23）：
 * 内存实现若多带 {@code starts_at} 下界，同一个用户在真假两套实现下会员权益会不同。
 */
class SecondhandMembershipEntitlementEffectiveAtTest {

    private static final Instant NOW = Instant.parse("2026-09-30T08:00:00Z");

    private static Entitlement entitlement(Entitlement.State state, Instant startsAt, Instant expiresAt) {
        return new Entitlement(PublicId.random(), 1L, PublicId.random(),
                new Entitlement.Plan(SecondhandGlobalSettings.PlanCode.MONTHLY, 30),
                state, 800, "CNY", 10, startsAt, expiresAt, PublicId.random(),
                startsAt, NOW.minusSeconds(7200), 2L);
    }

    @Test
    @DisplayName("ACTIVE 且未到期 => 生效")
    void activeAndNotExpiredIsEffective() {
        assertThat(entitlement(Entitlement.State.ACTIVE, NOW.minusSeconds(60), NOW.plusSeconds(60)).effectiveAt(NOW))
                .isTrue();
    }

    @Test
    @DisplayName("续费叠加：starts_at 在未来但未到期 => 仍生效（与真仓储 findActive 同口径）")
    void futureStartStillEffective() {
        assertThat(entitlement(Entitlement.State.ACTIVE, NOW.plusSeconds(3600), NOW.plusSeconds(7200))
                .effectiveAt(NOW)).isTrue();
    }

    @Test
    @DisplayName("已到期 / 非 ACTIVE => 不生效")
    void expiredOrInactiveIsNotEffective() {
        assertThat(entitlement(Entitlement.State.ACTIVE, NOW.minusSeconds(7200), NOW.minusSeconds(60))
                .effectiveAt(NOW)).isFalse();
        assertThat(entitlement(Entitlement.State.PENDING, null, null).effectiveAt(NOW)).isFalse();
        assertThat(entitlement(Entitlement.State.CANCELLED, NOW.minusSeconds(60), NOW.plusSeconds(60))
                .effectiveAt(NOW)).isFalse();
    }
}
