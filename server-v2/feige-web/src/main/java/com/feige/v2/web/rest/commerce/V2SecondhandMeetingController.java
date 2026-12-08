package com.feige.v2.web.rest.commerce;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.feige.v2.commerce.application.SecondhandMeetingService;
import com.feige.v2.commerce.application.SecondhandMeetingService.AvailableSlots;
import com.feige.v2.commerce.application.SecondhandMeetingService.PublicDirectory;
import com.feige.v2.commerce.application.SecondhandMeetingNegotiationService;
import com.feige.v2.commerce.application.SecondhandMeetingNegotiationService.History;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy.Snapshot;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v2/secondhand")
public class V2SecondhandMeetingController {
    private final SecondhandMeetingService meetings;
    private final SecondhandMeetingNegotiationService negotiations;

    public V2SecondhandMeetingController(SecondhandMeetingService meetings,
            SecondhandMeetingNegotiationService negotiations) {
        this.meetings = meetings;
        this.negotiations = negotiations;
    }

    @GetMapping("/meeting-places")
    public PublicDirectory directory(HttpServletRequest request) {
        return meetings.directory(V2Requests.tenant(request));
    }

    @GetMapping("/meeting-places/{placeCode}/slots")
    public AvailableSlots slots(@PathVariable String placeCode, HttpServletRequest request) {
        return meetings.slots(V2Requests.tenant(request), placeCode);
    }

    @GetMapping("/orders/{id}/meeting")
    public MeetingResponse view(@PathVariable String id, HttpServletRequest request, HttpServletResponse response) {
        if (!PublicId.isValid(id)) throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        response.setHeader("Cache-Control", "private, no-store");
        return meetings.orderMeeting(V2Requests.tenant(request), PublicId.parse(id))
                .map(view -> new MeetingResponse(view.meeting(), view.available()))
                .orElseGet(() -> new MeetingResponse(null, false));
    }

    @GetMapping("/orders/{id}/meeting/negotiations")
    public History history(@PathVariable String id, HttpServletRequest request, HttpServletResponse response) {
        if (!PublicId.isValid(id)) throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        response.setHeader("Cache-Control", "private, no-store");
        return negotiations.history(V2Requests.tenant(request), PublicId.parse(id));
    }

    @PostMapping("/orders/{id}/meeting/proposals")
    public History propose(@PathVariable String id, @jakarta.validation.Valid @RequestBody ProposalRequest body,
            HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        return negotiations.propose(V2Requests.tenant(request), requireOrderId(id), body.expectedRevision(),
                body.toDomain(), requireKey(request));
    }

    @PostMapping("/orders/{id}/meeting/decision")
    public History respond(@PathVariable String id, @jakarta.validation.Valid @RequestBody DecisionRequest body,
            HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        SecondhandMeetingNegotiationService.Decision decision;
        try {
            decision = SecondhandMeetingNegotiationService.Decision.valueOf(body.decision());
        } catch (RuntimeException invalid) {
            throw ErrorCode.VALIDATION_FAILED.of("改约决定须为 ACCEPT 或 REJECT");
        }
        return negotiations.respond(V2Requests.tenant(request), requireOrderId(id), body.expectedRevision(), decision,
                requireKey(request));
    }

    private static PublicId requireOrderId(String value) {
        if (!PublicId.isValid(value)) throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        return PublicId.parse(value);
    }

    private static com.feige.v2.contracts.idempotency.IdempotencyKey requireKey(HttpServletRequest request) {
        var key = V2Requests.idempotencyKey(request);
        if (key == null) throw ErrorCode.VALIDATION_FAILED.of("改约需要 Idempotency-Key");
        return key;
    }

    public record ProposalRequest(@jakarta.validation.constraints.NotNull @jakarta.validation.constraints.PositiveOrZero
            Long expectedRevision, @jakarta.validation.constraints.Size(max = 32) String placeCode,
            @jakarta.validation.constraints.PositiveOrZero Long policyVersion,
            @jakarta.validation.constraints.Size(max = 36) String privateCampus,
            @jakarta.validation.constraints.Size(max = 64) String privateName,
            @jakarta.validation.constraints.Size(max = 200) String privateLocation,
            @jakarta.validation.constraints.Size(max = 64) String privateTimeZone,
            @jakarta.validation.constraints.NotNull Instant at) {
        SecondhandMeetingNegotiationService.Proposal toDomain() {
            return new SecondhandMeetingNegotiationService.Proposal(expectedRevision,
                    placeCode == null || placeCode.isBlank() ? null : placeCode,
                    policyVersion == null ? 0 : policyVersion, privateCampus, privateName, privateLocation,
                    privateTimeZone, at);
        }
    }

    public record DecisionRequest(@jakarta.validation.constraints.NotNull @jakarta.validation.constraints.PositiveOrZero
            Long expectedRevision, @jakarta.validation.constraints.NotBlank String decision) { }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonPropertyOrder({"meeting", "available"})
    public record MeetingResponse(Snapshot meeting, boolean available) { }
}
