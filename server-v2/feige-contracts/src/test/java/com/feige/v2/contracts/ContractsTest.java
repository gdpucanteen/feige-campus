package com.feige.v2.contracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Map;
import java.util.stream.Collectors;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.api.ApiErrorEnvelope;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.junit.jupiter.api.Test;

class ContractsTest {

    private final PublicId actor = PublicId.random();

    @Test
    void eventCatalogHasUniqueTypeVersionAndRegisteredQueues() {
        assertThat(EventKind.values()).allSatisfy(kind -> {
            assertThat(EventKind.resolve(kind.eventType(), kind.eventVersion())).isEqualTo(kind);
            assertThat(kind.queueName()).startsWith("feige.v2.");
        });
        assertThat(EventKind.values()).extracting(kind -> kind.eventType() + "@" + kind.eventVersion())
                .doesNotHaveDuplicates();
        assertThat(EventKind.PAYMENT_SUCCEEDED.requiresDurableDelivery()).isTrue();
        assertThat(EventKind.STATS_COUNTER_INCREMENTED.requiresDurableDelivery()).isFalse();
        assertThatThrownBy(() -> EventKind.resolve("payment.succeeded", 99))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void envelopeCarriesFullHeaderSet() {
        DomainEventEnvelope<Map<String, Object>> envelope = DomainEventEnvelope.of(
                EventKind.SETTLEMENT_REQUESTED, PublicId.random().value(), "order-1", 7L,
                Instant.parse("2026-09-18T10:00:00Z"), "trace-1", Map.of("amountMinor", 100));
        assertThat(envelope.kind()).isEqualTo(EventKind.SETTLEMENT_REQUESTED);
        assertThat(envelope.tenantId()).isEqualTo(7L);
        assertThat(envelope.headers()).isEmpty();
        assertThatThrownBy(() -> new DomainEventEnvelope<>(envelope.eventId(), "x.unknown", 1,
                "t", "id", null, envelope.occurredAt(), null, "test", Map.of(), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /**
     * 台账 §34 那颗 P0 的形状：把业务键（{@code dm:<id>}、{@code <id>:reply}）当事件 ID 发出去，
     * 到真实装配下才被 BINARY(16) 主键编码打断成 500。这条把它挡回构造期——
     * 顺带挡掉 {@code UUID.fromString} 会宽容接受的非规范形态（大写、去掉连字符）。
     */
    @Test
    void envelopeRefusesNonCanonicalEventId() {
        Instant at = Instant.parse("2026-09-18T10:00:00Z");
        String uuid = PublicId.random().value();
        assertThatThrownBy(() -> DomainEventEnvelope.of(EventKind.SETTLEMENT_REQUESTED, null, "order-1", 7L,
                at, null, Map.of())).isInstanceOf(NullPointerException.class);
        for (String bad : java.util.List.of("dm:" + uuid, uuid + ":reply", "follow:a:b", "evt-1", "",
                uuid.toUpperCase(), uuid.replace("-", ""))) {
            assertThatThrownBy(() -> DomainEventEnvelope.of(EventKind.SETTLEMENT_REQUESTED, bad, "order-1", 7L,
                    at, null, Map.of()))
                    .as("非法事件 ID 必须挡在构造期：" + bad)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        // 合法形态照常通过，且原样保留（不改写大小写，也不补零）。
        assertThat(DomainEventEnvelope.of(EventKind.SETTLEMENT_REQUESTED, uuid, "order-1", 7L, at, null,
                Map.of()).eventId()).isEqualTo(uuid);
    }

    @Test
    void activeTenantRefusesClientControlledTenant() {
        ActiveTenant tenant = new ActiveTenant(actor, 12L, 12L, ActorRole.STUDENT, 1L, java.util.Set.of());
        assertThat(tenant.viewScopeAllowed(12L)).isTrue();
        assertThat(tenant.viewScopeAllowed(13L)).isFalse();
        assertThatThrownBy(() -> tenant.requireSameTenant(13L))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .hasMessageContaining("租户");

        ActiveTenant platform = new ActiveTenant(PublicId.random(), 12L, null, ActorRole.PLATFORM_ADMIN,
                1L, java.util.Set.of(ActiveTenant.PLATFORM_SCOPE));
        assertThat(platform.viewScopeAllowed(99L)).isTrue();
        assertThat(platform.isPlatformAdmin()).isTrue();
    }

    @Test
    void settlementCommandEnforcesIdempotencyKeyShape() {
        SettlementCommand command = new SettlementCommand("order-1:RIDER_EARNING",
                SettlementCommand.SettlementKind.RIDER_EARNING, PublicId.random(), "errand_order", 12L,
                null, PublicId.random(), Money.ofCnyMinor(1200), Instant.now(), "trace-1");
        assertThat(command.businessEventId()).isEqualTo("order-1:RIDER_EARNING");
        assertThatThrownBy(() -> new SettlementCommand(" ", SettlementCommand.SettlementKind.RIDER_EARNING,
                PublicId.random(), "errand_order", 12L, null, PublicId.random(), Money.ofCnyMinor(1),
                Instant.now(), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SettlementCommand("order-2:ESCROW_RELEASE",
                SettlementCommand.SettlementKind.ESCROW_RELEASE, PublicId.random(), "secondhand_order", 12L,
                PublicId.random(), null, Money.ofCnyMinor(1), Instant.now(), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("收款账户");
    }

    @Test
    void accessTypesModelTheProductRule() {
        ViewerAccess unverified = new ViewerAccess(actor, ActorRole.STUDENT, 12L,
                VerificationStatus.UNVERIFIED, null, 3L);
        ViewerAccess verifiedSameSchool = new ViewerAccess(actor, ActorRole.STUDENT, 12L,
                VerificationStatus.VERIFIED, 12L, 3L);
        assertThat(unverified.verified()).isFalse();
        assertThat(verifiedSameSchool.verified()).isTrue();
        assertThat(SchoolAccessPolicyMode.fromStorage("verified_same_school"))
                .isEqualTo(SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL);
        assertThat(VerificationStatus.fromStorage(null)).isEqualTo(VerificationStatus.UNVERIFIED);

        AccessDecision denied = AccessDecision.deny(ErrorCode.STUDENT_VERIFICATION_REQUIRED);
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.maskAuthor()).isTrue();
        assertThat(denied.excerpt()).isEqualTo(AccessDecision.MASKED_EXCERPT);
    }

    @Test
    void idempotencyAndErrorEnvelopeAreStable() {
        IdempotencyKey key = IdempotencyKey.of("abc-123_DEF");
        assertThat(key.scopedTo(actor, "publish")).endsWith(":publish:abc-123_DEF");
        assertThatThrownBy(() -> IdempotencyKey.of("short")).isInstanceOf(IllegalArgumentException.class);

        ApiErrorEnvelope envelope = ApiErrorEnvelope.of(ErrorCode.RATE_LIMITED, null, "trace-1");
        assertThat(envelope.code()).isEqualTo("RATE_LIMITED");
        assertThat(envelope.httpStatus()).isEqualTo(429);
        assertThat(envelope.retryable()).isTrue();
        assertThat(envelope.details()).isEmpty();
        assertThat(EventKind.values().length).isGreaterThan(20);
        assertThat(java.util.Arrays.stream(ErrorCode.values())
                .map(ErrorCode::number).collect(Collectors.toSet())).hasSize(ErrorCode.values().length);
    }
}
