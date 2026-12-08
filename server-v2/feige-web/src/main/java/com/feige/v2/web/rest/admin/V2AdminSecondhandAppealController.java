package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandListingAppealApplicationService;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.SecondhandListingAppealRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 商品申诉的独立后台队列、证据读取与终局裁决入口。 */
@RestController
@RequestMapping("/api/v2/admin/secondhand/appeals")
public final class V2AdminSecondhandAppealController {

    private final SecondhandListingAppealApplicationService appeals;
    private final MediaApplicationService media;
    private final AdminAuditService audit;
    private final UnitOfWork unitOfWork;

    public V2AdminSecondhandAppealController(SecondhandListingAppealApplicationService appeals,
            MediaApplicationService media, AdminAuditService audit, UnitOfWork unitOfWork) {
        this.appeals = Objects.requireNonNull(appeals, "appeals");
        this.media = Objects.requireNonNull(media, "media");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    @GetMapping
    public AppealPage queue(@RequestParam(required = false) String cursor,
                            @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.schoolAdministrator(request);
        CursorPage<SecondhandListingAppealRepository.Appeal> page = appeals.pending(admin, cursor, limit);
        return new AppealPage(page.items().stream().map(SecondhandListingAppeal::of).toList(), page.nextCursor(), page.hasMore());
    }

    @GetMapping("/{id}")
    public AppealDetail detail(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.schoolAdministrator(request);
        var appeal = appeals.detail(admin, requireId(id));
        List<EvidenceView> evidence = appeal.mediaIds().stream().map(mediaId -> {
            PublicId authorizedId = appeals.requireEvidenceMedia(admin, appeal.appealId(), mediaId);
            var url = media.issueAdminPreviewUrl(admin, authorizedId);
            return new EvidenceView(mediaId.value(), url.url(), url.expiresAt());
        }).toList();
        return new AppealDetail(AdminStateVocabulary.requirePresent("SecondhandListingAppealDetail.appeal",
                SecondhandListingAppeal.of(appeal), appeal.appealId()), evidence);
    }

    @PostMapping("/{id}/decision")
    public DecisionReceipt decide(@PathVariable String id, @RequestBody @Valid DecisionRequest body,
                                  HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.schoolAdministrator(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) throw ErrorCode.VALIDATION_FAILED.of("申诉裁决必须携带 Idempotency-Key 头");
        PublicId appealId = requireId(id);
        return unitOfWork.inTransaction(() -> {
            var result = appeals.decide(admin, appealId,
                    new SecondhandListingAppealApplicationService.DecisionCommand(body.outcome(), body.reason(),
                            body.expectedListingVersion()), key);
            var entry = audit.record(admin, AdminAuditService.SensitiveAction.SECONDHAND_LISTING_APPEAL_DECIDE,
                    "secondhand_listing_appeal", appealId, body.reason(), result.appeal().listingId().value(),
                    "state=PENDING",
                    "outcome=" + result.appeal().outcome().name() + ";listingState=" + result.listing().state().name()
                            + (result.replayed() ? ";replayed=true" : ""),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return new DecisionReceipt(result.appeal().appealId().value(),
                    AdminStateVocabulary.requireEmitted("SecondhandAppealDecisionReceipt.outcome",
                            result.appeal().outcome().name(), result.appeal().appealId()),
                    AdminStateVocabulary.requireEmitted("SecondhandAppealDecisionReceipt.listingState",
                            result.listing().state().name(), result.appeal().appealId()),
                    entry.id().value(), entry.occurredAt(), result.replayed());
        });
    }

    public record DecisionRequest(@NotNull SecondhandListingAppealRepository.Outcome outcome,
                                  @NotBlank @Size(min = 4, max = 500) String reason,
                                  @Positive long expectedListingVersion) { }

    public record SecondhandListingAppeal(String id, String listingId, String sourceReviewId,
                                          String submissionText, Instant submittedAt, List<String> mediaIds,
                                          String outcome, Instant decidedAt, String decisionReason) {
        static SecondhandListingAppeal of(SecondhandListingAppealRepository.Appeal appeal) {
            return new SecondhandListingAppeal(appeal.appealId().value(), appeal.listingId().value(),
                    appeal.sourceReviewId().value(), appeal.submissionText(), appeal.submittedAt(),
                    appeal.mediaIds().stream().map(PublicId::value).toList(),
                    appeal.outcome() == null ? null : AdminStateVocabulary.emitOrOmit(
                            "SecondhandListingAppeal.outcome", appeal.outcome().name()),
                    appeal.decidedAt(), appeal.decisionReason());
        }
    }

    public record AppealPage(List<SecondhandListingAppeal> items, String nextCursor, boolean hasMore) { }
    public record AppealDetail(SecondhandListingAppeal appeal, List<EvidenceView> evidence) { }
    public record EvidenceView(String mediaId, String previewUrl, Instant expiresAt) { }
    public record DecisionReceipt(String appealId, String outcome, String listingState, String auditLogId,
                                  Instant occurredAt, boolean replayed) { }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) throw ErrorCode.VALIDATION_FAILED.of("申诉 ID 格式不合法");
        return PublicId.parse(raw);
    }
}
