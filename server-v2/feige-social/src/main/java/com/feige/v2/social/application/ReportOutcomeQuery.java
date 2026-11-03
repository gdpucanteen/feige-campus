package com.feige.v2.social.application;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.Report;
import com.feige.v2.social.port.ReportOutcomeQueryPort;
import com.feige.v2.social.port.ReportRepository;

/**
 * {@link ReportOutcomeQueryPort} 的社交侧实现：把举报行读成"结论"这一件事。
 *
 * <p>只认人工裁决的终态（UPHELD/REJECTED）。PENDING/FOLDED 的 {@code decision_reason} 是策略文案
 * （"达到自动折叠阈值"），把它当结论发给举报人等于替管理员说话；折叠态也确实还没有人裁过。
 */
public final class ReportOutcomeQuery implements ReportOutcomeQueryPort {

    private final ReportRepository reports;

    public ReportOutcomeQuery(ReportRepository reports) {
        this.reports = Objects.requireNonNull(reports, "reports");
    }

    @Override
    public Map<PublicId, Outcome> outcomesOf(long tenantId, Collection<PublicId> reportIds) {
        if (reportIds == null || reportIds.isEmpty()) {
            return Map.of();
        }
        Map<PublicId, Outcome> outcomes = new HashMap<>();
        for (Report report : reports.findByIds(tenantId, reportIds)) {
            if (report.status() != Report.Status.UPHELD && report.status() != Report.Status.REJECTED) {
                continue;
            }
            outcomes.put(report.reportId(), new Outcome(report.status(), report.decisionReason()));
        }
        return Map.copyOf(outcomes);
    }
}
