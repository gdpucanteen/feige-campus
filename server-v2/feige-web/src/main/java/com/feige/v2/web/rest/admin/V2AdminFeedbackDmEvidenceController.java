package com.feige.v2.web.rest.admin;

import java.time.Instant;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.FeedbackTicket;
import com.feige.v2.platform.operation.OperationApplicationService;
import com.feige.v2.social.application.DirectMessageFeedbackEvidenceService;
import com.feige.v2.web.error.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Case-bound support evidence access. It never accepts a free-form conversation or message selector. */
@RestController
@RequestMapping("/api/v2/admin/feedback/{feedbackId}/dm-evidence")
public class V2AdminFeedbackDmEvidenceController {
    private final OperationApplicationService operations;
    private final DirectMessageFeedbackEvidenceService evidence;
    private final AdminAuditService adminAudit;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;

    public V2AdminFeedbackDmEvidenceController(OperationApplicationService operations,
            DirectMessageFeedbackEvidenceService evidence, AdminAuditService adminAudit, TimeProvider time,
            UnitOfWork unitOfWork) {
        this.operations = operations;
        this.evidence = evidence;
        this.adminAudit = adminAudit;
        this.time = time;
        this.unitOfWork = unitOfWork;
    }

    @PostMapping
    public LinkReceipt link(@PathVariable String feedbackId, @RequestBody @Valid LinkRequest body,
                            HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        PublicId ticketId = requireId(feedbackId);
        return unitOfWork.inTransaction(() -> {
            FeedbackTicket ticket = operations.lockFeedbackForEvidenceLink(admin, ticketId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("反馈工单不存在"));
            if (FeedbackTicket.CLOSED.equals(ticket.state())) {
                throw ErrorCode.CONFLICT.of("已结案工单不能新增私信证据关联");
            }
            evidence.link(admin.tenantId(), ticketId, ticket.accountId(), body.reportId(), admin.actorId(),
                    time.now());
            var audit = adminAudit.record(admin, AdminAuditService.SensitiveAction.DM_EVIDENCE_LINK,
                    "feedback_ticket", ticketId, body.reason().strip(), null, null,
                    "linkedReport=" + body.reportId().value(), V2AdminRequests.clientIp(request),
                    TraceIdFilter.of(request));
            return new LinkReceipt(ticketId.value(), body.reportId().value(), audit.id().value());
        });
    }

    @GetMapping
    public EvidenceView read(@PathVariable String feedbackId, @RequestParam("reason") String reason,
                             HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        PublicId ticketId = requireId(feedbackId);
        operations.feedbackOf(admin, ticketId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("反馈工单不存在"));
        if (reason == null || reason.strip().length() < 2 || reason.strip().length() > 500) {
            throw ErrorCode.VALIDATION_FAILED.of("查看私信证据的理由需为 2 至 500 字");
        }
        var message = evidence.messageOf(admin.tenantId(), ticketId);
        var audit = adminAudit.record(admin, AdminAuditService.SensitiveAction.DM_CHAT_VIEW,
                "feedback_ticket", ticketId, reason.strip(), null, null,
                "message=" + message.id().value() + " state=" + message.contentState(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new EvidenceView(ticketId.value(), message.id().value(), message.senderId().value(), message.body(),
                message.sentAt(), AdminStateVocabulary.requireEmitted("FeedbackDmEvidence.contentState",
                        message.contentState(), ticketId), message.attachmentPresent(), message.destroyedAt(),
                audit.id().value());
    }

    public record LinkRequest(@NotNull PublicId reportId, @NotBlank @Size(min = 2, max = 500) String reason) { }

    public record LinkReceipt(String feedbackId, String reportId, String auditLogId) { }

    public record EvidenceView(String feedbackId, String sourceMessageId, String senderId, String body, java.time.Instant sentAt,
                               String contentState, boolean attachmentPresent, java.time.Instant destroyedAt,
                               String auditLogId) { }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) throw ErrorCode.RESOURCE_NOT_FOUND.of("反馈工单不存在");
        return PublicId.parse(raw);
    }
}
