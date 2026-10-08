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
import com.feige.v2.social.domain.Report;
import com.feige.v2.social.domain.ReactionTargetType;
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

/**
 * 评论举报（契约 {@code POST /api/v2/comments/{id}/reports}）。
 *
 * <p>楼中楼回复即评论：本端点同时覆盖一级评论与子回复的举报。受理、去重、
 * "举报人必须看得见评论所属内容"的可见性闸、达到阈值后的自动折叠与驳回解封全部由
 * {@link ReportApplicationService#file} 按 {@link ReactionTargetType#COMMENT} 裁决——
 * 这条链路（含管理端队列的评论目标预览与 {@code commentService.foldByReport/unfold} 联动）
 * 是论坛治理 B1.5 既有能力，本类只是把它接到用户入口，不复述任何权限规则。
 *
 * <p>交付事实与内容举报同口径：目标类型由路径决定（评论，不是请求体字段）、写操作必须有
 * 幂等键、回执只回领域给出的三项；折叠位（{@code foldedByThreshold}）与独立举报人数
 * （{@code distinctReporters}）不外泄（领域注释："重复举报按未折叠返回，避免举报人通过
 * 返回码猜阈值"）。理由词汇表与 {@code V2ContentReportController} 完全一致——两处 DTO 是
 * 同一份契约 schema（{@code ReportCreateRequest}/{@code ReportReceipt}）的交付形状，
 * 按交付层"各控制器自带契约形状"的惯例不跨包共享。
 */
@RestController
@RequestMapping("/api/v2/comments")
public class V2CommentReportController {

    private final ReportApplicationService reports;
    private final StudentVerificationApplicationService profiles;

    public V2CommentReportController(ReportApplicationService reports,
                                     StudentVerificationApplicationService profiles) {
        this.reports = Objects.requireNonNull(reports, "reports");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
    }

    @PostMapping("/{id}/reports")
    @ResponseStatus(HttpStatus.CREATED)
    public ReportReceiptView reportComment(@PathVariable String id,
                                           @RequestBody @Valid ReportCreateRequest body,
                                           HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("举报必须携带 Idempotency-Key 头");
        }
        PublicId commentId = requireId(id);
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        SocialCommandContext ctx = new SocialCommandContext(actor, snapshot.status(), snapshot.verificationSchoolId(),
                key, snapshot.policyVersion(), TraceIdFilter.of(request));
        Report filed = reports.file(ctx, commentId, ReactionTargetType.COMMENT, reasonOf(body.reason()),
                body.detail()).report();
        return new ReportReceiptView(filed.reportId().value(), statusOf(filed.status()), filed.createdAt());
    }

    // ------------------------------------------------------------------ 契约形状

    /** 契约 {@code ReportCreateRequest}（与内容举报同一 schema；detail 领域按 500 码点判定）。 */
    public record ReportCreateRequest(@NotNull ReportReason reason,
                                      @Size(max = 1_000) String detail) {
    }

    /** 契约 {@code ReportReceipt}：折叠位与举报人数不外泄（见类注释）。 */
    public record ReportReceiptView(String reportId, String status, Instant createdAt) {
    }

    /** 契约举报理由取值集合（与内容举报同表）。 */
    public enum ReportReason {
        PORN, VIOLENCE, POLITICAL, ADVERTISEMENT, HARASSMENT, PRIVACY_LEAK, FRAUD, OTHER
    }

    // ------------------------------------------------------------------ 私有

    /** 契约举报理由 → 领域理由枚举（与内容举报同映射：多出的三个违规值并入 {@code ILLEGAL}）。 */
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

    /** 领域举报状态 → 契约回执状态（与内容举报同翻译表）。 */
    private static String statusOf(Report.Status status) {
        return switch (status) {
            case PENDING -> "RECEIVED";
            case FOLDED -> "IN_REVIEW";
            case UPHELD -> "RESOLVED";
            case REJECTED -> "DISMISSED";
        };
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
