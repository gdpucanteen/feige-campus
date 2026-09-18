package com.feige.v2.money.domain.ledger;

/**
 * 余额槽位。冻结不是"改一个字段"，而是同一账户内 AVAILABLE 与 FROZEN 两个槽位之间的双式转移
 * （一借一贷），因此冻结金额天然留在账本里可审计，也保证"冻结的钱不可支出"由链式余额强制。
 */
public enum LedgerBalanceSlot {

    AVAILABLE,
    FROZEN;

    public LedgerBalanceSlot opposite() {
        return this == AVAILABLE ? FROZEN : AVAILABLE;
    }
}
