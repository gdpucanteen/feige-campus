package com.feige.v2.infrastructure.db.platform;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.application.SettlementApplicationService;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.money.port.SettlementRepository;
import com.feige.v2.platform.port.SettlementGateway;

/**
 * 平台 {@link SettlementGateway} 端口到 money 上下文结算栈的桥接适配器。
 *
 * <p>端口 javadoc 即分工："money 上下文实现"。账本分录、{@code business_event_id} 幂等、
 * 余额检查点 CAS、结算状态机与审计事件都在 {@code SettlementApplicationService}（money 模块）
 * 与它的 jOOQ 仓储里实现过一次——本类**不再有第二种记账口径**，只做三件事：
 * <ul>
 *   <li><b>结果翻译</b>：{@code fundsMovedNow()} → {@link Status#APPLIED}；
 *       幂等重放（{@code ledgerReplayed} / 已 SETTLED 的重投）→ {@link Status#DUPLICATE}；
 *       余额不足等可判定失败（{@code LEDGER_INSUFFICIENT_BALANCE} / {@code WITHDRAW_INSUFFICIENT_BALANCE}）
 *       → {@link Status#REJECTED}（调用方必须把业务对象退回待处理态），其余领域错误照抛；</li>
 *   <li><b>系统操作者落审计</b>：端口没有 operator 入参，平台侧触发的结算以 JVM 级稳定的
 *       系统 UUIDv7 落 money 侧审计行，可追溯而非匿名；</li>
 *   <li><b>回查</b>：{@link #findByBusinessEventId} 直读 money 结算事实（SETTLED → APPLIED，
 *       FAILED/REVERSED → REJECTED），供 AI 重放判定。</li>
 * </ul>
 * 租户谓词说明：结算命令强制携带 {@code tenantId}（money 侧 TENANT_CONTEXT_MISSING 校验），
 * 账本行按 {@code tenant_id} 归属落库——写入路径的租户归属由 money 栈承担，本类不放宽。
 */
public final class JooqSettlementGateway implements SettlementGateway {

    /** 平台系统操作者：JVM 内稳定，money 侧审计可据此识别"平台自动结算"。 */
    private static final PublicId SYSTEM_OPERATOR = PublicId.random(0L, new SecureRandom());

    private final SettlementApplicationService money;
    private final SettlementRepository settlements;

    public JooqSettlementGateway(SettlementApplicationService money, SettlementRepository settlements) {
        this.money = Objects.requireNonNull(money, "money");
        this.settlements = Objects.requireNonNull(settlements, "settlements");
    }

    @Override
    public SettlementReceipt settle(SettlementCommand command) {
        Objects.requireNonNull(command, "command");
        SettlementApplicationService.SettlementResult result;
        try {
            result = money.settle(command, SYSTEM_OPERATOR);
        } catch (V2Exception ex) {
            if (isDeterminableFailure(ex)) {
                // 可判定失败：不抛，把状态交回调用方（AI 侧据此把回合转待处理/回补）
                return new SettlementReceipt(command.businessEventId(), command.kind(), command.aggregateId(),
                        command.amount().minor(), command.amount().currency(), Status.REJECTED,
                        command.requestedAt());
            }
            throw ex;
        }
        Instant appliedAt = settlements.findByBusinessEvent(command.businessEventId())
                .map(SettlementRecord::settledAt)
                .orElse(command.requestedAt());
        return new SettlementReceipt(command.businessEventId(), command.kind(), command.aggregateId(),
                command.amount().minor(), command.amount().currency(),
                result.fundsMovedNow() ? Status.APPLIED : Status.DUPLICATE, appliedAt);
    }

    @Override
    public Optional<SettlementReceipt> findByBusinessEventId(String businessEventId) {
        Objects.requireNonNull(businessEventId, "businessEventId");
        return settlements.findByBusinessEvent(businessEventId).map(JooqSettlementGateway::map);
    }

    private static SettlementReceipt map(SettlementRecord record) {
        Status status = switch (record.state()) {
            case SETTLED -> Status.APPLIED;
            case FAILED -> Status.REJECTED;
            // PENDING 尚未动账、REVERSED 已红冲：对重放判定都等价于"此键下没有可用的成功分录"
            default -> Status.REJECTED;
        };
        return new SettlementReceipt(record.businessEventId(), record.kind(), record.orderId(),
                record.amount().minor(), record.amount().currency(), status,
                record.settledAt() == null ? record.requestedAt() : record.settledAt());
    }

    private static boolean isDeterminableFailure(V2Exception ex) {
        ErrorCode code = ex.errorCode();
        return code == ErrorCode.LEDGER_INSUFFICIENT_BALANCE
                || code == ErrorCode.WITHDRAW_INSUFFICIENT_BALANCE;
    }
}
