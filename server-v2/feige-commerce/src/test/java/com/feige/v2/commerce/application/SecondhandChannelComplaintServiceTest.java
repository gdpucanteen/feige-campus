package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.Channel;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.ExternalKey;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.LocalStatus;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.SecondhandChannelComplaintRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.Test;

class SecondhandChannelComplaintServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-05T00:00:00Z");
    private final ActiveTenant operator = ActiveTenant.of(101, PublicId.random());
    private final ExternalKey external = new ExternalKey(Channel.WECHAT, "merchant-A", "channel-101");
    private final SecondhandChannelComplaintRepository entries = mock(SecondhandChannelComplaintRepository.class);
    private final SecondhandOrderRepository orders = mock(SecondhandOrderRepository.class);
    private final IdempotentCommandRepository claims = mock(IdempotentCommandRepository.class);
    private final SecondhandChannelComplaintService service = new SecondhandChannelComplaintService(entries,
            orders, claims, TimeProvider.fixed(NOW), UnitOfWork.passthrough(), (school, account) -> false);

    @Test
    void registrationFreezesAResponseDeadlineBeforeAssignment() {
        when(entries.effectivePolicy(operator.tenantId(), Channel.WECHAT, "merchant-A")).thenReturn(Optional.of(
                new com.feige.v2.commerce.domain.trade.SecondhandComplaintPolicy.Effective(true,
                        java.time.Duration.ofMinutes(30), null, Channel.WECHAT, "merchant-A")));
        when(claims.tryClaim(any())).thenReturn(true);
        when(entries.insert(any())).thenReturn(true);

        var entry = service.register(operator, external, "客服登记投诉", IdempotencyKey.of("complaint-policy-01")).entry();
        assertThat(entry.handling().assigneeId()).isNull();
        assertThat(entry.handling().responseDueAt()).isEqualTo(NOW.plusSeconds(1800));
        assertThat(entry.overdueAt(NOW.plusSeconds(1800))).isTrue();
    }

    @Test
    void resolvesMerchantThenChannelThenSchoolAndHonorsExplicitDisable() {
        var merchant = new com.feige.v2.commerce.domain.trade.SecondhandComplaintPolicy.Scope(Channel.WECHAT, "merchant-A");
        var channel = new com.feige.v2.commerce.domain.trade.SecondhandComplaintPolicy.Scope(Channel.WECHAT, null);
        var school = new com.feige.v2.commerce.domain.trade.SecondhandComplaintPolicy.Scope(null, null);
        var assignee = PublicId.random();
        var serviceWithPolicy = service;
        when(entries.policy(operator.tenantId(), merchant)).thenReturn(Optional.empty());
        when(entries.policy(operator.tenantId(), channel)).thenReturn(Optional.of(
                new com.feige.v2.commerce.domain.trade.SecondhandComplaintPolicy(operator.tenantId(), Channel.WECHAT,
                        null, true, 60, assignee, operator.actorId(), 1)));
        when(entries.policy(operator.tenantId(), school)).thenReturn(Optional.of(
                new com.feige.v2.commerce.domain.trade.SecondhandComplaintPolicy(operator.tenantId(), null,
                        null, true, 120, null, operator.actorId(), 1)));

        var inherited = serviceWithPolicy.effectivePolicy(operator, Channel.WECHAT, "merchant-A");

        assertThat(inherited.enabled()).isTrue();
        assertThat(inherited.responseAfter()).isEqualTo(java.time.Duration.ofMinutes(60));
        assertThat(inherited.escalationAssignee()).isEqualTo(assignee);
        assertThat(inherited.sourceChannel()).isEqualTo(Channel.WECHAT);

        when(entries.policy(operator.tenantId(), merchant)).thenReturn(Optional.of(
                new com.feige.v2.commerce.domain.trade.SecondhandComplaintPolicy(operator.tenantId(), Channel.WECHAT,
                        "merchant-A", false, null, null, operator.actorId(), 1)));
        var disabled = serviceWithPolicy.effectivePolicy(operator, Channel.WECHAT, "merchant-A");
        assertThat(disabled.enabled()).isFalse();
        assertThat(disabled.responseAfter()).isNull();
        assertThat(disabled.sourceMerchantRef()).isEqualTo("merchant-A");
    }

    @Test
    void storesAnUnmatchedIntakeAndNaturalKeyReplayKeepsItsOriginalState() {
        when(claims.tryClaim(any())).thenReturn(true);
        when(entries.insert(any())).thenReturn(true);
        var first = service.register(operator, external, "客服登记投诉", IdempotencyKey.of("complaint-0001"));
        assertThat(first.applied()).isTrue();
        assertThat(first.entry().localStatus()).isEqualTo(LocalStatus.OPEN);
        assertThat(first.entry().linkedOrder()).isNull();
        assertThat(first.entry().observation()).isNull();

        when(entries.insert(any())).thenReturn(false);
        when(entries.findByExternalForUpdate(operator.tenantId(), external)).thenReturn(Optional.of(first.entry()));
        var replay = service.register(operator, external, "客服复核后登记", IdempotencyKey.of("complaint-0002"));
        assertThat(replay.applied()).isFalse();
        assertThat(replay.entry()).isEqualTo(first.entry());
        verifyNoInteractions(orders);
    }

    @Test
    void refusesForeignOrMissingOrderBeforeAnyComplaintUpdate() {
        var id = PublicId.random();
        var current = SecondhandChannelComplaint.open(id, operator, external, NOW);
        when(claims.tryClaim(any())).thenReturn(true);
        when(entries.find(operator.tenantId(), id)).thenReturn(Optional.of(current));
        var change = new SecondhandChannelComplaintService.Change(1, LocalStatus.IN_PROGRESS, "foreign-order",
                null, "客服复核了订单号", null);
        assertThatThrownBy(() -> service.update(operator, id, change, IdempotencyKey.of("complaint-0003")))
                .isInstanceOfSatisfying(V2Exception.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
    }
}
