package com.feige.v2.web.rest.commerce;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.feige.v2.commerce.application.SecondhandHandoffService;
import com.feige.v2.commerce.application.SecondhandHandoffService.Status;
import com.feige.v2.commerce.application.SecondhandHandoffService.View;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v2/secondhand/orders/{id}/handoff")
public class V2SecondhandHandoffController {
    private final SecondhandHandoffService service;

    public V2SecondhandHandoffController(SecondhandHandoffService service) {
        this.service = service;
    }

    @GetMapping
    public HandoffResponse status(@PathVariable String id, HttpServletRequest request, HttpServletResponse response) {
        privateResponse(response);
        return HandoffResponse.of(service.status(V2Requests.tenant(request), orderId(id)));
    }

    @PostMapping("/issue")
    public HandoffResponse issue(@PathVariable String id, @Valid @RequestBody IssueRequest body,
            HttpServletRequest request, HttpServletResponse response) {
        privateResponse(response);
        return HandoffResponse.of(service.issue(V2Requests.tenant(request), orderId(id), body.expectedVersion(),
                body.inspectionAccepted(), requireKey(request)));
    }

    @PostMapping("/revoke")
    public HandoffResponse revoke(@PathVariable String id, @Valid @RequestBody RevokeRequest body,
            HttpServletRequest request, HttpServletResponse response) {
        privateResponse(response);
        return HandoffResponse.of(service.revoke(V2Requests.tenant(request), orderId(id), body.expectedVersion(),
                requireKey(request)));
    }

    @PostMapping("/verify")
    public HandoffResponse verify(@PathVariable String id, @Valid @RequestBody VerifyRequest body,
            HttpServletRequest request, HttpServletResponse response) {
        privateResponse(response);
        return HandoffResponse.of(service.verify(V2Requests.tenant(request), orderId(id), body.expectedVersion(),
                body.code(), requireKey(request)));
    }

    private static void privateResponse(HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
    }

    private static PublicId orderId(String raw) {
        if (!PublicId.isValid(raw)) throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        return PublicId.parse(raw);
    }

    private static IdempotencyKey requireKey(HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) throw ErrorCode.VALIDATION_FAILED.of("面交核验操作需要 Idempotency-Key");
        return key;
    }

    public record IssueRequest(@NotNull @PositiveOrZero Long expectedVersion,
                               @NotNull @AssertTrue Boolean inspectionAccepted) { }

    public record RevokeRequest(@NotNull @PositiveOrZero Long expectedVersion) { }

    public record VerifyRequest(@NotNull @PositiveOrZero Long expectedVersion,
                                @NotNull @Pattern(regexp = "[0-9]{8}") String code) {
        @Override
        public String toString() {
            return "VerifyRequest[expectedVersion=" + expectedVersion + "]";
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record HandoffResponse(Status status, long version, int remainingAttempts, String code,
                                  Instant expiresAt, Instant verifiedAt) {
        private static HandoffResponse of(View view) {
            return new HandoffResponse(view.status(), view.version(), view.remainingAttempts(), view.code(),
                    view.expiresAt(), view.verifiedAt());
        }

        @Override
        public String toString() {
            return "HandoffResponse[status=" + status + ", version=" + version + "]";
        }
    }
}
