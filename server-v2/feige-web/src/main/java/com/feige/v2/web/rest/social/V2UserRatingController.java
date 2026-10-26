package com.feige.v2.web.rest.social;

import com.feige.v2.commerce.application.UserReputationApplicationService;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户好评率 C 端入口（V115 起替代原信用分）。
 *
 * <p>好评率 = 收到的好评数 / 收到的评价总数（跑腿 + 二手评价跨校汇总）。两条同形路由：
 * <ul>
 *   <li>{@code GET /api/v2/me/rating}：本人视角（"我的"页）；</li>
 *   <li>{@code GET /api/v2/users/{id}/rating}：看任意账号（骑手卡片 / 卖家名片）。</li>
 * </ul>
 * 登录用户即可访问；空评价返回 totalCount=0、rating="暂无评价"。只做读投影，
 * 好评/差评事实在评价提交时落库。
 */
@RestController
@RequestMapping("/api/v2")
public class V2UserRatingController {

    private final UserReputationApplicationService reputation;

    public V2UserRatingController(UserReputationApplicationService reputation) {
        this.reputation = java.util.Objects.requireNonNull(reputation, "reputation");
    }

    /** 我的好评率。 */
    @GetMapping("/me/rating")
    public RatingView myRating(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return toView(reputation.ratingOf(actor.actorId()));
    }

    /** 某账号的好评率。 */
    @GetMapping("/users/{id}/rating")
    public RatingView rating(@PathVariable("id") String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        java.util.Objects.requireNonNull(actor, "actor");
        if (!PublicId.isValid(id)) {
            throw ErrorCode.VALIDATION_FAILED.of("用户 id 必须是合法 UUID");
        }
        return toView(reputation.ratingOf(PublicId.parse(id)));
    }

    private static RatingView toView(UserReputationApplicationService.RatingView view) {
        return new RatingView(view.positiveCount(), view.totalCount(), view.rate(), view.rating());
    }

    /** 好评率视图（契约 {@code UserRating}）。 */
    public record RatingView(long positiveCount, long totalCount, double rate, String rating) {
    }
}
