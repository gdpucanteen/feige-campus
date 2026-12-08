package com.feige.v2.social.application;

import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.port.DirectMessageAdminReadPort;
import com.feige.v2.social.port.DirectMessageAdminReadPort.Message;
import com.feige.v2.social.port.ReportRepository;

/** Case-bound evidence projection: a report ID, never a free-form account or conversation selector, grants scope. */
public final class DirectMessageReportEvidenceService {
    private final ReportRepository reports;
    private final DirectMessageAdminReadPort messages;

    public DirectMessageReportEvidenceService(ReportRepository reports, DirectMessageAdminReadPort messages) {
        this.reports = Objects.requireNonNull(reports, "reports");
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    public Message messageOf(long tenantId, PublicId reportId) {
        var report = reports.findById(reportId)
                .filter(row -> row.tenantId() == tenantId)
                .filter(row -> row.targetType() == ReactionTargetType.DIRECT_MESSAGE)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("举报案件不存在"));
        return messages.findById(tenantId, report.targetId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("举报消息证据不可用"));
    }
}
