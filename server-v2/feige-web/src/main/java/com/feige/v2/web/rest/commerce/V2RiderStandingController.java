package com.feige.v2.web.rest.commerce;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.RiderApplicationService;
import com.feige.v2.commerce.application.RiderApplicationService.EligibilityView;
import com.feige.v2.commerce.domain.errand.RiderDocument;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 骑手"我此刻能不能接单"（契约 {@code getMyRiderEligibility}，即
 * {@code GET /api/v2/errand/riders/me/eligibility}）。
 *
 * <p>本类只注册这一条路由：骑手档案的 {@code GET/PUT /errand/riders/me} 与
 * {@code PUT /errand/riders/me/eligibility}（提交/更新资质材料）属于骑手自服务竖切，
 * 由 {@code RiderApplicationService} 的对应写用例接。
 *
 * <p>判定也不在这里：结论来自 {@link RiderApplicationService#myEligibility}，它内部走
 * {@code RiderEligibilityPort.evaluateStanding}（与真正接单<b>同一个实现、同一个判据顺序</b>），
 * 当日已接单量按 {@code errand_order.accepted_at} 事实统计。之所以复用那条用例而不是在本类里
 * 直连端口自己算一遍：页面显示"还能接 3 单"而接单时被拒，是最难自证的骑手纠纷——两处必须同源。
 *
 * <h2>契约与领域的事实差</h2>
 * <ul>
 *   <li>{@code requiredDocuments} 省略：领域没有"这个资质等级要求哪几类材料"的规则
 *       （{@code RiderQualification} 只携带等级与批准/停用事实），要下发就得先由平台声明要求集，
 *       那是一项新规则而不是缺一次映射；</li>
 *   <li>{@code denialCodes} 给的是<b>契约稳定错误码</b>，与领域的 {@link RiderEligibility.Decision}
 *       不是一对一（契约没有"超出服务时段""当日配额用满"专属位），映射见 {@link #denialCodeOf}；
 *       领域原话在 {@code reasons} 里，两栏合起来才不丢信息；</li>
 *   <li>领域结论里还有骑手等级、可服务时段、当日单量与配额上限，但契约 {@code RiderEligibility} 是
 *       {@code additionalProperties: false} 的七个字段，<b>没有位置承载</b>，因此不下发
 *       （需契约补位，见交付报告），不把它们塞进 {@code reasons} 凑数。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v2/errand/riders/me")
public class V2RiderStandingController {

    private final RiderApplicationService riders;

    public V2RiderStandingController(RiderApplicationService riders) {
        this.riders = Objects.requireNonNull(riders, "riders");
    }

    /**
     * 我的接单资质（契约 {@code GET /api/v2/errand/riders/me/eligibility}）。
     *
     * <p>没有 404 分支：还没有骑手档案本身就是一个判定（{@code RIDER_INACTIVE} + "尚无骑手档案，
     * 先在资质页提交材料"），页面据此引导去提交材料；翻成 404 会把"还没申请"与"账号不存在"混成
     * 同一个答案。
     */
    @GetMapping("/eligibility")
    public RiderEligibilityContract getMyRiderEligibility(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return viewOf(riders.myEligibility(actor));
    }

    /** 契约 {@code RiderEligibility}。 */
    public record RiderEligibilityContract(boolean eligible, List<ErrorCode> denialCodes, List<String> reasons,
                                           List<String> requiredDocuments, List<String> submittedDocuments,
                                           String acceptedTermsVersion, Instant evaluatedAt) {
    }

    static RiderEligibilityContract viewOf(EligibilityView eligibility) {
        return new RiderEligibilityContract(eligibility.eligible(),
                eligibility.eligible() ? null : List.of(denialCodeOf(eligibility.decision())),
                eligibility.reasons().isEmpty() ? null : eligibility.reasons(), null,
                eligibility.submittedDocuments().isEmpty() ? null
                        : eligibility.submittedDocuments().stream().map(RiderDocument.Type::name).toList(),
                eligibility.acceptedTermsVersion(), eligibility.evaluatedAt());
    }

    /**
     * 领域判定 → 契约稳定错误码。账号事实有精确对应（未激活/封禁/跨校），
     * 时段、等级、距离、配额在契约 {@code ErrorCode} 里没有专属位，统一落到
     * {@code ERRAND_RIDER_NOT_ELIGIBLE}——它是契约里唯一"骑手资质不符合"的码，
     * 差在哪一项由 {@code reasons} 里的领域原话说明。
     *
     * <p>{@code ELIGIBLE} 走到这里属于装配错误（上层已按 eligible 分支），显式 500 而不是静默给个码：
     * "可接单却被标成被拒"这种错必须在开发期就炸出来。
     */
    private static ErrorCode denialCodeOf(RiderEligibility.Decision decision) {
        return switch (decision) {
            case RIDER_INACTIVE -> ErrorCode.ACCOUNT_NOT_ACTIVE;
            case RIDER_BANNED -> ErrorCode.ACCOUNT_DISABLED;
            case CAMPUS_MISMATCH -> ErrorCode.TENANT_MISMATCH;
            case TIER_TOO_LOW, OUT_OF_SERVICE_WINDOW, DISTANCE_EXCEEDED, DAILY_QUOTA_EXCEEDED ->
                    ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE;
            case ELIGIBLE -> throw ErrorCode.INTERNAL_ERROR.of("可接单的结论不应进入拒绝码映射");
        };
    }
}
