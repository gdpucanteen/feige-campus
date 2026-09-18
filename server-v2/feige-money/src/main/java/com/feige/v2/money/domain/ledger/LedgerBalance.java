package com.feige.v2.money.domain.ledger;

import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 账户槽位余额检查点：由分录推导出的"当前余额 + 最后一条分录 + 乐观锁版本"。
 *
 * <p>它只是账本的加速快照，写入时必须带上读取时的 {@code checkpointVersion}，
 * 仓储据此拒绝基于旧余额的并发追加，从而保证并发下资金事实恰好一次。
 */
public record LedgerBalance(PublicId accountId,
                            LedgerBalanceSlot slot,
                            Money balance,
                            PublicId lastEntryId,
                            long entryCount,
                            long checkpointVersion) {

    public LedgerBalance {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(slot, "slot");
        Objects.requireNonNull(balance, "balance");
        if (balance.isNegative()) {
            throw ErrorCode.LEDGER_IMBALANCE.of("账本快照余额为负: " + accountId + " " + slot + " " + balance);
        }
        if (entryCount < 0 || checkpointVersion < 0) {
            throw new IllegalArgumentException("账本快照计数与版本不得为负");
        }
    }

    public static LedgerBalance empty(PublicId accountId, LedgerBalanceSlot slot, String currency, long version) {
        return new LedgerBalance(accountId, slot, Money.ofMinor(0L, currency), null, 0L, version);
    }

    public AccountSlot key() {
        return new AccountSlot(accountId, slot);
    }

    LedgerBalance advance(LedgerEntry entry) {
        return new LedgerBalance(accountId, slot, entry.balanceAfter(), entry.entryId(),
                entryCount + 1, checkpointVersion + 1);
    }
}
