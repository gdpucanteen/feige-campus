package com.feige.v2.money.domain.ledger;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 账本科目（配置聚合，不是余额载体）。
 *
 * <p>为什么没有 {@code balance} 字段：余额只能由分录链推导。任何"直接 set 余额"的写法都会让
 * 账本与余额两套真相，V1 的资金事故根因即在此。{@link #deriveBalance(List)} 是唯一的推导入口，
 * 用于对账时独立重算，与检查点快照 {@link LedgerBalance} 比对。
 *
 * @param ownerId 账户归属者；平台侧科目（备付金、担保、收入、待退、额度池）为 {@code null}
 * @param version 配置版本；冻结/解冻等管理动作走 CAS
 */
public record LedgerAccount(
        PublicId accountId,
        long tenantId,
        LedgerAccountType type,
        AccountNature nature,
        PublicId ownerId,
        String currency,
        boolean frozen,
        long version) {

    public LedgerAccount {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(nature, "nature");
        Objects.requireNonNull(currency, "currency");
        if (tenantId <= 0) {
            throw ErrorCode.TENANT_MISMATCH.of("账本账户必须属于具体租户: " + accountId);
        }
        if (version < 0) {
            throw new IllegalArgumentException("账户版本不得为负");
        }
    }

    public static LedgerAccount open(PublicId accountId, long tenantId, LedgerAccountType type,
                                     PublicId ownerId, String currency) {
        return new LedgerAccount(accountId, tenantId, type, type.defaultNature(), ownerId, currency, false, 0L);
    }

    /** 平台侧池/科目开户：ownerId 为空，性质按调用方指定（例如 AI_TOKEN 池为 LIABILITY）。 */
    public static LedgerAccount openPlatformAccount(PublicId accountId, long tenantId, LedgerAccountType type,
                                                    AccountNature nature, String currency) {
        return new LedgerAccount(accountId, tenantId, type, nature, null, currency, false, 0L);
    }

    public boolean isPlatformOwned() {
        return ownerId == null;
    }

    /**
     * 是否需要维护钱包读模型。
     *
     * <p>平台侧科目（备付金、担保、收入、额度池）即便类型可投影也不建读模型：
     * 它们没有"用户可见余额"，多一份快照只会多一处不一致。
     */
    public boolean projectsToWallet() {
        return type.hasWalletProjection() && ownerId != null;
    }

    public void requireTenant(long expectedTenantId) {
        if (tenantId != expectedTenantId) {
            throw ErrorCode.TENANT_MISMATCH.of(
                    "账户 " + accountId + " 属于租户 " + tenantId + "，当前租户 " + expectedTenantId);
        }
    }

    public void requireCurrency(String expectedCurrency) {
        if (!currency.equals(expectedCurrency)) {
            throw ErrorCode.LEDGER_IMBALANCE.of("币种不一致: " + currency + " vs " + expectedCurrency);
        }
    }

    /** 冻结账户拒绝一切新分录（红冲除外）：风控冻结后仍允许修正错误记账。 */
    public void requireAccepts(LedgerSourceType sourceType) {
        if (frozen && sourceType != LedgerSourceType.REVERSAL) {
            throw ErrorCode.LEDGER_ACCOUNT_FROZEN.of("账户 " + accountId + " 已被风控冻结，拒绝 " + sourceType + " 分录");
        }
    }

    public LedgerAccount withFrozen(boolean newFrozen, long expectedVersion) {
        if (version != expectedVersion) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("账户配置版本已变化: " + accountId);
        }
        return new LedgerAccount(accountId, tenantId, type, nature, ownerId, currency, newFrozen, version + 1);
    }

    /**
     * 从账户全量分录独立重算余额；同一槽位内的分录必须保持追加顺序。
     *
     * <p>对账用途：即使检查点快照被人为改坏，这里也会算出真实余额并标记 {@code chainBroken}，
     * 从而生成补偿工单，而不是自动"修正"余额。
     */
    public DerivedBalances deriveBalance(List<LedgerEntry> chronologicalEntries) {
        Objects.requireNonNull(chronologicalEntries, "entries");
        Map<LedgerBalanceSlot, Money> running = new EnumMap<>(LedgerBalanceSlot.class);
        for (LedgerBalanceSlot slot : LedgerBalanceSlot.values()) {
            running.put(slot, Money.ofMinor(0L, currency));
        }
        boolean chainBroken = false;
        String violation = null;
        for (LedgerEntry entry : chronologicalEntries) {
            if (!entry.accountId().equals(accountId)) {
                throw ErrorCode.LEDGER_IMBALANCE.of("推导余额时混入了其他账户的分录: " + entry.entryId());
            }
            Money expected = apply(running.get(entry.slot()), entry.delta(nature));
            if (expected == null) {
                chainBroken = true;
                violation = violation == null ? "分录 " + entry.entryId() + " 使余额为负" : violation;
                continue;
            }
            if (!expected.equals(entry.balanceAfter())) {
                chainBroken = true;
                violation = violation == null
                        ? "余额链断裂：" + entry.entryId() + " 记录 " + entry.balanceAfter() + "，重算应为 " + expected
                        : violation;
            }
            running.put(entry.slot(), entry.balanceAfter());
        }
        Money available = running.get(LedgerBalanceSlot.AVAILABLE);
        Money frozen = running.get(LedgerBalanceSlot.FROZEN);
        return new DerivedBalances(available, frozen, chainBroken, violation, chronologicalEntries.size());
    }

    private Money apply(Money current, Money delta) {
        long next = current.minor() + delta.minor();
        return next < 0 ? null : Money.ofMinor(next, currency);
    }

    /**
     * 账本推导余额。
     *
     * @param chainBroken 分录链是否与账户历史不一致（对账差异信号，不自动修复）
     */
    public record DerivedBalances(Money available, Money frozen, boolean chainBroken, String violation, int entryCount) {

        public Money total() {
            return available.add(frozen);
        }
    }
}
