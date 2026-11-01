package com.feige.v2.web.rest.content;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.application.ReportApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.Report;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 我的举报（契约 {@code GET /api/v2/reports/mine}，M2 残余：举报结果页）。
 *
 * <p>举报提交后此前只有一条"已处理"系统通知：没有结果页、看不到成立/驳回理由、也没有工单号。
 * 本端点按签名账号返回本人提交的举报及裁决结果；租户与账号来自服务端上下文，
 * 查询参数不能指定他人。状态词汇与举报回执同一套（RECEIVED/IN_REVIEW/RESOLVED/DISMISSED），
 * 理由直接回存储口径（SPAM/ILLEGAL 是领域把多个细分理由收口后的真实值，不伪装成更细的分类）。
 */
@RestController
@RequestMapping("/api/v2/reports")
public class V2MyReportController {

    private final ReportApplicationService reports;
    private final StudentVerificationApplicationService profiles;

    public V2MyReportController(ReportApplicationService reports,
                                StudentVerificationApplicationService profiles) {
        this.reports = Objects.requireNonNull(reports, "reports");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
    }

    @GetMapping("/mine")
    public MyReportListResponse mine(@RequestParam(required = false) String cursor,
                                     @RequestParam(defaultValue = "20") int limit,
                                     HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        // 读路径：领域上下文结构上要求幂等键，用现造的每请求键补位（与平台通知读同一先例）。
        SocialCommandContext ctx = new SocialCommandContext(actor, snapshot.status(),
                snapshot.verificationSchoolId(), IdempotencyKey.of(PublicId.random().value()),
                snapshot.policyVersion(), TraceIdFilter.of(request));
        CursorPage<ReportApplicationService.MyReportView> page =
                reports.myReports(ctx, blankToNull(cursor), limit);
        List<MyReport> items = page.items().stream().map(V2MyReportController::toWire).toList();
        return new MyReportListResponse(items, page.nextCursor(), page.hasMore());
    }

    /** 契约 {@code MyReport}：裁决人账号不外发，只回结果与理由。 */
    public record MyReport(String id, String targetType, String targetId, String reason, String detail,
                           String status, Instant createdAt, Instant decidedAt, String decisionReason) {
    }

    /** 契约 {@code MyReportListResponse}。 */
    public record MyReportListResponse(List<MyReport> items, String nextCursor, boolean hasMore) {
    }

    private static MyReport toWire(ReportApplicationService.MyReportView view) {
        return new MyReport(view.reportId().value(), view.targetType().name(), view.targetId().value(),
                view.reason().name(), view.detail(), statusOf(view.status()), view.createdAt(),
                view.decidedAt(), view.decisionReason());
    }

    /** 与举报回执同一套用户词汇（见 V2ContentReportController#statusOf）。 */
    private static String statusOf(Report.Status status) {
        return switch (status) {
            case PENDING -> "RECEIVED";
            case FOLDED -> "IN_REVIEW";
            case UPHELD -> "RESOLVED";
            case REJECTED -> "DISMISSED";
        };
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }
}
