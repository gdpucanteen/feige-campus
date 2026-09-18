package com.feige.v2.money.domain.ledger;

import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 记账意图（尚未落账的一条腿）：只知道"哪个账户、哪个槽位、借还是贷、多少金额"，
 * 余额快照由 {@link LedgerPosting#build} 按链推导，业务代码永远不需要自己算余额。
 *
 * @param reversalOf 红冲腿指向被冲销的原分录；普通腿为 {@code null}
 */
public record LedgerLeg(
        PublicId accountId,
        LedgerDirection direction,
        LedgerBalanceSlot slot,
        Money amount,
        LedgerSourceType sourceType,
        PublicId sourceId,
        PublicId reversalOf) {

    public LedgerLeg {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(slot, "slot");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(sourceType, "sourceType");
        Objects.requireNonNull(sourceId, "sourceId");
        if (amount.isNegative() || amount.isZero()) {
            throw ErrorCode.LEDGER_IMBALANCE.of("记账腿金额必须为正: " + amount);
        }
    }

    public AccountSlot slotKey() {
        return new AccountSlot(accountId, slot);
    }

    public Money delta(AccountNature nature) {
        return nature.increasesWith(direction) ? amount : amount.negate();
    }

    /** 余额增加方向的腿（用于冻结/支出可行性判断）。 */
    public boolean increasesBalance(AccountNature nature) {
        return nature.increasesWith(direction);
    }

    @Override
    public String toString() {
        return accountId + "/" + slot + "/" + direction + "/" + amount + "/" + sourceType;
    }
}
