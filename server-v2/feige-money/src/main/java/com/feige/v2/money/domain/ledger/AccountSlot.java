package com.feige.v2.money.domain.ledger;

import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * 余额链的粒度键：同一账户的 AVAILABLE 与 FROZEN 是两条独立的余额链，
 * 因此"上一条 balanceAfter + 本条 delta == 本条 balanceAfter"必须按槽位分别校验。
 */
public record AccountSlot(PublicId accountId, LedgerBalanceSlot slot) {

    public AccountSlot {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(slot, "slot");
    }

    public static AccountSlot available(PublicId accountId) {
        return new AccountSlot(accountId, LedgerBalanceSlot.AVAILABLE);
    }

    public static AccountSlot frozen(PublicId accountId) {
        return new AccountSlot(accountId, LedgerBalanceSlot.FROZEN);
    }
}
