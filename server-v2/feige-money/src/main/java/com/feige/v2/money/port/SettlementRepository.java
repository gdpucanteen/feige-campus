package com.feige.v2.money.port;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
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

    /**
     * 加行锁读取（提现放款用）：把"只有 PENDING 可放款"的终态断言与出款放进同一个事务，
     * 避免先读后写期间被"驳回"事务插队。真实适配器实现为 {@code SELECT ... FOR UPDATE}；
     * 内存测试替身退化为普通读取（它本就没有并发语义）。
     */
    default Optional<SettlementRecord> findByBusinessEventForUpdate(String businessEventId) {
        return findByBusinessEvent(businessEventId);
    }

    /**
     * 按"租户 + 订单 + 类型 + 唯一键粒度"查重。
     *
     * @param uniqueSuffix 退款为工单幂等键，其余为 kind 名（见 {@code SettlementRecord.scopeSuffixOf}）
     */
    Optional<SettlementRecord> findByUniqueKey(long tenantId, PublicId orderId,
                                               SettlementCommand.SettlementKind kind, String uniqueSuffix);

    List<SettlementRecord> findByOrder(PublicId orderId);

    /**
     * 某一付款账户名下的提现单（{@code kind = WITHDRAWAL}），按 ID（UUIDv7 即创建序）倒序翻页，
     * 与 {@link PaymentOrderRepository#findByUser} 同一套游标语义。
     *
     * <p>为什么按"付款账户"而不是"用户"：提现记录上归属用户的事实只有
     * {@code payer_account_id}（= 该用户在该租户下的钱包账户），租户 + 账户两个条件同时进
     * {@code WHERE}，跨校翻不到别人的提现，也不用把用户→账户的映射塞进仓储。
     *
     * @param cursor 上一页游标（{@code CursorCodec} 签发），{@code null} 表示第一页
     */
    default CursorPage<SettlementRecord> findWithdrawalsByPayerAccount(long tenantId, PublicId payerAccountId,
                                                                       String cursor, int pageSize) {
        return findWithdrawalsByPayerAccount(tenantId, payerAccountId, cursor, pageSize, Set.of());
    }

    /** 状态谓词必须先于 limit 执行，空集合表示不筛选。 */
    CursorPage<SettlementRecord> findWithdrawalsByPayerAccount(long tenantId, PublicId payerAccountId, String cursor,
                                                               int pageSize, Set<SettlementRecord.State> states);

    /**
     * 管理端提现队列（V77）：本校全部用户的 WITHDRAWAL 结算单，按 ID（UUIDv7 创建序）倒序翻页。
     * 状态谓词必须先于 limit 执行，空集合表示不筛选。
     */
    CursorPage<SettlementRecord> findWithdrawalsByTenant(long tenantId, String cursor, int pageSize,
                                                         Set<SettlementRecord.State> states);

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
