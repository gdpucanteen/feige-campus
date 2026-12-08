package com.feige.v2.web.rest.trade;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandListingAppealApplicationService;
import com.feige.v2.commerce.port.SecondhandListingAppealRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** 卖家对最近一次驳回/违规下架决定提交一次独立申诉。 */
@RestController
@RequestMapping("/api/v2/secondhand/listings/{listingId}/appeal")
public final class V2SecondhandListingAppealController {

    private final SecondhandListingAppealApplicationService appeals;

    public V2SecondhandListingAppealController(SecondhandListingAppealApplicationService appeals) {
        this.appeals = Objects.requireNonNull(appeals, "appeals");
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AppealView submit(@PathVariable String listingId, @RequestBody @Valid SubmitRequest body,
                             HttpServletRequest request) {
        ActiveTenant seller = V2Requests.tenant(request);
        IdempotencyKey key = requireKey(request);
        List<PublicId> mediaIds = body.mediaIds().stream().map(V2SecondhandListingAppealController::requireId).toList();
        return AppealView.of(appeals.submitForLatestDecision(seller, requireId(listingId), body.submissionText(),
                mediaIds, key));
    }

    @GetMapping
    public AppealView mine(@PathVariable String listingId, HttpServletRequest request) {
        ActiveTenant seller = V2Requests.tenant(request);
        return appeals.mine(seller, requireId(listingId)).map(AppealView::of)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("该商品尚未提交申诉"));
    }

    public record SubmitRequest(@NotBlank @Size(min = 10, max = 2000) String submissionText,
                                @Size(max = 9) List<String> mediaIds) {
        public SubmitRequest {
            mediaIds = mediaIds == null ? List.of() : List.copyOf(mediaIds);
        }
    }

    public record AppealView(String id, String listingId, String sourceReviewId, String submissionText,
                             Instant submittedAt, List<String> mediaIds, String outcome, Instant decidedAt,
                             String decisionReason) {
        static AppealView of(SecondhandListingAppealRepository.Appeal appeal) {
            return new AppealView(appeal.appealId().value(), appeal.listingId().value(),
                    appeal.sourceReviewId().value(), appeal.submissionText(), appeal.submittedAt(),
                    appeal.mediaIds().stream().map(PublicId::value).toList(),
                    appeal.outcome() == null ? null : appeal.outcome().name(), appeal.decidedAt(),
                    appeal.decisionReason());
        }
    }

    static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) throw ErrorCode.VALIDATION_FAILED.of("资源 ID 格式不合法");
        return PublicId.parse(raw);
    }

    private static IdempotencyKey requireKey(HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) throw ErrorCode.VALIDATION_FAILED.of("提交申诉必须携带 Idempotency-Key 头");
        return key;
    }
}
