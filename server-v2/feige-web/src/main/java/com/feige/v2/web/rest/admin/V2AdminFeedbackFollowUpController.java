package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.FeedbackFollowUpService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v2/admin/feedback/{feedbackId}/follow-up")
public class V2AdminFeedbackFollowUpController {
    private final FeedbackFollowUpService followUp;

    public V2AdminFeedbackFollowUpController(FeedbackFollowUpService followUp) {
        this.followUp = followUp;
    }

    @GetMapping
    public FollowUpView get(@PathVariable String feedbackId, HttpServletRequest request) {
        var actor = V2AdminRequests.administrator(request);
        if (!PublicId.isValid(feedbackId)) throw ErrorCode.VALIDATION_FAILED.of("无效的工单标识");
        var details = followUp.forSupport(actor, PublicId.parse(feedbackId));
        var source = details.source();
        return new FollowUpView(source == null ? null : sourceView(source), details.supplements().stream()
                .map(supplement -> new SupplementView(supplement.id().value(), supplement.body(), supplement.createdAt()))
                .toList(), details.canSupplement());
    }

    private static SourceView sourceView(com.feige.v2.platform.port.FeedbackFollowUpRepository.Source source) {
        return new SourceView(AdminStateVocabulary.requireEmitted("FeedbackSecondhandSource.type", source.type().name(),
                source.id()), source.id().value());
    }

    public record SourceView(String type, String id) { }
    public record SupplementView(String id, String body, Instant createdAt) { }
    public record FollowUpView(@JsonInclude(JsonInclude.Include.NON_NULL) SourceView source,
                               List<SupplementView> supplements, boolean canSupplement) { }
}
