package com.feige.v2.commerce.domain.policy;

import java.time.Duration;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;

/**
 * 二手交易节点时限（V183，owner 2026-11-12："节点什么都可以自己设置"）。
 *
 * <p>二手流程里其余节点时限已经可配：发货/买卖双方自动确认/异议窗口在平台开关页
 * （{@code TradeDeadlinePolicy} 的热键），到账期在 {@code secondhand_payout_hold_settings}，
 * 议价窗口在 {@link SecondhandTradeTiming}。这里补的是最后两个原先写死在代码里的节点：
 * <ul>
 *   <li><b>兜底放款等待</b>：买家已确认收货、货款已进入可放款态但结算还没成功时，平台等这么多天再兜底
 *       放一次（默认 7 天）。它是"结算卡住时的人工兜底闸"，不是到账期——到账期决定"卖家多久能提现"，
 *       这里决定"多久没放款就重试一次"。</li>
 *   <li><b>举证时限</b>：仲裁立案后双方必须在这个窗口内提交凭证，过了窗口只能按现有材料裁决
 *       （默认 48 小时）。</li>
 * </ul>
 *
 * <p>取值域：兜底等待 1~30 天、举证 1~168 小时。0 不表达"不兜底/不举证"——前者会让结算故障永久悬置，
 * 后者会让仲裁无法收齐凭证；真要关掉兜底应停用结算任务，不在这个配置里表达。
 */
public record SecondhandTradeNodeSettings(int autoReleaseGraceDays, int evidenceHours, int giftClaimHours,
                                          int checkoutQuoteMinutes) {

    public static final int MIN_AUTO_RELEASE_GRACE_DAYS = 1;
    public static final int MAX_AUTO_RELEASE_GRACE_DAYS = 30;
    public static final int MAX_EVIDENCE_HOURS = 168;
    public static final int MIN_GIFT_CLAIM_HOURS = 1;
    public static final int MAX_GIFT_CLAIM_HOURS = 168;
    public static final int DEFAULT_CHECKOUT_QUOTE_MINUTES = 10;
    public static final int MAX_CHECKOUT_QUOTE_MINUTES = 60;

    /** 运营没配过时的种子值：兜底放款 7 天、举证 48 小时、赠送领取 48 小时。 */
    public static final SecondhandTradeNodeSettings DEFAULTS = new SecondhandTradeNodeSettings(7, 48, 48);

    /** 兼容已有调用方：赠送领取期限使用系统默认 48 小时。 */
    public SecondhandTradeNodeSettings(int autoReleaseGraceDays, int evidenceHours) {
        this(autoReleaseGraceDays, evidenceHours, DEFAULTS_GIFT_CLAIM_HOURS);
    }

    public SecondhandTradeNodeSettings(int autoReleaseGraceDays, int evidenceHours, int giftClaimHours) {
        this(autoReleaseGraceDays, evidenceHours, giftClaimHours, DEFAULT_CHECKOUT_QUOTE_MINUTES);
    }

    private static final int DEFAULTS_GIFT_CLAIM_HOURS = 48;

    public SecondhandTradeNodeSettings {
        Invariant.check(autoReleaseGraceDays >= 1 && autoReleaseGraceDays <= MAX_AUTO_RELEASE_GRACE_DAYS,
                ErrorCode.VALIDATION_FAILED,
                "兜底放款等待必须在 1~" + MAX_AUTO_RELEASE_GRACE_DAYS + " 天之间，收到 " + autoReleaseGraceDays);
        Invariant.check(evidenceHours >= 1 && evidenceHours <= MAX_EVIDENCE_HOURS,
                ErrorCode.VALIDATION_FAILED,
                "举证时限必须在 1~" + MAX_EVIDENCE_HOURS + " 小时之间，收到 " + evidenceHours);
        Invariant.check(giftClaimHours >= MIN_GIFT_CLAIM_HOURS && giftClaimHours <= MAX_GIFT_CLAIM_HOURS,
                ErrorCode.VALIDATION_FAILED,
                "赠送领取时限必须在 1~" + MAX_GIFT_CLAIM_HOURS + " 小时之间，收到 " + giftClaimHours);
        Invariant.check(checkoutQuoteMinutes >= 1 && checkoutQuoteMinutes <= MAX_CHECKOUT_QUOTE_MINUTES,
                ErrorCode.VALIDATION_FAILED, "下单报价有效期必须在 1~60 分钟之间");
    }

    public static SecondhandTradeNodeSettings of(int autoReleaseGraceDays, int evidenceHours) {
        return of(autoReleaseGraceDays, evidenceHours, DEFAULTS_GIFT_CLAIM_HOURS);
    }

    public static SecondhandTradeNodeSettings of(int autoReleaseGraceDays, int evidenceHours, int giftClaimHours) {
        return new SecondhandTradeNodeSettings(autoReleaseGraceDays, evidenceHours, giftClaimHours);
    }

    public Duration autoReleaseGrace() {
        return Duration.ofDays(autoReleaseGraceDays);
    }

    public Duration evidenceWindow() {
        return Duration.ofHours(evidenceHours);
    }

    public Duration giftClaimWindow() {
        return Duration.ofHours(giftClaimHours);
    }

    public Duration checkoutQuoteWindow() {
        return Duration.ofMinutes(checkoutQuoteMinutes);
    }
}
