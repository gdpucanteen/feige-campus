package com.feige.v2.web.rest.commerce;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandTransactionRatingApplicationService;
import com.feige.v2.commerce.application.SecondhandTransactionRatingApplicationService.RateCommand;
import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating;
import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating.Dimensions;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.security.V2Requests;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Student-only, order-scoped secondhand transaction ratings. */
@RestController
@RequestMapping("/api/v2/secondhand/orders")
public final class V2SecondhandRatingController {
    private final SecondhandTransactionRatingApplicationService ratings;

    public V2SecondhandRatingController(SecondhandTransactionRatingApplicationService ratings) {
        this.ratings = Objects.requireNonNull(ratings, "ratings");
    }

    @PostMapping("/{id}/rating")
    @ResponseStatus(HttpStatus.CREATED)
    public RatingView rate(@PathVariable String id, @RequestBody @Valid RatingRequest body,
                           HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        SecondhandTransactionRating rating = ratings.rate(actor,
                new RateCommand(requireId(id), body.score(),
                        new Dimensions(body.communication(), body.itemAccuracy(), body.handoff()), body.comment()));
        return RatingView.of(rating);
    }

    @GetMapping("/{id}/rating")
    public List<RatingView> list(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return ratings.ratingsForOrder(actor, requireId(id)).stream().map(RatingView::of).toList();
    }

    public record RatingRequest(@Min(0) @Max(100) int score,
                                @Min(0) @Max(100) int communication,
                                @Min(0) @Max(100) int itemAccuracy,
                                @Min(0) @Max(100) int handoff,
                                @Size(max = 500) String comment) {
    }

    public record RatingView(String id, String orderId, String raterId, String rateeId, String side,
                             int score, int communication, int itemAccuracy, int handoff,
                             String comment, Instant createdAt) {
        static RatingView of(SecondhandTransactionRating rating) {
            return new RatingView(rating.ratingId().value(), rating.orderId().value(), rating.raterId().value(),
                    rating.rateeId().value(), rating.side().name(), rating.score(),
                    rating.dimensions().communication(), rating.dimensions().itemAccuracy(),
                    rating.dimensions().handoff(), rating.comment(), rating.createdAt());
        }
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("id must be a UUIDv7");
        }
        return PublicId.parse(raw);
    }
}