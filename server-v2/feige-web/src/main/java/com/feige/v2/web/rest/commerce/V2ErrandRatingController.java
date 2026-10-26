package com.feige.v2.web.rest.commerce;

import java.util.List;

import com.feige.v2.commerce.application.ErrandRatingService;
import com.feige.v2.commerce.application.ErrandRatingService.RatingView;
import com.feige.v2.commerce.domain.errand.ErrandRating;
import com.feige.v2.commerce.domain.errand.ErrandRating.RaterRole;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 跑腿订单双向评价（P0-1）：完结订单的参与方互评（星级 1-5 + 词表标签 + 可选文字）。
 *
 * <p>规则：一人一单一次（唯一键裁决 409）；互不可见——对方评价在"自己也提交"或
 * "完结后 7 天窗口关闭"之前不下发（防报复差评）；comment 过租户敏感词词表（命中 400）。
 * 骑手聚合分（万分比整数）供抢单广场展示与后续排序。
 */
@RestController
@RequestMapping("/api/v2/errand")
public class V2ErrandRatingController {

    /** 契约 {@code ErrandRatingSubmitRequest}。 */
    public record ErrandRatingSubmitRequest(
            @NotNull @Min(1) @Max(5) Integer stars,
            @Size(max = ErrandRating.TAGS_MAX) List<String> tags,
            @Size(max = ErrandRating.COMMENT_MAX_LENGTH) String comment) {
    }

    /** 契约 {@code ErrandRatingSideView}（单侧评价）。 */
    public record ErrandRatingSideView(String raterRole, int stars, List<String> tags, String comment,
                                       java.time.Instant createdAt) {
    }

    /** 契约 {@code ErrandRatingOrderView}（参与方读：mine 恒可见，counterpart 受互不可见策略）。 */
    public record ErrandRatingOrderView(ErrandRatingSideView mine, ErrandRatingSideView counterpart,
                                        boolean counterpartHidden, java.time.Instant windowEndsAt,
                                        boolean windowClosed) {
    }

    /** 契约 {@code ErrandRatingSummary}。 */
    public record ErrandRatingSummary(long ratingCount, int avgScoreBp) {
    }

    private final ErrandRatingService ratings;

    public V2ErrandRatingController(ErrandRatingService ratings) {
        this.ratings = ratings;
    }

    @PostMapping("/orders/{id}/rating")
    @ResponseStatus(HttpStatus.CREATED)
    public ErrandRatingSideView submit(@PathVariable String id,
                                       @RequestBody @Valid ErrandRatingSubmitRequest body,
                                       HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        V2Requests.idempotencyKey(request); // 契约 (vi)：写操作必须声明幂等键（重复由唯一键 409 裁决）
        ErrandRating rating = ratings.submit(actor, requireId(id), body.stars(),
                body.tags() == null ? List.of() : body.tags(), body.comment());
        return sideViewOf(rating);
    }

    @GetMapping("/orders/{id}/rating")
    public ErrandRatingOrderView view(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        RatingView view = ratings.viewForParticipant(actor, requireId(id));
        return new ErrandRatingOrderView(
                view.mine() == null ? null : sideViewOf(view.mine()),
                view.counterpart() == null ? null : sideViewOf(view.counterpart()),
                view.counterpartHidden(), view.windowEndsAt(), view.windowClosed());
    }

    @GetMapping("/riders/{accountId}/rating-summary")
    public ErrandRatingSummary summary(@PathVariable String accountId, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request); // 认证闸；聚合分对登录用户开放（抢单广场展示用）
        return summaryOf(ratings.rateeSummary(actor.tenantId(), requireId(accountId)));
    }

    // ------------------------------------------------------------------ 内部

    private static ErrandRatingSideView sideViewOf(ErrandRating rating) {
        RaterRole role = rating.raterRole();
        return new ErrandRatingSideView(role.name(), rating.stars(), rating.tags(), rating.comment(),
                rating.createdAt());
    }

    private static ErrandRatingSummary summaryOf(
            com.feige.v2.commerce.port.ErrandRatingRepository.RateeSummary summary) {
        return new ErrandRatingSummary(summary.ratingCount(), summary.avgScoreBp());
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
