package com.feige.v2.web.rest.admin;

import java.util.List;

import com.feige.v2.commerce.application.SecondhandMeetingService;
import com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v2/admin/secondhand/meeting-places")
public class V2AdminSecondhandMeetingController {
    private final SecondhandMeetingService meetings;
    private final UnitOfWork unitOfWork;
    private final AdminAuditService audit;

    public V2AdminSecondhandMeetingController(SecondhandMeetingService meetings, UnitOfWork unitOfWork,
            AdminAuditService audit) {
        this.meetings = meetings;
        this.unitOfWork = unitOfWork;
        this.audit = audit;
    }

    @GetMapping
    public SecondhandMeetingPolicy policy(HttpServletRequest request) {
        return meetings.policy(V2AdminRequests.schoolAdministrator(request));
    }

    @PutMapping
    public SecondhandMeetingPolicy save(@Valid @RequestBody MeetingPolicyRequest body, HttpServletRequest request) {
        var operator = V2AdminRequests.schoolAdministrator(request);
        if (V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of("更新面交地点需要 Idempotency-Key");
        }
        return unitOfWork.inTransaction(() -> {
            var previous = meetings.policy(operator);
            if (previous.version() != body.expectedVersion()) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("面交点设置已更新，请刷新后重试");
            }
            boolean privateReschedulingAllowed = body.privateReschedulingAllowed() == null
                    ? previous.privateReschedulingAllowed() : body.privateReschedulingAllowed();
            var saved = meetings.savePolicy(operator, body.expectedVersion(), body.enabled(), body.timeZone(),
                    body.places().stream().map(MeetingPlaceRequest::toDomain).toList(), privateReschedulingAllowed);
            audit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_SETTINGS_UPDATE,
                    "secondhand_meetup_policy", null, body.reason(), null, summary(previous), summary(saved),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return saved;
        });
    }

    private static String summary(SecondhandMeetingPolicy policy) {
        return "version=" + policy.version() + ",enabled=" + policy.enabled() + ",count=" + policy.places().size()
                + ",privateReschedulingAllowed=" + policy.privateReschedulingAllowed();
    }

    public record MeetingPolicyRequest(@NotNull @Min(0) Long expectedVersion,
            @NotBlank @Size(min = 4, max = 200) String reason, @NotNull Boolean enabled,
            @NotBlank @Size(max = 64) String timeZone,
            @NotNull @Size(max = SecondhandMeetingPolicy.MAX_PLACES) List<@NotNull @Valid MeetingPlaceRequest> places,
            Boolean privateReschedulingAllowed) { }

    public record MeetingPlaceRequest(@NotBlank @jakarta.validation.constraints.Pattern(regexp = "[A-Z][A-Z0-9_-]{0,31}")
            String code, @NotBlank @Size(max = 36) String campus, @NotBlank @Size(max = 64) String name,
            @NotBlank @Size(max = 120) String location, @NotNull Boolean enabled,
            @NotNull @Size(max = SecondhandMeetingPolicy.MAX_WINDOWS) List<@NotNull @Valid MeetingWindowRequest> windows) {
        SecondhandMeetingPolicy.Place toDomain() {
            return new SecondhandMeetingPolicy.Place(code, campus, name, location, enabled,
                    windows.stream().map(window -> new SecondhandMeetingPolicy.OpeningWindow(window.dayOfWeek(),
                            window.openMinute(), window.closeMinute())).toList());
        }
    }

    public record MeetingWindowRequest(@NotNull @Min(1) @Max(7) Integer dayOfWeek,
            @NotNull @Min(0) @Max(1410) Integer openMinute, @NotNull @Min(30) @Max(1440) Integer closeMinute) { }
}
