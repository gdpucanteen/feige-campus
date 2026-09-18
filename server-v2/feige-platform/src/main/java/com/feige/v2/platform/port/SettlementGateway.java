package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.id.PublicId;

/**
 * 资金结算端口（money 上下文实现）。
 *
 * <p>平台侧（AI token 扣费/回补）不得直接改余额，只能投递 {@link SettlementCommand}；
 * money 侧以 {@code business_event_id} 唯一键落账本分录。
 *
 * <p>幂等约定：同一 {@code businessEventId} 重复投递必须返回 {@link Status#DUPLICATE}
 * 而**不是**再次记账 —— AI 失败回补可能因进程重启而重放，不重复扣/不重复退全靠这里的稳定键。
 */
public interface SettlementGateway {

    SettlementReceipt settle(SettlementCommand command);

    Optional<SettlementReceipt> findByBusinessEventId(String businessEventId);

    /** 结果凭据。 */
    record SettlementReceipt(String businessEventId, SettlementCommand.SettlementKind kind,
                             PublicId aggregateId, long amountMinor, String currency,
                             Status status, Instant appliedAt) {
    }

    enum Status {
        /** 本次投递真正产生了账本分录 */
        APPLIED,
        /** 同一 businessEventId 已存在分录：未重复记账 */
        DUPLICATE,
        /** 账户余额不足等可判定失败：调用方必须把业务对象退回待处理态 */
        REJECTED
    }
}
