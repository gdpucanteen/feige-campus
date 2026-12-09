package com.feige.v2.social.application;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.port.DirectMessageAdminReadPort;
import com.feige.v2.social.port.DirectMessageFeedbackEvidencePort;
import com.feige.v2.social.port.ReportRepository;

/** Support may access one message only through an immutable ticket-to-report association. */
public final class DirectMessageFeedbackEvidenceService {
    private final ReportRepository reports;
    private final DirectMessageAdminReadPort messages;
    private final DirectMessageFeedbackEvidencePort links;

    public DirectMessageFeedbackEvidenceService(ReportRepository reports, DirectMessageAdminReadPort messages,
                                                DirectMessageFeedbackEvidencePort links) {
        this.reports = Objects.requireNonNull(reports, "reports");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.links = Objects.requireNonNull(links, "links");
    }

    public void link(long tenantId, PublicId ticketId, PublicId ticketSubmitterId, PublicId reportId,
                     PublicId linkedBy, Instant linkedAt) {
        var report = reports.findById(reportId)
                .filter(row -> row.tenantId() == tenantId)
                .filter(row -> row.targetType() == ReactionTargetType.DIRECT_MESSAGE)
                .filter(row -> row.reporterId().equals(ticketSubmitterId))
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("可关联的私信举报案件不存在"));

        var existing = links.findReportId(tenantId, ticketId);
        if (existing.isPresent()) {
            if (existing.get().equals(report.reportId())) return;
            throw ErrorCode.CONFLICT.of("工单已关联其他私信举报案件，关联不可修改");
        }
        if (links.insert(tenantId, ticketId, report.reportId(), linkedBy, linkedAt)) return;

        // Unique-key arbitration handles concurrent link attempts; only the same association is replay-safe.
        var winner = links.findReportId(tenantId, ticketId);
        if (winner.filter(report.reportId()::equals).isPresent()) return;
        throw ErrorCode.CONFLICT.of("工单私信证据关联发生并发冲突");
    }

    public Optional<PublicId> feedbackTicketOfReport(long tenantId, PublicId reporterId, PublicId reportId) {
        reports.findById(reportId)
                .filter(row -> row.tenantId() == tenantId)
                .filter(row -> row.reporterId().equals(reporterId))
                .filter(row -> row.targetType() == ReactionTargetType.DIRECT_MESSAGE)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("私信举报案件不存在"));
        return links.findTicketIdByReport(tenantId, reportId);
    }

    public DirectMessageAdminReadPort.Message messageOf(long tenantId, PublicId ticketId) {
        PublicId reportId = links.findReportId(tenantId, ticketId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("工单没有已授权的私信证据"));
        var report = reports.findById(reportId)
                .filter(row -> row.tenantId() == tenantId)
                .filter(row -> row.targetType() == ReactionTargetType.DIRECT_MESSAGE)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("关联的私信举报案件不存在"));
        return messages.findById(tenantId, report.targetId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("私信证据不可用"));
    }
}
