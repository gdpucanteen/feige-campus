package com.feige.v2.web.rest.content;

import java.time.Instant;
import java.util.List;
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
 * 内容举报（契约 {@code POST /api/v2/contents/{id}/reports}）。
 *
 * <p>举报的受理、去重、达到阈值后的自动折叠都由社交上下文的
 * {@link ReportApplicationService#file} 完成：它内部已经做过"举报人必须看得见目标内容"的判定
 * （否则举报接口就是一个枚举受保护内容的探针），本类不再复述任何权限规则，
 * 只保证契约的三条交付事实：目标类型由路径决定、写操作必须有幂等键、回执只回领域给的东西。
 *
 * <p>折叠事实（{@code foldedByThreshold}）与独立举报人数（{@code distinctReporters}）<b>不</b>进回执：
 * 领域注释明确"重复举报按未折叠返回，避免举报人通过返回码猜阈值"，把折叠位透出等于把这条
 * 反滥用设计还回去。契约的 {@code ReportReceipt} 也没有这两个字段。
 *
 * <p>词汇差：契约 {@code ReportCreateRequest.reason} 8 值 vs 领域 {@code Report.Reason} 6 值。
 * 同名可直落的有 HARASSMENT/PRIVACY_LEAK/FRAUD/OTHER；ADVERTISEMENT 落 {@code SPAM}；
 * PORN/VIOLENCE/POLITICAL 落 {@code SPAM} 之外的 {@code ILLEGAL}（领域把"违法违规"收成一条）。
 * 回执状态同样按词汇表翻译（领域 PENDING/FOLDED/UPHELD/REJECTED → 契约
 * RECEIVED/IN_REVIEW/RESOLVED/DISMISSED）。<b>契约的 {@code evidenceMediaIds} 承载不了</b>：
 * {@code file} 没有证据参数，举报聚合也没有证据列，非空即 503。
 */
@RestController
@RequestMapping("/api/v2/contents")
public class V2ContentReportController {

    private final ReportApplicationService reports;
    private final StudentVerificationApplicationService profiles;

    public V2ContentReportController(ReportApplicationService reports,
                                     StudentVerificationApplicationService profiles) {
        this.reports = Objects.requireNonNull(reports, "reports");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
    }

    @PostMapping("/{id}/reports")
    @ResponseStatus(HttpStatus.CREATED)
    public ReportReceiptView reportContent(@PathVariable String id,
                                           @RequestBody @Valid ReportCreateRequest body,
                                           HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("举报必须携带 Idempotency-Key 头");
        }
        requireNoEvidence(body.evidenceMediaIds());
        PublicId contentId = requireId(id);
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        SocialCommandContext ctx = new SocialCommandContext(actor, snapshot.status(), snapshot.verificationSchoolId(),
                key, snapshot.policyVersion(), TraceIdFilter.of(request));
        Report filed = reports.file(ctx, contentId, ReactionTargetType.CONTENT, reasonOf(body.reason()),
                body.detail()).report();
        return new ReportReceiptView(filed.reportId().value(), statusOf(filed.status()), filed.createdAt());
    }

    // ------------------------------------------------------------------ 契约形状

    /**
     * 契约 {@code ReportCreateRequest}。
     *
     * <p>{@code detail} 的 1000 上限按契约收下，但领域聚合的不变式是 500 码点，超出会由
     * {@link Report} 抛 400 {@code VALIDATION_FAILED}——两处都是 400，不在交付层预先裁剪。
     */
    public record ReportCreateRequest(@NotNull ReportReason reason,
                                      @Size(max = 1_000) String detail,
                                      @Size(max = 9) List<PublicId> evidenceMediaIds) {
    }

    /** 契约 {@code ReportReceipt}：只回领域给出的三项，折叠位与举报人数不外泄（见类注释）。 */
    public record ReportReceiptView(String reportId, String status, Instant createdAt) {
    }

    /** 契约 {@code ReportCreateRequest.reason} 的取值集合。 */
    public enum ReportReason {
        PORN, VIOLENCE, POLITICAL, ADVERTISEMENT, HARASSMENT, PRIVACY_LEAK, FRAUD, OTHER
    }

    // ------------------------------------------------------------------ 私有

    /** 契约举报理由 → 领域理由枚举（举报聚合没有违规细分，多出的三个值并入 {@code ILLEGAL}）。 */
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

    /**
     * 领域举报状态 → 契约 {@code ReportReceipt.status}。
     * 一次刚提交的举报只可能是 PENDING（已受理）、FOLDED（达阈值折叠）或 REJECTED
     * （同一人对同一目标的重复举报，领域用它表达"不再计数"），UPHELD 只在管理端裁决后出现。
     */
    private static String statusOf(Report.Status status) {
        return switch (status) {
            case PENDING -> "RECEIVED";
            case FOLDED -> "IN_REVIEW";
            case UPHELD -> "RESOLVED";
            case REJECTED -> "DISMISSED";
        };
    }

    private static void requireNoEvidence(List<PublicId> evidenceMediaIds) {
        if (evidenceMediaIds != null && !evidenceMediaIds.isEmpty()) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("举报证据材料未装配：举报用例没有证据参数，"
                    + "聚合也不持有证据列");
        }
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
