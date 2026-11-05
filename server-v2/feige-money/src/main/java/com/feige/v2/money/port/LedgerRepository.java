package com.feige.v2.money.port;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.money.domain.ledger.AccountNature;
import com.feige.v2.money.domain.ledger.AccountSlot;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerBalance;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerDirection;
import com.feige.v2.money.domain.ledger.LedgerEntry;
import com.feige.v2.money.domain.ledger.LedgerPosting;
import com.feige.v2.money.domain.ledger.LedgerSourceType;

/**
 * 账本仓储：只有"开户、追加、读取"三类动作。
 *
 * <p>接口上不存在 update/delete，也不存在"设置余额"的方法——余额由分录推导，
 * 检查点快照只是加速。{@link #append} 必须原子完成三件事：
 * <ol>
 *   <li>以 {@code businessEventId} 唯一索引判定首次/重放；</li>
 *   <li>以 {@code expectedCheckpointVersions} 做条件更新，防止基于旧余额的并发写入；</li>
 *   <li>整批分录要么全部落地要么全部不落地（一个业务事实不可半落账）。</li>
 * </ol>
 */
public interface LedgerRepository {

    /** 幂等开户：同 accountId 已存在时返回既有配置，不覆盖。 */
    LedgerAccount openAccount(LedgerAccount account);

    /**
     * 更新账户<b>配置</b>（风控冻结标志等），必须带 version CAS。
     *
     * <p>接口上没有"更新余额"的方法：余额只能由 {@link #append} 的分录推进。
     */
    LedgerAccount updateAccount(LedgerAccount account, long expectedVersion);

    Optional<LedgerAccount> findAccount(PublicId accountId);

    default LedgerAccount requireAccount(PublicId accountId) {
        return findAccount(accountId).orElseThrow(
                () -> ErrorCode.RESOURCE_NOT_FOUND.of("账本账户不存在: " + accountId));
    }

    /** 批量取账户；任一缺失即整体失败，避免半套账户参与记账。 */
    default Map<PublicId, LedgerAccount> accountsOf(Collection<PublicId> accountIds) {
        Map<PublicId, LedgerAccount> result = new java.util.LinkedHashMap<>();
        for (PublicId accountId : accountIds) {
            result.put(accountId, requireAccount(accountId));
        }
        return result;
    }

    /** 用户侧科目按归属者定位（同一 owner 同一科目同一币种唯一）。 */
    Optional<LedgerAccount> findAccountByOwner(long tenantId, LedgerAccountType type, PublicId ownerId);

    /**
     * 带币种的用户账户定位。同一 owner 同科目可并存多种币种（唯一键含 currency），
     * 只按 owner 取 limit(1) 会由索引顺序决定返回哪一行——支付/结算必须先钉币种。
     * 默认实现对生产适配器只是兜底，Jooq 实现把 currency 下推到 WHERE。
     */
    default Optional<LedgerAccount> findAccountByOwner(long tenantId, LedgerAccountType type, PublicId ownerId,
                                                       String currency) {
        return findAccountByOwner(tenantId, type, ownerId)
                .filter(account -> account.currency().equals(currency));
    }

    /**
     * 平台侧科目定位：以性质区分"用户额度账户(ASSET)"与"平台额度池(LIABILITY)"，
     * 因此同一 type 可以按 (tenantId, type, nature) 唯一解析。
     */
    Optional<LedgerAccount> findPlatformAccount(long tenantId, LedgerAccountType type, AccountNature nature);

    /** 带币种的平台科目定位（同科目多币种时不能靠 limit(1) 猜）。 */
    default Optional<LedgerAccount> findPlatformAccount(long tenantId, LedgerAccountType type, AccountNature nature,
                                                        String currency) {
        return findPlatformAccount(tenantId, type, nature)
                .filter(account -> account.currency().equals(currency));
    }

    default LedgerAccount requirePlatformAccount(long tenantId, LedgerAccountType type, AccountNature nature) {
        return findPlatformAccount(tenantId, type, nature).orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of(
                "租户 " + tenantId + " 缺少 " + type + "/" + nature + " 平台账户"));
    }

    List<LedgerEntry> findByBusinessEvent(String businessEventId);

    /**
     * 按"来源事实 + 租户"读取分录（补偿工单候选原始事件，P0-05）。
     * 租户谓词强制在仓储层：工单只可能展示本校账本里真实存在的来源事实。
     */
    List<LedgerEntry> findEntriesBySource(long tenantId, PublicId sourceId);

    /** 记账前的余额基线（含检查点版本）；未出现过的槽位返回零余额、版本 0。 */
    Map<AccountSlot, LedgerBalance> balancesOf(Collection<AccountSlot> slots);

    /**
     * 追加一整笔分录。
     *
     * @return {@code replayed=true} 表示该 businessEventId 已落账，返回的是首次写入的分录集合
     * @throws com.feige.v2.kernel.error.V2Exception
     *             {@code LEDGER_ENTRY_DUPLICATE}（同幂等键不同内容）、
     *             {@code OPTIMISTIC_LOCK_CONFLICT}（检查点版本已变化）
     */
    AppendResult append(LedgerPosting posting, Map<AccountSlot, Long> expectedCheckpointVersions);

    /**
     * 按账户+槽位游标读分录（时间序）；游标对调用方不透明，由 adapter 用 CursorCodec 签发。
     *
     * @param sourceTypes 只取这些来源的分录；空集合表示不按来源过滤（不是"什么都不返回"）。
     *                    来源是分录落账时固化的事实，筛选不改变任何余额口径。
     */
    CursorPage<LedgerEntry> findEntriesByAccount(PublicId accountId, LedgerBalanceSlot slot,
                                                 Set<LedgerSourceType> sourceTypes, String cursor, int pageSize);

    /**
     * 管理端资金流水：按租户读全部分录（跨账户，含平台现金/担保户/钱包各腿）。
     * 租户谓词来自服务端可信身份上下文，不是调用方参数——跨租户在此结构性不可达。
     *
     * @param sourceTypes 只取这些来源的分录；空集合表示不按来源过滤
     * @param direction   只取该方向的分录；null 表示不过滤
     */
    CursorPage<LedgerEntry> findTenantEntries(long tenantId, Set<LedgerSourceType> sourceTypes,
                                              LedgerDirection direction, String cursor, int pageSize);

    /** 追加结果：首次写入或幂等重放。 */
    record AppendResult(List<LedgerEntry> entries, boolean replayed) {

        public AppendResult {
            entries = List.copyOf(entries);
        }

        public LedgerPosting asPosting(String businessEventId) {
            return LedgerPosting.ofStored(businessEventId, entries);
        }
    }
}
