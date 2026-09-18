package com.feige.v2.money.domain.ledger;

/**
 * 账户性质决定借贷方向对余额的作用（{@code increasesOn}）。
 *
 * <p>同一 {@link LedgerAccountType} 可以按性质开两套账：例如 AI_TOKEN 在用户名下是 ASSET
 * （额度余额），在平台名下是 LIABILITY（已发放未消耗额度池）。只有把性质放在账户上而不是类型上，
 * 额度和积分类结算才能在单一币种内做到借贷自平。
 */
public enum AccountNature {

    /** 资产：借方增加余额（平台备付金、渠道在途资金、用户额度/积分）。 */
    ASSET(LedgerDirection.DEBIT),
    /** 负债：贷方增加余额（用户钱包余额、平台代持担保资金、待退资金）。 */
    LIABILITY(LedgerDirection.CREDIT),
    /** 收入：贷方增加余额（已确认的平台收入）。 */
    REVENUE(LedgerDirection.CREDIT);

    private final LedgerDirection normalSide;

    AccountNature(LedgerDirection normalSide) {
        this.normalSide = normalSide;
    }

    /** 余额增加时记入的方向。 */
    public LedgerDirection increasesOn() {
        return normalSide;
    }

    /** 余额减少时记入的方向。 */
    public LedgerDirection decreasesOn() {
        return normalSide.opposite();
    }

    public boolean increasesWith(LedgerDirection direction) {
        return direction == normalSide;
    }
}
