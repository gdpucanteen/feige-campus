package com.feige.v2.money.domain.ledger;

/**
 * 账本科目。新增科目必须同步 DB 元数据与对账口径，因此集中在此登记。
 *
 * <p>{@code defaultNature} 只是开户默认值：平台侧池账户（AI_TOKEN / SCORE）以 LIABILITY 开户，
 * 用户侧同科目以 ASSET 开户，两者靠性质区分。
 */
public enum LedgerAccountType {

    /** 用户钱包余额：平台对用户的负债。 */
    USER_WALLET(AccountNature.LIABILITY, true),
    /** 平台代持担保资金：待放款给卖家或骑手。 */
    PLATFORM_ESCROW(AccountNature.LIABILITY, false),
    /** 平台已确认收入。 */
    PLATFORM_REVENUE(AccountNature.REVENUE, false),
    /** 已确认平台收入拨付的校园活动补贴负债池。 */
    PLATFORM_SUBSIDY(AccountNature.LIABILITY, false),
    /** 骑手待结算收益：平台对骑手的负债。 */
    RIDER_EARNING(AccountNature.LIABILITY, true),
    /** 待退资金：已承诺退款但尚未完成回退的部分。 */
    REFUND_SUSPENSE(AccountNature.LIABILITY, false),
    /** AI 额度，单位为 TOKEN 类最小计量。 */
    AI_TOKEN(AccountNature.ASSET, false),
    /** 积分，单位为 POINT 类最小计量。 */
    SCORE(AccountNature.ASSET, false),
    /** VIP 未交付负债：已收款未消耗的服务期。 */
    VIP_LIABILITY(AccountNature.LIABILITY, false);

    private final AccountNature defaultNature;
    private final boolean walletProjection;

    LedgerAccountType(AccountNature defaultNature, boolean walletProjection) {
        this.defaultNature = defaultNature;
        this.walletProjection = walletProjection;
    }

    public AccountNature defaultNature() {
        return defaultNature;
    }

    /**
     * 该科目是否需要同步钱包读模型（available/frozen）。
     * 只有用户与骑手可自助查看余额的科目才建读模型，平台侧科目只留在账本里，
     * 避免出现"第二个余额真相"。
     */
    public boolean hasWalletProjection() {
        return walletProjection;
    }

    /** 额度类科目（AI/积分）的对手方是同科目的平台池，而不是现金科目。 */
    public boolean isQuotaLedger() {
        return this == AI_TOKEN || this == SCORE;
    }
}
