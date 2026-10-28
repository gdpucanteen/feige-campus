package com.feige.v2.web.rest.trade;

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
 * 商品举报（契约 {@code POST /api/v2/secondhand/listings/{id}/reports}）。
 *
 * <p>举报领域（{@link ReportApplicationService#file}）早已登记 {@link ReactionTargetType#LISTING}
 * 目标类型（V65 批次随收藏夹引入），此前只把帖子/评论/用户三条用户入口接到 REST——商品举报是
 * 五条业务线收口时唯一缺用户入口的目标类型。本类把它接上：受理、insertIfNew 去重合并、
 * 达到阈值后的折叠判定全部由领域完成，本类不复述任何权限规则。
 *
 * <p>与内容/评论举报两处同口径的三条交付事实：目标类型由路径决定（LISTING，不是请求体字段）、
 * 写操作必须有幂等键、回执只回领域给出的三项；折叠位（{@code foldedByThreshold}）与独立举报人数
 * （{@code distinctReporters}）不外泄（领域注释："重复举报按未折叠返回，避免举报人通过返回码猜阈值"）。
 *
 * <p>可见性闸：LISTING 目标的"读得到才做得到"由领域侧
 * {@link com.feige.v2.social.port.SecondhandListingVisibilityPort#visibleInTenant} 裁决
 * （同租户 + ON_SALE + 未软删，与收藏夹 LISTING 条目同一事实源）；看不见的商品与不存在同答 404，
 * 不泄露商品存在性。词汇表翻译（reason/status）与内容/评论举报两处逐字一致——三处 DTO 是
 * 同一份契约 schema 的交付形状，按交付层"各控制器自带契约形状"的惯例不跨包共享。
 */
@RestController
@RequestMapping("/api/v2/secondhand/listings")
public class V2SecondhandListingReportController {

    private final ReportApplicationService reports;
    private final StudentVerificationApplicationService profiles;

    public V2SecondhandListingReportController(ReportApplicationService reports,
                                               StudentVerificationApplicationService profiles) {
        this.reports = Objects.requireNonNull(reports, "reports");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
    }

    @PostMapping("/{id}/reports")
    @ResponseStatus(HttpStatus.CREATED)
    public ReportReceiptView reportListing(@PathVariable String id,
                                           @RequestBody @Valid ReportCreateRequest body,
                                           HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("举报必须携带 Idempotency-Key 头");
        }
        PublicId listingId = requireId(id);
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        SocialCommandContext ctx = new SocialCommandContext(actor, snapshot.status(), snapshot.verificationSchoolId(),
                key, snapshot.policyVersion(), TraceIdFilter.of(request));
        Report filed = reports.file(ctx, listingId, ReactionTargetType.LISTING, reasonOf(body.reason()),
                body.detail()).report();
        return new ReportReceiptView(filed.reportId().value(), statusOf(filed.status()), filed.createdAt());
    }

    // ------------------------------------------------------------------ 契约形状

    /** 契约 {@code ReportCreateRequest}（与内容/评论举报同一 schema；detail 领域按 500 码点判定）。 */
    public record ReportCreateRequest(@NotNull ReportReason reason,
                                      @Size(max = 1_000) String detail) {
    }

    /** 契约 {@code ReportReceipt}：折叠位与举报人数不外泄（见类注释）。 */
    public record ReportReceiptView(String reportId, String status, Instant createdAt) {
    }

    /** 契约举报理由取值集合（与内容/评论举报同表）。 */
    public enum ReportReason {
        PORN, VIOLENCE, POLITICAL, ADVERTISEMENT, HARASSMENT, PRIVACY_LEAK, FRAUD, OTHER
    }

    // ------------------------------------------------------------------ 私有

    /** 契约举报理由 → 领域理由枚举（与内容/评论举报同映射：多出的三个违规值并入 {@code ILLEGAL}）。 */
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

    /** 领域举报状态 → 契约回执状态（与内容/评论举报同翻译表）。 */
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
