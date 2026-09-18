package com.feige.v2.money.domain.ledger;

/**
 * 借贷方向。分录必须显式记录 DEBIT/CREDIT，而不是正负号：
 * 账户余额是增还是减，取决于账户性质（{@link AccountNature}）而不是符号，
 * 用符号表达会让"同一个字段既表示资金流向又表示加减"，历史上导致过退款方向写反。
 */
public enum LedgerDirection {

    DEBIT,
    CREDIT;

    public LedgerDirection opposite() {
        return this == DEBIT ? CREDIT : DEBIT;
    }

    public long sign() {
        return this == DEBIT ? 1L : -1L;
    }
}
