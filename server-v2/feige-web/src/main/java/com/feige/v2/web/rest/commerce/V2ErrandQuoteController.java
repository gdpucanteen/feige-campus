package com.feige.v2.web.rest.commerce;

import com.feige.v2.commerce.application.ErrandFulfillmentConfigService;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 跑腿悬赏建议价（V100，P0-3 对标美团计价器的校园口径）：
 * 按本校已发布配置的静态系数公式（起步价含首公里 + 超出公里线性加价，结果夹在费用区间内）
 * 给发单人一个参考价——只做引导，不改变悬赏自主定价与下单闸门。
 *
 * <p>与 {@link V2ErrandOrderController} 同族但路径前缀不同（/errand/quote 独立于订单资源），
 * 故按仓库子域拆分先例单列。未发布履约策略 503 fail-closed，与发单同口径。
 */
@RestController
@RequestMapping("/api/v2/errand")
public class V2ErrandQuoteController {

    /** 校园封闭场景单程 sanity 上限：50km。越界按参数错误拒绝（契约 query 同域）。 */
    private static final int MAX_DISTANCE_METERS = 50_000;

    private final ErrandFulfillmentConfigService fulfillmentConfigs;

    public V2ErrandQuoteController(ErrandFulfillmentConfigService fulfillmentConfigs) {
        this.fulfillmentConfigs = fulfillmentConfigs;
    }

    /**
     * 契约 {@code ErrandQuoteView}（currency 恒 CNY，与订单费用币种锁同口径；etaMinutes 为展示预估；
     * itemValueCeilingMinor 是本校价值声明上限（V147），发布页据此提示与本地校验，0 = 本校不收价值声明）。
     */
    public record ErrandQuoteView(long suggestedFeeMinor, long minFeeMinor, long maxFeeMinor,
                                  int distanceKmBilled, String formulaVersion, int etaMinutes, String currency,
                                  long itemValueCeilingMinor) {
    }

    @GetMapping("/quote")
    public ErrandQuoteView quote(@RequestParam int distanceMeters, HttpServletRequest request) {
        if (distanceMeters < 0 || distanceMeters > MAX_DISTANCE_METERS) {
            throw ErrorCode.VALIDATION_FAILED.of(
                    "distanceMeters 必须落在 0~" + MAX_DISTANCE_METERS + ": " + distanceMeters);
        }
        ActiveTenant actor = V2Requests.tenant(request);
        ErrandFulfillmentConfigService.QuoteView view = fulfillmentConfigs.quote(actor.tenantId(), distanceMeters)
                .orElseThrow(() -> ErrorCode.CAPABILITY_NOT_CONFIGURED.of("本校尚未发布跑腿履约策略，暂不能报价"));
        return new ErrandQuoteView(view.suggestedFeeMinor(), view.minFeeMinor(), view.maxFeeMinor(),
                view.distanceKmBilled(), view.formulaVersion(), view.etaMinutes(), "CNY",
                view.itemValueCeilingMinor());
    }
}
