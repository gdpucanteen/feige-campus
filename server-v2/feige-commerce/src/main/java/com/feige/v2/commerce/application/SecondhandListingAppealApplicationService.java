package com.feige.v2.commerce.application;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.SecondhandListingAppealRepository;
import com.feige.v2.commerce.port.SecondhandListingMediaPort;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandListingReviewRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/** 商品驳回/违规下架决定的独立申诉用例。所有事实均追加写入。 */
public final class SecondhandListingAppealApplicationService {

    private static final String SUBMIT_ACTION = "secondhand.listing-appeal-submit";
    private static final String DECIDE_ACTION = "secondhand.listing-appeal-decide";
    private static final int MAX_MEDIA = 9;
    private static final int MAX_PAGE_SIZE = 100;

    private final SecondhandListingRepository listings;
    private final SecondhandListingReviewRepository reviews;
    private final SecondhandListingAppealRepository appeals;
    private final SecondhandListingMediaPort media;
    private final IdempotentCommandRepository idempotency;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;

    public SecondhandListingAppealApplicationService(SecondhandListingRepository listings,
            SecondhandListingReviewRepository reviews, SecondhandListingAppealRepository appeals,
            SecondhandListingMediaPort media, IdempotentCommandRepository idempotency,
            UnitOfWork unitOfWork, TimeProvider time) {
        this.listings = Objects.requireNonNull(listings, "listings");
        this.reviews = Objects.requireNonNull(reviews, "reviews");
        this.appeals = Objects.requireNonNull(appeals, "appeals");
        this.media = Objects.requireNonNull(media, "media");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.time = Objects.requireNonNull(time, "time");
    }

    public SecondhandListingAppealRepository.Appeal submit(ActiveTenant seller, PublicId listingId,
            PublicId reviewDecisionId, String submissionText, List<PublicId> mediaIds, IdempotencyKey key) {
        Objects.requireNonNull(seller, "seller");
        Objects.requireNonNull(listingId, "listingId");
        Objects.requireNonNull(reviewDecisionId, "reviewDecisionId");
        Objects.requireNonNull(key, "key");
        String text = Invariant.requireText(submissionText, ErrorCode.VALIDATION_FAILED, "申诉说明必填").strip();
        int textLength = text.codePointCount(0, text.length());
        Invariant.check(textLength >= 10 && textLength <= 2_000, ErrorCode.VALIDATION_FAILED,
                "申诉说明必须为 10 至 2000 字");
        List<PublicId> attachments = List.copyOf(mediaIds == null ? List.of() : mediaIds);
        Invariant.check(attachments.size() <= MAX_MEDIA, ErrorCode.VALIDATION_FAILED,
                "申诉最多附带 " + MAX_MEDIA + " 张图片");
        Invariant.check(attachments.stream().distinct().count() == attachments.size(), ErrorCode.VALIDATION_FAILED,
                "申诉材料不能重复引用同一图片");

        String scopedKey = key.scopedTo(seller.actorId(), SUBMIT_ACTION);
        String fingerprint = RequestFingerprint.of(seller.tenantId(), listingId, reviewDecisionId, text, attachments);
        return unitOfWork.inTransaction(() -> {
            Optional<IdempotentCommandRepository.Claim> existing = idempotency.lookup(scopedKey);
            if (existing.isPresent()) return replaySubmission(seller, existing.get(), fingerprint);

            SecondhandListing listing = listings.findByIdInTenantForUpdate(listingId, seller.tenantId())
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("商品不存在: " + listingId));
            Invariant.check(listing.sellerId().equals(seller.actorId()), ErrorCode.ACCESS_DENIED,
                    "只有商品卖家本人可以申诉");
            var decision = reviews.findDecisionForUpdate(seller.tenantId(), listingId, reviewDecisionId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("商品审核决定不存在: " + reviewDecisionId));
            Invariant.check(decision.decision() == SecondhandListingReviewRepository.ReviewRecord.Decision.REJECT
                            || decision.decision() == SecondhandListingReviewRepository.ReviewRecord.Decision.TAKEDOWN,
                    ErrorCode.CONFLICT, "只有驳回或违规下架决定可以申诉");
            Invariant.check(reviews.findLatestForListing(seller.tenantId(), listingId)
                            .map(latest -> latest.recordId().equals(reviewDecisionId)).orElse(false),
                    ErrorCode.CONFLICT, "只能申诉当前商品最近一次可申诉的审核决定");
            SecondhandListing.State requiredState = decision.decision()
                    == SecondhandListingReviewRepository.ReviewRecord.Decision.REJECT
                    ? SecondhandListing.State.REJECTED : SecondhandListing.State.REMOVED;
            Invariant.check(listing.state() == requiredState, ErrorCode.CONFLICT,
                    "商品当前状态与审核决定不匹配");
            Invariant.check(appeals.findByReviewDecision(seller.tenantId(), reviewDecisionId).isEmpty(),
                    ErrorCode.CONFLICT, "该审核决定已经提交过申诉");

            // 适配器在同一事务内按媒体 ID 排序并 FOR UPDATE，校验租户、卖家、用途、审核态和删除态。
            media.requireAttachableImages(seller.tenantId(), seller.actorId(), attachments);
            Instant now = time.now().truncatedTo(ChronoUnit.MICROS);
            PublicId appealId = PublicId.random();
            if (!idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, seller.actorId(),
                    seller.tenantId(), SUBMIT_ACTION, appealId, now, null, fingerprint))) {
                return replaySubmission(seller, idempotency.lookup(scopedKey)
                        .orElseThrow(() -> ErrorCode.CONFLICT.of("申诉正在处理中")), fingerprint);
            }
            appeals.insertSubmission(new SecondhandListingAppealRepository.Appeal(appealId, seller.tenantId(),
                    listingId, reviewDecisionId, seller.actorId(), text, now, attachments, null, null, null, null));
            appeals.insertMedia(seller.tenantId(), appealId, attachments);
            idempotency.complete(scopedKey, appealId, now);
            return new SecondhandListingAppealRepository.Appeal(appealId, seller.tenantId(), listingId,
                    reviewDecisionId, seller.actorId(), text, now, attachments, null, null, null, null);
        });
    }

    public SecondhandListingAppealRepository.Appeal submitForLatestDecision(ActiveTenant seller, PublicId listingId,
            String submissionText, List<PublicId> mediaIds, IdempotencyKey key) {
        Objects.requireNonNull(seller, "seller");
        SecondhandListing listing = listings.findByIdInTenant(listingId, seller.tenantId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("商品不存在: " + listingId));
        Invariant.check(listing.sellerId().equals(seller.actorId()), ErrorCode.ACCESS_DENIED,
                "只有商品卖家本人可以申诉");
        var latest = reviews.findLatestForListing(seller.tenantId(), listingId)
                .orElseThrow(() -> ErrorCode.CONFLICT.of("商品没有可申诉的审核决定"));
        Invariant.check(latest.decision() == SecondhandListingReviewRepository.ReviewRecord.Decision.REJECT
                        || latest.decision() == SecondhandListingReviewRepository.ReviewRecord.Decision.TAKEDOWN,
                ErrorCode.CONFLICT, "只有驳回或违规下架决定可以申诉");
        return submit(seller, listingId, latest.recordId(), submissionText, mediaIds, key);
    }

    public Optional<SecondhandListingAppealRepository.Appeal> mine(ActiveTenant seller, PublicId listingId) {
        Objects.requireNonNull(seller, "seller");
        SecondhandListing listing = listings.findByIdInTenant(listingId, seller.tenantId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("商品不存在: " + listingId));
        Invariant.check(listing.sellerId().equals(seller.actorId()), ErrorCode.ACCESS_DENIED,
                "只有商品卖家本人可以读取申诉");
        var latestReview = reviews.findLatestForListing(seller.tenantId(), listingId).orElse(null);
        if (latestReview == null) return Optional.empty();
        return appeals.findByReviewDecision(seller.tenantId(), latestReview.recordId());
    }

    public CursorPage<SecondhandListingAppealRepository.Appeal> pending(ActiveTenant admin, String cursor, int limit) {
        requireAdmin(admin);
        Invariant.check(limit >= 1 && limit <= MAX_PAGE_SIZE, ErrorCode.VALIDATION_FAILED,
                "申诉分页尺寸必须落在 1~" + MAX_PAGE_SIZE);
        return appeals.pagePending(admin.tenantId(), cursor, limit);
    }

    public SecondhandListingAppealRepository.Appeal detail(ActiveTenant admin, PublicId appealId) {
        requireAdmin(admin);
        return appeals.findByIdInTenant(admin.tenantId(), appealId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("商品申诉不存在: " + appealId));
    }

    /** 仅允许管理端读取确属该申诉的证据媒体 ID。下载签名由平台媒体服务另行签发。 */
    public PublicId requireEvidenceMedia(ActiveTenant admin, PublicId appealId, PublicId mediaId) {
        requireAdmin(admin);
        Invariant.check(appeals.findByIdInTenant(admin.tenantId(), appealId).isPresent()
                        && appeals.mediaIds(admin.tenantId(), appealId).contains(mediaId),
                ErrorCode.RESOURCE_NOT_FOUND, "申诉证据不存在");
        return mediaId;
    }

    public DecisionResult decide(ActiveTenant admin, PublicId appealId, DecisionCommand command,
                                 IdempotencyKey key) {
        requireAdmin(admin);
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(key, "key");
        String reason = Invariant.requireText(command.reason(), ErrorCode.VALIDATION_FAILED,
                "申诉裁决说明必填").strip();
        Invariant.check(reason.length() >= 4 && reason.length() <= 500, ErrorCode.VALIDATION_FAILED,
                "申诉裁决说明必须为 4 至 500 字");
        String scopedKey = key.scopedTo(admin.actorId(), DECIDE_ACTION);
        String fingerprint = RequestFingerprint.of(admin.tenantId(), appealId, command.outcome(),
                command.expectedListingVersion(), reason);
        return unitOfWork.inTransaction(() -> {
            Optional<IdempotentCommandRepository.Claim> existing = idempotency.lookup(scopedKey);
            if (existing.isPresent()) return replayDecision(admin, existing.get(), fingerprint);

            var appeal = appeals.findByIdInTenantForUpdate(admin.tenantId(), appealId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("商品申诉不存在: " + appealId));
            Invariant.check(appeal.pending(), ErrorCode.CONFLICT, "该申诉已经裁决");
            SecondhandListing listing = listings.findByIdInTenantForUpdate(appeal.listingId(), admin.tenantId())
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("商品不存在: " + appeal.listingId()));
            Invariant.check(listing.version() == command.expectedListingVersion(),
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "商品状态已变化，请刷新申诉详情");
            var source = reviews.findDecisionForUpdate(admin.tenantId(), appeal.listingId(), appeal.sourceReviewId())
                    .orElseThrow(() -> ErrorCode.CONFLICT.of("申诉关联的审核决定已不存在"));
            SecondhandListing.State sourceState = source.decision()
                    == SecondhandListingReviewRepository.ReviewRecord.Decision.REJECT
                    ? SecondhandListing.State.REJECTED : SecondhandListing.State.REMOVED;
            Invariant.check(listing.state() == sourceState, ErrorCode.CONFLICT,
                    "商品状态已不再对应此申诉");

            Instant now = time.now().truncatedTo(ChronoUnit.MICROS);
            PublicId decisionId = PublicId.random();
            if (!idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, admin.actorId(),
                    admin.tenantId(), DECIDE_ACTION, appealId, now, null, fingerprint))) {
                return replayDecision(admin, idempotency.lookup(scopedKey)
                        .orElseThrow(() -> ErrorCode.CONFLICT.of("申诉裁决正在处理中")), fingerprint);
            }

            SecondhandListing after = listing;
            if (command.outcome() == SecondhandListingAppealRepository.Outcome.OVERTURNED) {
                after = listing.appealOverturned(listing.state(), listing.version(), now);
                Invariant.check(listings.compareAndSet(after, listing.state(), listing.version()),
                        ErrorCode.CONFLICT, "商品已被并发处理，请刷新后重试");
            }
            appeals.appendDecision(new SecondhandListingAppealRepository.DecisionRecord(decisionId,
                    admin.tenantId(), appealId, admin.actorId(), command.outcome(), reason, now,
                    command.expectedListingVersion()));
            idempotency.complete(scopedKey, appealId, now);
            var decidedAppeal = new SecondhandListingAppealRepository.Appeal(appeal.appealId(), appeal.tenantId(),
                    appeal.listingId(), appeal.sourceReviewId(), appeal.sellerId(), appeal.submissionText(),
                    appeal.submittedAt(), appeal.mediaIds(), command.outcome(), admin.actorId(), now, reason);
            return new DecisionResult(decidedAppeal, after, false);
        });
    }

    private SecondhandListingAppealRepository.Appeal replaySubmission(ActiveTenant actor,
            IdempotentCommandRepository.Claim claim, String fingerprint) {
        Invariant.check(claim.completed(), ErrorCode.CONFLICT, "申诉正在处理中");
        Invariant.check(claim.tenantId() == actor.tenantId(), ErrorCode.RESOURCE_NOT_FOUND,
                "商品申诉不存在: " + claim.resultId());
        RequestFingerprint.requireSame(claim, fingerprint);
        return appeals.findByIdInTenantForUpdate(actor.tenantId(), claim.resultId())
                .filter(appeal -> appeal.sellerId().equals(actor.actorId()))
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("商品申诉不存在: " + claim.resultId()));
    }

    private DecisionResult replayDecision(ActiveTenant admin, IdempotentCommandRepository.Claim claim,
                                          String fingerprint) {
        Invariant.check(claim.completed(), ErrorCode.CONFLICT, "申诉裁决正在处理中");
        Invariant.check(claim.tenantId() == admin.tenantId(), ErrorCode.RESOURCE_NOT_FOUND,
                "商品申诉不存在: " + claim.resultId());
        RequestFingerprint.requireSame(claim, fingerprint);
        var appeal = appeals.findByIdInTenantForUpdate(admin.tenantId(), claim.resultId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("商品申诉不存在: " + claim.resultId()));
        var listing = listings.findByIdInTenant(appeal.listingId(), admin.tenantId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("商品不存在: " + appeal.listingId()));
        return new DecisionResult(appeal, listing, true);
    }

    private static void requireAdmin(ActiveTenant actor) {
        Objects.requireNonNull(actor, "actor");
        Invariant.check(actor.role() != null && actor.role().schoolAdministrator(), ErrorCode.ACCESS_DENIED,
                "商品申诉处理需要校级管理员身份");
    }

    public record DecisionCommand(SecondhandListingAppealRepository.Outcome outcome, String reason,
                                  long expectedListingVersion) {
        public DecisionCommand {
            Objects.requireNonNull(outcome, "outcome");
        }
    }

    public record DecisionResult(SecondhandListingAppealRepository.Appeal appeal,
                                 SecondhandListing listing, boolean replayed) { }
}
