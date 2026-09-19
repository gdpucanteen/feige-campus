package com.feige.v2.money.domain.wallet;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 钱包余额读模型（available + frozen + version），是账本槽位的投影，不是事实源。
 *
 * <p>所有变更都返回带 {@code version + 1} 的新实例，仓储以 {@code expectedVersion} 做 CAS；
 * 并发下只有一方写入成功，另一方拿到 {@code OPTIMISTIC_LOCK_CONFLICT} 由上层重放或失败。
 * 变更的幂等由 (businessEventId, accountId) 回执在仓储唯一索引上兜底，见
 * {@code WalletRepository#firstTimeMutation}。
 */
public record WalletAccount(
        PublicId accountId,
        long tenantId,
        PublicId ownerId,
        String currency,
        Money available,
        Money frozen,
        long version,
        Instant updatedAt,
        String lastBusinessEventId) {

    public WalletAccount {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(available, "available");
        Objects.requireNonNull(frozen, "frozen");
        Objects.requireNonNull(updatedAt, "updatedAt");
        // 存储精度是 DATETIME(6)：域内统一截断到微秒，保证投影写读往返相等，
        // 否则"投影与账本同步落地"的回读校验会被纳秒尾巴误伤。
        updatedAt = updatedAt.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        if (tenantId <= 0) {
            throw ErrorCode.TENANT_MISMATCH.of("钱包必须属于具体租户: " + accountId);
        }
        if (available.isNegative() || frozen.isNegative()) {
            throw ErrorCode.LEDGER_IMBALANCE.of("钱包投影出现负余额: " + available + " / " + frozen);
        }
        if (!available.currency().equals(currency) || !frozen.currency().equals(currency)) {
            throw ErrorCode.LEDGER_IMBALANCE.of("钱包投影币种与账户不一致");
        }
    }

    public static WalletAccount open(PublicId accountId, long tenantId, PublicId ownerId,
                                     String currency, Instant openedAt) {
        return new WalletAccount(accountId, tenantId, ownerId, currency,
                Money.ofMinor(0L, currency), Money.ofMinor(0L, currency), 0L, openedAt, null);
    }

    public Money total() {
        return available.add(frozen);
    }

    /**
     * 应用一次变更。
     *
     * @param insufficientCode 余额不足时对外暴露的稳定错误码（提现与退款走不同文案）
     */
    public WalletAccount apply(WalletOperation operation, Money amount, String businessEventId,
                              Instant occurredAt, ErrorCode insufficientCode) {
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(businessEventId, "businessEventId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        return applyProjection(operation.availableDelta(amount), operation.frozenDelta(amount), businessEventId,
                occurredAt, insufficientCode);
    }

    /**
     * 按账本分录推导出的净变化推进投影（投影的唯一推进方式）。
     *
     * <p>增量来自 {@code LedgerPosting.netDeltas()}，因此钱包余额不可能与账本"各算各的"；
     * 结果为负说明账本被写坏，直接失败进入对账而不是四舍五入地覆盖。
     */
    public WalletAccount applyProjection(Money availableDelta, Money frozenDelta, String businessEventId,
                                         Instant occurredAt, ErrorCode insufficientCode) {
        Objects.requireNonNull(availableDelta, "availableDelta");
        Objects.requireNonNull(frozenDelta, "frozenDelta");
        Objects.requireNonNull(businessEventId, "businessEventId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Money nextAvailable = available.add(availableDelta);
        Money nextFrozen = frozen.add(frozenDelta);
        if (nextAvailable.isNegative()) {
            throw insufficientCode.of("钱包 " + accountId + " 可用余额 " + available + " 不足以承载增量 "
                    + availableDelta + "（业务事件 " + businessEventId + "）");
        }
        if (nextFrozen.isNegative()) {
            throw ErrorCode.LEDGER_IMBALANCE.of("钱包 " + accountId + " 冻结槽位出现负值: " + frozen
                    + " + " + frozenDelta + "（业务事件 " + businessEventId + "）");
        }
        return new WalletAccount(accountId, tenantId, ownerId, currency, nextAvailable, nextFrozen,
                version + 1, occurredAt, businessEventId);
    }

    public void requireTenant(long expected) {
        if (tenantId != expected) {
            throw ErrorCode.TENANT_MISMATCH.of("钱包 " + accountId + " 不属于租户 " + expected);
        }
    }

    public void requireCurrency(String expected) {
        if (!currency.equals(expected)) {
            throw ErrorCode.LEDGER_IMBALANCE.of("钱包币种不一致: " + currency + " vs " + expected);
        }
    }
}
