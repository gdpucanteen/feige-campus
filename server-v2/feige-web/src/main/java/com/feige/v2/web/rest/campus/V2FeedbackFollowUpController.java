package com.feige.v2.web.rest.campus;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.FeedbackFollowUpService;
import com.feige.v2.platform.port.FeedbackFollowUpRepository.Source;
import com.feige.v2.platform.port.FeedbackFollowUpRepository.SourceType;
import com.feige.v2.platform.port.FeedbackFollowUpRepository.Supplement;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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

@RestController
@RequestMapping("/api/v2")
public class V2FeedbackFollowUpController {
    private final FeedbackFollowUpService followUp;

    public V2FeedbackFollowUpController(FeedbackFollowUpService followUp) {
        this.followUp = followUp;
    }

    @PostMapping("/feedback/secondhand")
    @ResponseStatus(HttpStatus.CREATED)
    public V2CampusController.FeedbackReceiptView submit(@Valid @RequestBody LinkedFeedbackRequest body,
                                                          HttpServletRequest request) {
        var ticket = followUp.submit(V2Requests.tenant(request), body.category().name(), body.body(),
                new Source(body.source().type(), body.source().id()), requireKey(request));
        return new V2CampusController.FeedbackReceiptView(ticket.id().value(), ticket.state(), ticket.createdAt(),
                ticket.responseDeadline(), ticket.resolutionDeadline());
    }

    @GetMapping("/feedback/{feedbackId}/follow-up")
    public FollowUpView mine(@PathVariable String feedbackId, HttpServletRequest request) {
        return FollowUpView.of(followUp.mine(V2Requests.tenant(request), ticketId(feedbackId)));
    }

    @PostMapping("/feedback/{feedbackId}/follow-up")
    @ResponseStatus(HttpStatus.CREATED)
    public SupplementView append(@PathVariable String feedbackId, @Valid @RequestBody SupplementRequest body,
                                 HttpServletRequest request) {
        return SupplementView.of(followUp.supplement(V2Requests.tenant(request), ticketId(feedbackId),
                body.body(), requireKey(request)));
    }

    private static PublicId ticketId(String raw) {
        if (!PublicId.isValid(raw)) throw ErrorCode.VALIDATION_FAILED.of("无效的工单标识");
        return PublicId.parse(raw);
    }

    private static IdempotencyKey requireKey(HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) throw ErrorCode.VALIDATION_FAILED.of("工单操作必须携带 Idempotency-Key");
        return key;
    }

    public record LinkedFeedbackRequest(@NotNull V2CampusController.FeedbackCategory category,
                                        @NotBlank @Size(max = 4000) String body,
                                        @NotNull @Valid SourceRequest source) { }

    public record SourceRequest(@NotNull SourceType type, @NotNull PublicId id) { }
    public record SupplementRequest(@NotBlank @Size(max = 4000) String body) { }
    public record SourceView(SourceType type, String id) { }

    public record SupplementView(String id, String body, Instant createdAt) {
        static SupplementView of(Supplement supplement) {
            return new SupplementView(supplement.id().value(), supplement.body(), supplement.createdAt());
        }
    }

    public record FollowUpView(@JsonInclude(JsonInclude.Include.NON_NULL) SourceView source,
                               List<SupplementView> supplements, boolean canSupplement) {
        static FollowUpView of(FeedbackFollowUpService.FollowUp followUp) {
            var source = followUp.source();
            return new FollowUpView(source == null ? null : new SourceView(source.type(), source.id().value()),
                    followUp.supplements().stream().map(SupplementView::of).toList(), followUp.canSupplement());
        }
    }
}
