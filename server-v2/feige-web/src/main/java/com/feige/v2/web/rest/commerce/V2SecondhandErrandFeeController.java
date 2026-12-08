package com.feige.v2.web.rest.commerce;

import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.application.SecondhandErrandPricingService;
import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 二手闲置发起的跑腿「智能估算运费」（V164 配套，契约 {@code GET /api/v2/errand/secondhand-fee}）。
 *
 * <p>发布商品页在卖家填完重量后调这里拿"这一趟大概多少钱"，展示成"智能估算运费 ¥X"；
 * 卖家只需要选"包邮（我承担）"还是"买家承担"，价格不用他填——价目表是运营在后台配的唯一事实。
 *
 * <p>为什么不在这里报错：超重/未开启是**可以正常展示的状态**（页面要显示"超出可服务重量、需联系客服"），
 * 用 200 + {@code priceable=false} 表达比让页面 catch 一个 400 更容易做对；真正下单时由
 * {@code resolveFeeOrThrow} 硬拒，展示面不承担下单闸门。
 */
@RestController
@RequestMapping("/api/v2/errand")
public class V2SecondhandErrandFeeController {

    /** 与后台档位表同一上限：1 吨。越界按参数错误拒绝（不是"超重转人工"）。 */
    private static final int MAX_WEIGHT_GRAMS = 1_000_000;

    private final SecondhandErrandPricingService pricing;
    private volatile com.feige.v2.contracts.access.ActionDecisionPort actionDecisions;

    @org.springframework.beans.factory.annotation.Autowired
    void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        this.actionDecisions = Objects.requireNonNull(actionDecisions, "actionDecisions");
    }

    public V2SecondhandErrandFeeController(SecondhandErrandPricingService pricing) {
        this.pricing = Objects.requireNonNull(pricing, "pricing");
    }

    /**
     * 契约 {@code SecondhandErrandFeeEstimate}。
     *
     * @param enabled          本校是否开启"二手闲置叫跑腿"；false 时 {@code priceable} 也是 false，页面隐藏入口
     * @param priceable        这个重量能不能报出价；false 的原因看 {@code overHeaviest} / {@code enabled}
     * @param feeMinor         这一趟跑腿费（分，佣金已含在价内）；不能报价时为 null
     * @param tierNo           命中的档位序号；不能报价时为 null
     * @param tierMaxWeightGrams 命中档位的重量上限；不能报价时为 null
     * @param requestedGrams   请求的重量（0 = 没填，按默认重量估）
     * @param defaultedWeight  是否"没填重量、按 3kg 默认档估的价"，页面必须提示
     * @param overHeaviest     是否超过后台配置的最重档（页面提示联系客服人工报价）
     * @param heaviestGrams    后台配置的最重档（用于文案"最重支持 X kg"）
     * @param defaultFeeBearer 后台配的默认承担方，发布页做默认选中
     */
    public record SecondhandErrandFeeEstimateView(boolean enabled, boolean priceable, Long feeMinor,
                                                  Integer tierNo, Integer tierMaxWeightGrams,
                                                  int requestedGrams, boolean defaultedWeight,
                                                  boolean overHeaviest, int heaviestGrams,
                                                  String defaultFeeBearer, String currency) {
    }

    @GetMapping("/secondhand-fee")
    public SecondhandErrandFeeEstimateView estimate(@RequestParam(defaultValue = "0") int weightGrams,
                                                    HttpServletRequest request) {
        if (weightGrams < 0 || weightGrams > MAX_WEIGHT_GRAMS) {
            throw ErrorCode.VALIDATION_FAILED.of(
                    "weightGrams 必须落在 0~" + MAX_WEIGHT_GRAMS + ": " + weightGrams);
        }
        ActiveTenant actor = V2Requests.tenant(request);
        if (actionDecisions != null) actionDecisions.require(actor, null, null,
                com.feige.v2.contracts.access.BusinessAction.ERRAND_QUOTE);
        SecondhandErrandPricing current = pricing.current(actor.tenantId());
        String bearer = current.defaultFeeBearer().name();
        if (!current.enabled()) {
            return new SecondhandErrandFeeEstimateView(false, false, null, null, null, weightGrams, false,
                    false, current.heaviestGrams(), bearer, "CNY");
        }
        Optional<SecondhandErrandPricingService.PricedFee> priced = pricing.resolveFee(actor.tenantId(), weightGrams);
        SecondhandErrandPricingService.PricedFee hit = priced.orElse(null);
        boolean overHeaviest = weightGrams > current.heaviestGrams();
        return new SecondhandErrandFeeEstimateView(true, hit != null,
                hit == null ? null : hit.fee().minor(),
                hit == null ? null : hit.tier().tierNo(),
                hit == null ? null : hit.tier().maxWeightGrams(),
                weightGrams,
                hit != null && hit.defaultedWeight(),
                overHeaviest, current.heaviestGrams(), bearer, "CNY");
    }
}
