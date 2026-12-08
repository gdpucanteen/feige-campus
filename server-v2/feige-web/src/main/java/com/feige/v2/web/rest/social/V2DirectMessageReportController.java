package com.feige.v2.web.rest.social;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.ReportApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Reports one incoming private message by immutable message ID; conversation/user reports remain separate. */
@RestController
@RequestMapping("/api/v2/dm/messages")
public class V2DirectMessageReportController {
    private final ReportApplicationService reports;
    private final StudentVerificationApplicationService profiles;

    public V2DirectMessageReportController(ReportApplicationService reports,
                                           StudentVerificationApplicationService profiles) {
        this.reports = Objects.requireNonNull(reports, "reports");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
    }

    @PostMapping("/{id}/reports")
    @ResponseStatus(HttpStatus.CREATED)
    public ReportReceiptView reportMessage(@PathVariable String id, @RequestBody @Valid ReportCreateRequest body,
                                           HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) throw ErrorCode.VALIDATION_FAILED.of("举报必须携带 Idempotency-Key 头");
        if (!PublicId.isValid(id)) throw ErrorCode.VALIDATION_FAILED.of("消息 ID 不是合法的 UUIDv7 标识");
        var snapshot = profiles.snapshotFor(actor.actorId(), actor.tenantId());
        var ctx = new SocialCommandContext(actor, snapshot.status(), snapshot.verificationSchoolId(), key,
                snapshot.policyVersion(), TraceIdFilter.of(request));
        Report filed = reports.file(ctx, PublicId.parse(id), ReactionTargetType.DIRECT_MESSAGE,
                reasonOf(body.reason()), body.detail()).report();
        return new ReportReceiptView(filed.reportId().value(), statusOf(filed.status()), filed.createdAt());
    }

    public record ReportCreateRequest(@NotNull ReportReason reason, @Size(max = 1000) String detail) { }
    public record ReportReceiptView(String reportId, String status, Instant createdAt) { }
    public enum ReportReason { PORN, VIOLENCE, POLITICAL, ADVERTISEMENT, HARASSMENT, PRIVACY_LEAK, FRAUD, OTHER }

    private static Report.Reason reasonOf(ReportReason reason) {
        return switch (reason) {
            case ADVERTISEMENT -> Report.Reason.SPAM;
            case HARASSMENT -> Report.Reason.HARASSMENT;
            case PRIVACY_LEAK -> Report.Reason.PRIVACY_LEAK;
            case FRAUD -> Report.Reason.FRAUD;
            case OTHER -> Report.Reason.OTHER;
            case PORN, VIOLENCE, POLITICAL -> Report.Reason.ILLEGAL;
        };
    }

    private static String statusOf(Report.Status status) {
        return switch (status) {
            case PENDING -> "RECEIVED";
            case FOLDED -> "IN_REVIEW";
            case UPHELD -> "RESOLVED";
            case REJECTED -> "DISMISSED";
        };
    }
}
