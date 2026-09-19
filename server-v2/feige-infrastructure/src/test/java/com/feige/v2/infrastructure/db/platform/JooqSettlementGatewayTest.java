package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.application.SettlementApplicationService;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.money.port.SettlementRepository;
import com.feige.v2.platform.port.SettlementGateway.SettlementReceipt;
import com.feige.v2.platform.port.SettlementGateway.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link JooqSettlementGateway} 的断言：到 money 结算栈的桥接翻译——真正动账 = APPLIED、
 * 幂等重放 = DUPLICATE、余额不足 = REJECTED（不抛）、其余领域错误照抛；回查按结算状态映射。
 * 账本分录/幂等/CAS 的形状断言在 db.money 的 JooqLedgerRepository/JooqSettlementRepository 侧，
 * 本类不重复记账口径。
 */
class JooqSettlementGatewayTest {

    private SettlementApplicationService money;
    private SettlementRepository settlements;
    private JooqSettlementGateway gateway;
    private PublicId aggregateId;

    @BeforeEach
    void setUp() {
        money = mock(SettlementApplicationService.class);
        settlements = mock(SettlementRepository.class);
        gateway = new JooqSettlementGateway(money, settlements);
        aggregateId = PublicId.random();
    }

    private SettlementCommand command() {
        return new SettlementCommand("turn-1", SettlementCommand.SettlementKind.AI_TOKEN_REFUND,
                aggregateId, "ai_usage", 7L, null, PublicId.random(),
                Money.ofCnyMinor(150L), Instant.parse("2026-09-19T02:00:00Z"), "trace-1");
    }

    private SettlementApplicationService.SettlementResult result(boolean fundsMovedNow) {
        return new SettlementApplicationService.SettlementResult(aggregateId, "turn-1",
                SettlementCommand.SettlementKind.AI_TOKEN_REFUND, aggregateId,
                Money.ofCnyMinor(150L), SettlementRecord.State.SETTLED, !fundsMovedNow, 2);
    }

    @Test
    @DisplayName("settle：本次真正动账 → APPLIED；appliedAt 回读结算事实")
    void appliedTranslation() {
        when(money.settle(any(), any())).thenReturn(result(true));
        SettlementRecord settled = SettlementRecord.request(command(), PublicId.random(),
                PublicId.random(), Instant.parse("2026-09-19T02:00:00Z"))
                .settled(Instant.parse("2026-09-19T02:00:05Z"));
        when(settlements.findByBusinessEvent("turn-1")).thenReturn(Optional.of(settled));

        SettlementReceipt receipt = gateway.settle(command());

        assertThat(receipt.status()).isEqualTo(Status.APPLIED);
        assertThat(receipt.amountMinor()).isEqualTo(150L);
        assertThat(receipt.appliedAt()).isEqualTo(Instant.parse("2026-09-19T02:00:05Z"));
    }

    @Test
    @DisplayName("settle：幂等重放（ledgerReplayed / 已 SETTLED）→ DUPLICATE，不重复记账")
    void duplicateTranslation() {
        when(money.settle(any(), any())).thenReturn(result(false));

        SettlementReceipt receipt = gateway.settle(command());

        assertThat(receipt.status()).isEqualTo(Status.DUPLICATE);
    }

    @Test
    @DisplayName("settle：余额不足等可判定失败 → REJECTED（调用方把业务对象退回待处理态）")
    void determinableFailureTranslatedToRejected() {
        when(money.settle(any(), any())).thenThrow(
                new V2Exception(ErrorCode.LEDGER_INSUFFICIENT_BALANCE, "余额不足 150 分"));

        SettlementReceipt receipt = gateway.settle(command());

        assertThat(receipt.status()).isEqualTo(Status.REJECTED);
        verify(settlements, never()).findByBusinessEvent(anyString());
    }

    @Test
    @DisplayName("settle：其余领域错误照抛（不是所有失败都该被吞成 REJECTED）")
    void otherErrorsRethrown() {
        when(money.settle(any(), any())).thenThrow(
                new V2Exception(ErrorCode.TENANT_CONTEXT_MISSING, "缺少租户上下文"));

        assertThatThrownBy(() -> gateway.settle(command()))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_CONTEXT_MISSING);
    }

    @Test
    @DisplayName("findByBusinessEventId：SETTLED → APPLIED；FAILED/未落 → REJECTED/空")
    void findByBusinessEventMapping() {
        SettlementRecord settled = SettlementRecord.request(command(), PublicId.random(),
                PublicId.random(), Instant.parse("2026-09-19T02:00:00Z"))
                .settled(Instant.parse("2026-09-19T02:00:05Z"));
        when(settlements.findByBusinessEvent("turn-1")).thenReturn(Optional.of(settled));

        assertThat(gateway.findByBusinessEventId("turn-1").orElseThrow().status())
                .isEqualTo(Status.APPLIED);

        when(settlements.findByBusinessEvent("turn-1")).thenReturn(Optional.empty());
        assertThat(gateway.findByBusinessEventId("turn-1")).isEmpty();
    }
}
