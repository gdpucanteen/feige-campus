package com.feige.v2.money.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.domain.settlement.SettlementRecord;

/**
 * 结算记录仓储。两个唯一索引承担两条硬约束：
 * <ul>
 *   <li>{@code businessEventId}：同一业务事实重复投递只落一次账；</li>
 *   <li>{@code (tenantId, orderId, kind)}：同一订单同一结算类型只能成功一次
 *       （{@code SETTLEMENT_ALREADY_DONE}）。</li>
 * </ul>
 */
public interface SettlementRepository {

    Optional<SettlementRecord> findByBusinessEvent(String businessEventId);

    Optional<SettlementRecord> findByUniqueKey(long tenantId, PublicId orderId, SettlementCommand.SettlementKind kind);

    List<SettlementRecord> findByOrder(PublicId orderId);

    Optional<SettlementRecord> findById(PublicId settlementId);

    default SettlementRecord requireById(PublicId settlementId) {
        return findById(settlementId).orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("结算记录不存在: " + settlementId));
    }

    /**
     * 登记 PENDING 结算。
     *
     * @throws com.feige.v2.kernel.error.V2Exception
     *             {@code SETTLEMENT_ALREADY_DONE}（同唯一键已成功）、{@code CONFLICT}（同幂等键已在处理）
     */
    SettlementRecord insert(SettlementRecord record);

    /**
     * 条件更新（version CAS）。
     *
     * @throws com.feige.v2.kernel.error.V2Exception {@code OPTIMISTIC_LOCK_CONFLICT}
     */
    SettlementRecord save(SettlementRecord record, long expectedVersion);
}
