package com.feige.v2.commerce.domain.policy;

import java.time.Duration;
import java.util.Objects;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;

/**
 * 二手议价时限（owner 2026-11-12：这些天数/小时数由运营在后台自己配，代码里不写死）。
 *
 * <p>两个窗口：
 * <ul>
 *   <li><b>还价有效期</b>：买家发出还价后多少小时内卖家不处理就自动过期（默认 24 小时）；</li>
 *   <li><b>接受后下单时限</b>：卖家接受还价后，买家必须在这个窗口内下单，否则报价自动过期、商品回到可买
 *       （默认 2 小时）——留太短买家来不及付款，留太长商品被别人买走会变成"接了单却下不了"。</li>
 * </ul>
 *
 * <p>取值域：还价有效期 1~72 小时、接受后 1~24 小时。0 不表达"不过期"——无限期报价会把商品长期占在
 * 一条悬空议价里，卖家既不能卖也不能改价；真要关掉议价由前端/策略层决定，不在这个配置里表达。
 */
public record SecondhandTradeTiming(int offerTtlHours, int acceptedTtlHours) {

    public static final int MAX_OFFER_TTL_HOURS = 72;
    public static final int MAX_ACCEPTED_TTL_HOURS = 24;

    /** 运营没配过时的种子值：24 小时 / 2 小时（与 V131 上线以来的固定常量一致）。 */
    public static final SecondhandTradeTiming DEFAULTS = new SecondhandTradeTiming(24, 2);

    public SecondhandTradeTiming {
        Invariant.check(offerTtlHours >= 1 && offerTtlHours <= MAX_OFFER_TTL_HOURS, ErrorCode.VALIDATION_FAILED,
                "还价有效期必须在 1~" + MAX_OFFER_TTL_HOURS + " 小时之间，收到 " + offerTtlHours);
        Invariant.check(acceptedTtlHours >= 1 && acceptedTtlHours <= MAX_ACCEPTED_TTL_HOURS,
                ErrorCode.VALIDATION_FAILED,
                "接受后下单时限必须在 1~" + MAX_ACCEPTED_TTL_HOURS + " 小时之间，收到 " + acceptedTtlHours);
    }

    public static SecondhandTradeTiming of(int offerTtlHours, int acceptedTtlHours) {
        return new SecondhandTradeTiming(offerTtlHours, acceptedTtlHours);
    }

    public Duration offerTtl() {
        return Duration.ofHours(offerTtlHours);
    }

    public Duration acceptedTtl() {
        return Duration.ofHours(acceptedTtlHours);
    }
}

