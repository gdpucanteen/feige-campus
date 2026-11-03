package com.feige.v2.social.port;

import java.util.Collection;
import java.util.Map;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.Report;

/**
 * 举报结论只读端口（PMX-P1-12）。
 *
 * <p>通知<b>不另存一份治理文本</b>：成立/驳回与裁决理由的唯一真源是 {@code content_report} 行
 * （举报人结果页 {@code GET /api/v2/reports/mine} 读的就是它），通知渲染按事件键回读同一行。
 * 端口只给读、且只给终态裁决——渲染侧不需要也不该拿到举报仓储的写能力。
 */
public interface ReportOutcomeQueryPort {

    /**
     * @param tenantId  通知行自己的租户：跨校行一律不进结果（别的学校读不到这条举报的结论）
     * @param reportIds 整页通知里出现的举报 ID——一次批量，渲染循环内不得逐条再问
     * @return reportId → 结论；未裁决、不存在、跨租户的 ID 缺席（缺席如实渲染成"没有结论"）
     */
    Map<PublicId, Outcome> outcomesOf(long tenantId, Collection<PublicId> reportIds);

    /** 裁决结论：终态状态 + 人工裁决理由原文（摘要/截断是渲染侧的事）。 */
    record Outcome(Report.Status status, String decisionReason) {
    }

    /** 缺省实现：无举报上下文的环境（纯社交单测台架、未接线的部署）拿不到结论，通知退回历史口径。 */
    ReportOutcomeQueryPort NONE = (tenantId, reportIds) -> Map.of();
}
