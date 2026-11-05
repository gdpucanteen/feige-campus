package com.feige.v2.money.domain.settlement;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 业务结算记录：把一条 {@link SettlementCommand} 映射为"账本已落账"的业务事实。
 *
 * <p>账本分录是资金真相，本记录是业务真相（哪笔订单的哪种结算已完成）。二者以同一个
 * {@code businessEventId} 关联，因此：
 * <ul>
 *   <li>同一 {@code (orderId, settlementType)} 只能成功一次 —— 仓储以唯一索引 +
 *       {@link #uniqueKey()} 拒绝第二次，返回 {@code SETTLEMENT_ALREADY_DONE}；</li>
 *   <li>结算重投不会重复落账 —— 分录幂等键相同，命中即返回首次结果。</li>
 * </ul>
 */
public record SettlementRecord(
        PublicId settlementId,
        String businessEventId,
        SettlementCommand.SettlementKind kind,
        /** 唯一键粒度：退款按工单幂等键，其余按 kind 名（见 {@link #scopeSuffixOf}）。 */
        String uniqueSuffix,
        long tenantId,
        PublicId orderId,
        String aggregateType,
        PublicId payerAccountId,
        PublicId payeeAccountId,
        Money amount,
        State state,
        PublicId operatorId,
        String traceId,
        Instant requestedAt,
        Instant settledAt,
        String failureReason,
        /** 渠道受理单号/批次号；仅渠道受理后非空（P0-04）。 */
        String channelRef,
        /** 渠道受理时刻；非空 = 渠道已接单，禁止任何自动解冻（P0-04）。 */
        Instant channelAcceptedAt,
        long version) {

    public SettlementRecord {
        Objects.requireNonNull(settlementId, "settlementId");
        if (businessEventId == null || businessEventId.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("结算记录必须携带 businessEventId");
        }
        Objects.requireNonNull(kind, "kind");
        uniqueSuffix = uniqueSuffix == null || uniqueSuffix.isBlank()
                ? kind.idempotencySuffix()
                : uniqueSuffix.trim();
        if (uniqueSuffix.length() > 160) {
            throw ErrorCode.VALIDATION_FAILED.of("结算唯一键粒度超过列宽: " + uniqueSuffix);
        }
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(requestedAt, "requestedAt");
        if (tenantId <= 0) {
            throw ErrorCode.TENANT_MISMATCH.of("结算记录必须属于具体租户");
        }
        if (!amount.isPositive()) {
            throw ErrorCode.SETTLEMENT_NOT_ELIGIBLE.of("结算金额必须为正: " + amount);
        }
        if ((state == State.PAYOUT_ACCEPTED || state == State.STUCK) && channelAcceptedAt == null) {
            throw ErrorCode.VALIDATION_FAILED.of(
                    "结算 " + settlementId + " 处于 " + state + " 必须携带渠道受理时刻");
        }
    }

    public static SettlementRecord request(SettlementCommand command, PublicId settlementId, PublicId operatorId,
                                           Instant now) {
        Objects.requireNonNull(command, "command");
        if (command.tenantId() == null) {
            throw ErrorCode.TENANT_CONTEXT_MISSING.of("结算命令缺少租户上下文");
        }
        return new SettlementRecord(settlementId, command.businessEventId(), command.kind(),
                scopeSuffixOf(command), command.tenantId(),
                command.aggregateId(), command.aggregateType(), command.payerAccountId(), command.payeeAccountId(),
                command.amount(), State.PENDING, operatorId, command.traceId(),
                command.requestedAt() == null ? now : command.requestedAt(), null, null, null, null, 0L);
    }

    /**
     * 结算唯一键粒度：二手退款精确到工单（{@code businessEventId} 已含 ticketId），
     * 其余类型保持"同一订单同一类型一次"。
     *
     * <p>为什么不是把 kind 改细：{@code kind} 是对外代码词表（DB/契约/审计都在用），
     * 往里面塞工单号会污染状态词表；唯一键粒度只是索引问题，落在独立列上。
     */
    public static String scopeSuffixOf(SettlementCommand command) {
        Objects.requireNonNull(command, "command");
        return command.kind() == SettlementCommand.SettlementKind.ESCROW_REFUND
                ? command.businessEventId()
                : command.kind().idempotencySuffix();
    }

    public SettlementRecord settled(Instant now) {
        requireTransition(State.SETTLED);
        return new SettlementRecord(settlementId, businessEventId, kind, uniqueSuffix, tenantId, orderId,
                aggregateType, payerAccountId, payeeAccountId, amount, State.SETTLED, operatorId, traceId,
                requestedAt, Objects.requireNonNull(now, "now"), null, channelRef, channelAcceptedAt, version + 1);
    }

    public SettlementRecord failed(String reason, Instant now) {
        requireTransition(State.FAILED);
        return new SettlementRecord(settlementId, businessEventId, kind, uniqueSuffix, tenantId, orderId,
                aggregateType, payerAccountId, payeeAccountId, amount, State.FAILED, operatorId, traceId,
                requestedAt, null, reason, channelRef, channelAcceptedAt, version + 1);
    }

    /**
     * 渠道受理（P0-04）：受理≠到账，状态离开 PENDING、进入 PAYOUT_ACCEPTED，冻结保持不动。
     * 此后驳回与超时自动解冻都被禁止，只能由渠道确认结果收敛。
     */
    public SettlementRecord acceptedByChannel(String channelRef, Instant now) {
        requireTransition(State.PAYOUT_ACCEPTED);
        return new SettlementRecord(settlementId, businessEventId, kind, uniqueSuffix, tenantId, orderId,
                aggregateType, payerAccountId, payeeAccountId, amount, State.PAYOUT_ACCEPTED, operatorId, traceId,
                requestedAt, null, null, channelRef, Objects.requireNonNull(now, "now"), version + 1);
    }

    /**
     * 渠道受理后长期无终态：转人工核实（STUCK），冻结继续保持——绝不自动解冻。
     * 真正解冻只允许发生在渠道/人工确认失败之后（{@link #failed}）。
     */
    public SettlementRecord stuck(String reason, Instant now) {
        requireTransition(State.STUCK);
        return new SettlementRecord(settlementId, businessEventId, kind, uniqueSuffix, tenantId, orderId,
                aggregateType, payerAccountId, payeeAccountId, amount, State.STUCK, operatorId, traceId,
                requestedAt, null, reason, channelRef,
                Objects.requireNonNull(channelAcceptedAt, "channelAcceptedAt"), version + 1);
    }

    /** 结算被红冲（业务侧撤销放款等）：分录层面的反向由账本负责，这里只更新业务状态。 */
    public SettlementRecord reversed(String reason, Instant now) {
        requireTransition(State.REVERSED);
        return new SettlementRecord(settlementId, businessEventId, kind, uniqueSuffix, tenantId, orderId,
                aggregateType, payerAccountId, payeeAccountId, amount, State.REVERSED, operatorId, traceId,
                requestedAt, settledAt, reason, channelRef, channelAcceptedAt, version + 1);
    }

    public SettlementRecord retried(Instant now) {
        requireTransition(State.PENDING);
        return new SettlementRecord(settlementId, businessEventId, kind, uniqueSuffix, tenantId, orderId,
                aggregateType, payerAccountId, payeeAccountId, amount, State.PENDING, operatorId, traceId,
                requestedAt, null, null, channelRef, channelAcceptedAt, version + 1);
    }

    private void requireTransition(State target) {
        if (!state.canTransitionTo(target)) {
            throw ErrorCode.SETTLEMENT_NOT_ELIGIBLE.of(
                    "结算 " + settlementId + "(" + kind + ") 状态 " + state + " 不可迁移到 " + target);
        }
    }

    /** 结算唯一键：同一订单同一类型只能成功一次；退款按工单粒度细化（见 {@link #scopeSuffixOf}）。 */
    public String uniqueKey() {
        return tenantId + ":" + orderId + ":" + kind.idempotencySuffix() + ":" + uniqueSuffix;
    }

    public boolean isSettled() {
        return state == State.SETTLED;
    }

    /** 渠道是否已受理：true = 可能已发生真实打款，任何解冻都必须等渠道确认失败。 */
    public boolean channelAccepted() {
        return channelAcceptedAt != null;
    }

    public long expectedVersion() {
        return version;
    }

    public enum State {
        PENDING,
        /** 渠道已受理、等待到账终态；冻结资金保持冻结（P0-04）。 */
        PAYOUT_ACCEPTED,
        /** 受理后长期无终态，转人工核实；冻结资金仍保持冻结（P0-04）。 */
        STUCK,
        SETTLED,
        FAILED,
        REVERSED;

        public boolean isTerminalForFunds() {
            return this == SETTLED || this == REVERSED;
        }

        public boolean canTransitionTo(State target) {
            return switch (this) {
                case PENDING -> target == PAYOUT_ACCEPTED || target == SETTLED || target == FAILED;
                case PAYOUT_ACCEPTED -> target == SETTLED || target == FAILED || target == STUCK;
                case STUCK -> target == SETTLED || target == FAILED;
                case FAILED -> target == PENDING || target == SETTLED || target == STUCK;
                case SETTLED -> target == REVERSED;
                case REVERSED -> false;
            };
        }
    }
}
