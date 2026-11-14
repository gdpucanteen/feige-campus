package com.feige.v2.commerce.domain.policy;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;

/**
 * 售后冻结天数（owner 2026-11-10：天数由运营自己在后台配，代码里不写死）。
 *
 * <p>口径是"订单彻底完结前不放款"：确认收货只是"买家认了"，这笔货款再等
 * {@code holdDays} 天才可提现；这期间仲裁裁决退款直接从冻结里扣，平台不需要向卖家追偿。
 *
 * <p>合法区间 0..{@value MAX_DAYS}：0 = 关闭冻结（确认收货即放款）；上限 30 天防止配置手滑把
 * 卖家回款冻成一个月——那已经不是"售后保障"，是占款。
 */
public record SecondhandPayoutHoldSettings(int holdDays) {

    public static final int MAX_DAYS = 30;
    public static final int DEFAULT_DAYS = 1;

    /** 运营没配过时的种子值：1 天（这类单绝大多数一天内就完结，争议单靠"顺延到结案"兜）。 */
    public static final SecondhandPayoutHoldSettings DEFAULTS = new SecondhandPayoutHoldSettings(DEFAULT_DAYS);

    public SecondhandPayoutHoldSettings {
        Invariant.check(holdDays >= 0 && holdDays <= MAX_DAYS, ErrorCode.VALIDATION_FAILED,
                "售后冻结天数必须在 0.." + MAX_DAYS + " 之间，收到 " + holdDays);
    }

    public static SecondhandPayoutHoldSettings of(int holdDays) {
        return new SecondhandPayoutHoldSettings(holdDays);
    }

    /** 这笔货款的解冻时刻；0 天 = 立即（返回 {@code confirmedAt} 本身，不做事后追加）。 */
    public Instant holdUntil(Instant confirmedAt) {
        Objects.requireNonNull(confirmedAt, "confirmedAt");
        return holdDays == 0 ? confirmedAt : confirmedAt.plus(Duration.ofDays(holdDays));
    }

    public boolean enabled() {
        return holdDays > 0;
    }
}
