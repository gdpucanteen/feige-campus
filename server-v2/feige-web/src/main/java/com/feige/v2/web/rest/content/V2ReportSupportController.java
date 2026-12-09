package com.feige.v2.web.rest.content;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.FeedbackTicket;
import com.feige.v2.platform.operation.OperationApplicationService;
import com.feige.v2.social.application.DirectMessageFeedbackEvidenceService;
import com.feige.v2.social.application.ReportApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Turns a user's own direct-message report into a case-bound support ticket. */
@RestController
@RequestMapping("/api/v2/reports")
public final class V2ReportSupportController {
    private static final String SUPPORT_DETAIL_PREFIX = "用户请求客服跟进私信举报，举报编号：";

    private final ReportApplicationService reports;
    private final OperationApplicationService operations;
    private final DirectMessageFeedbackEvidenceService evidence;
    private final StudentVerificationApplicationService profiles;
    private final TimeProvider time;
    private final UnitOfWork transactions;

    public V2ReportSupportController(ReportApplicationService reports, OperationApplicationService operations,
            DirectMessageFeedbackEvidenceService evidence, StudentVerificationApplicationService profiles,
            TimeProvider time, UnitOfWork transactions) {
        this.reports = Objects.requireNonNull(reports, "reports");
        this.operations = Objects.requireNonNull(operations, "operations");
        this.evidence = Objects.requireNonNull(evidence, "evidence");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
        this.time = Objects.requireNonNull(time, "time");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
    }

    @PostMapping("/{reportId}/feedback")
    @ResponseStatus(HttpStatus.CREATED)
    public SupportTicketReceipt submitSupportTicket(@PathVariable String reportId, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("提交举报客服工单必须携带 Idempotency-Key 头");
        }
        if (!PublicId.isValid(reportId)) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("举报案件不存在");
        }

        PublicId id = PublicId.parse(reportId);
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        SocialCommandContext context = new SocialCommandContext(actor, snapshot.status(),
                snapshot.verificationSchoolId(), key, snapshot.policyVersion(), TraceIdFilter.of(request));
        return transactions.inTransaction(() -> {
            var report = reports.myReport(context, id);
            if (report.targetType() != ReactionTargetType.DIRECT_MESSAGE) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("举报案件不存在");
            }

            PublicId existingTicketId = evidence.feedbackTicketOfReport(actor.tenantId(), actor.actorId(), id)
                    .orElse(null);
            if (existingTicketId != null) {
                FeedbackTicket existing = operations.feedbackOf(actor, existingTicketId)
                        .filter(ticket -> ticket.accountId().equals(actor.actorId()))
                        .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("举报客服工单不存在"));
                return receipt(existing, id);
            }

            // Client retries may carry different transport keys. The report is the business idempotency scope,
            // so concurrent requests for this same report must arbitrate on one durable ticket key.
            String scopedKey = IdempotencyKey.of("dm-report-" + id.value())
                    .scopedTo(actor.actorId().value(), "feedback.dm-report." + id.value());
            FeedbackTicket ticket = operations.submitFeedback(actor, "ABUSE", SUPPORT_DETAIL_PREFIX + id.value(),
                    scopedKey);
            evidence.link(actor.tenantId(), ticket.id(), actor.actorId(), id, actor.actorId(), time.now());
            return receipt(ticket, id);
        });
    }

    public record SupportTicketReceipt(String feedbackId, String reportId, String state, Instant createdAt) { }

    private static SupportTicketReceipt receipt(FeedbackTicket ticket, PublicId reportId) {
        return new SupportTicketReceipt(ticket.id().value(), reportId.value(), ticket.state(), ticket.createdAt());
    }
}
