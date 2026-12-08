package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.SecondhandListingAppealRepository;
import com.feige.v2.commerce.port.SecondhandListingMediaPort;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandListingReviewRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.Test;

class SecondhandListingAppealApplicationServiceTest {

    private static final long TENANT = 71L;
    private static final Instant NOW = Instant.parse("2026-12-07T01:00:00Z");

    private final SecondhandListingRepository listings = mock(SecondhandListingRepository.class);
    private final SecondhandListingReviewRepository reviews = mock(SecondhandListingReviewRepository.class);
    private final SecondhandListingAppealRepository appeals = mock(SecondhandListingAppealRepository.class);
    private final SecondhandListingMediaPort media = mock(SecondhandListingMediaPort.class);
    private final IdempotentCommandRepository idempotency = mock(IdempotentCommandRepository.class);
    private final TimeProvider time = TimeProvider.mutable(NOW);
    private final SecondhandListingAppealApplicationService service =
            new SecondhandListingAppealApplicationService(listings, reviews, appeals, media, idempotency,
                    UnitOfWork.passthrough(), time);

    @Test
    void sellerMayAppealOnlyTheirVisibleRejectedDecisionAndAttachOwnedImages() {
        PublicId sellerId = PublicId.random();
        PublicId listingId = PublicId.random();
        PublicId reviewId = PublicId.random();
        PublicId mediaId = PublicId.random();
        ActiveTenant seller = actor(sellerId, ActorRole.STUDENT);
        SecondhandListing listing = listing(listingId, sellerId, SecondhandListing.State.REJECTED, 3L);
        when(listings.findByIdInTenantForUpdate(listingId, TENANT)).thenReturn(Optional.of(listing));
        when(reviews.findDecisionForUpdate(TENANT, listingId, reviewId)).thenReturn(Optional.of(
                review(reviewId, listingId, SecondhandListingReviewRepository.ReviewRecord.Decision.REJECT)));
        when(reviews.findLatestForListing(TENANT, listingId)).thenReturn(Optional.of(
                review(reviewId, listingId, SecondhandListingReviewRepository.ReviewRecord.Decision.REJECT)));
        when(appeals.findByReviewDecision(TENANT, reviewId)).thenReturn(Optional.empty());
        when(idempotency.lookup(any())).thenReturn(Optional.empty());
        when(idempotency.tryClaim(any())).thenReturn(true);

        var submitted = service.submit(seller, listingId, reviewId, "商品描述与实物一致，请按补充照片重新复核。",
                List.of(mediaId), key("appeal-submit-01"));

        assertThat(submitted.listingId()).isEqualTo(listingId);
        assertThat(submitted.sourceReviewId()).isEqualTo(reviewId);
        assertThat(submitted.mediaIds()).containsExactly(mediaId);
        verify(media).requireAttachableImages(TENANT, sellerId, List.of(mediaId));
        verify(appeals).insertSubmission(any());
        verify(appeals).insertMedia(TENANT, submitted.appealId(), List.of(mediaId));
    }

    @Test
    void appealOverturnReturnsListingToReviewingAndAppendsDecision() {
        PublicId sellerId = PublicId.random();
        PublicId reviewerId = PublicId.random();
        PublicId listingId = PublicId.random();
        PublicId reviewId = PublicId.random();
        PublicId appealId = PublicId.random();
        ActiveTenant reviewer = actor(reviewerId, ActorRole.SCHOOL_ADMIN);
        SecondhandListing rejected = listing(listingId, sellerId, SecondhandListing.State.REJECTED, 7L);
        var appeal = appeal(appealId, listingId, reviewId, sellerId);
        when(reviews.findDecisionForUpdate(TENANT, listingId, reviewId)).thenReturn(Optional.of(
                review(reviewId, listingId, SecondhandListingReviewRepository.ReviewRecord.Decision.REJECT)));
        when(appeals.findByIdInTenantForUpdate(TENANT, appealId)).thenReturn(Optional.of(appeal));
        when(listings.findByIdInTenantForUpdate(listingId, TENANT)).thenReturn(Optional.of(rejected));
        when(listings.compareAndSet(any(), any(), any(Long.class))).thenReturn(true);
        when(idempotency.lookup(any())).thenReturn(Optional.empty());
        when(idempotency.tryClaim(any())).thenReturn(true);

        var result = service.decide(reviewer, appealId,
                new SecondhandListingAppealApplicationService.DecisionCommand(
                        SecondhandListingAppealRepository.Outcome.OVERTURNED, "补充照片证明原判依据不成立。", 7L),
                key("appeal-decision-01"));

        assertThat(result.listing().state()).isEqualTo(SecondhandListing.State.REVIEWING);
        assertThat(result.listing().state().publiclyVisible()).isFalse();
        verify(listings).compareAndSet(argThat(next -> next.state() == SecondhandListing.State.REVIEWING),
                eq(SecondhandListing.State.REJECTED), eq(7L));
        verify(appeals).appendDecision(any());
    }

    @Test
    void sellerCannotAppealAnotherSellersListing() {
        PublicId listingId = PublicId.random();
        ActiveTenant seller = actor(PublicId.random(), ActorRole.STUDENT);
        when(listings.findByIdInTenantForUpdate(listingId, TENANT)).thenReturn(Optional.of(
                listing(listingId, PublicId.random(), SecondhandListing.State.REJECTED, 1L)));

        assertThatThrownBy(() -> service.submit(seller, listingId, PublicId.random(),
                "请复核我的商品描述与图片材料。", List.of(), key("appeal-submit-02")))
                .hasMessageContaining("卖家本人");
    }

    @Test
    void completedSubmissionKeyReplaysTheOriginalAppealWithoutRevalidatingOrWriting() {
        PublicId sellerId = PublicId.random();
        PublicId listingId = PublicId.random();
        PublicId reviewId = PublicId.random();
        PublicId appealId = PublicId.random();
        ActiveTenant seller = actor(sellerId, ActorRole.STUDENT);
        String text = "商品说明与实物一致，补充材料在原始商品照片中可以核验。";
        List<PublicId> mediaIds = List.of();
        String scopedKey = key("appeal-submit-03").scopedTo(sellerId, "secondhand.listing-appeal-submit");
        String fingerprint = RequestFingerprint.of(TENANT, listingId, reviewId, text, mediaIds);
        when(idempotency.lookup(scopedKey)).thenReturn(Optional.of(new IdempotentCommandRepository.Claim(
                scopedKey, sellerId, TENANT, "secondhand.listing-appeal-submit", appealId, NOW.minusSeconds(10),
                NOW.minusSeconds(9), fingerprint)));
        var original = appeal(appealId, listingId, reviewId, sellerId);
        when(appeals.findByIdInTenantForUpdate(TENANT, appealId)).thenReturn(Optional.of(original));

        var replay = service.submit(seller, listingId, reviewId, text, mediaIds, key("appeal-submit-03"));

        assertThat(replay.appealId()).isEqualTo(appealId);
        verify(appeals, never()).insertSubmission(any());
        verify(media, never()).requireAttachableImages(any(Long.class), any(PublicId.class), any());
    }

    @Test
    void concurrentDecisionLosingListingCasDoesNotAppendDecision() {
        PublicId reviewerId = PublicId.random();
        PublicId sellerId = PublicId.random();
        PublicId listingId = PublicId.random();
        PublicId reviewId = PublicId.random();
        PublicId appealId = PublicId.random();
        ActiveTenant reviewer = actor(reviewerId, ActorRole.SCHOOL_ADMIN);
        var appeal = appeal(appealId, listingId, reviewId, sellerId);
        when(appeals.findByIdInTenantForUpdate(TENANT, appealId)).thenReturn(Optional.of(appeal));
        when(listings.findByIdInTenantForUpdate(listingId, TENANT)).thenReturn(Optional.of(
                listing(listingId, sellerId, SecondhandListing.State.REJECTED, 7L)));
        when(reviews.findDecisionForUpdate(TENANT, listingId, reviewId)).thenReturn(Optional.of(
                review(reviewId, listingId, SecondhandListingReviewRepository.ReviewRecord.Decision.REJECT)));
        when(idempotency.lookup(any())).thenReturn(Optional.empty());
        when(idempotency.tryClaim(any())).thenReturn(true);
        when(listings.compareAndSet(any(), any(), any(Long.class))).thenReturn(false);

        assertThatThrownBy(() -> service.decide(reviewer, appealId,
                new SecondhandListingAppealApplicationService.DecisionCommand(
                        SecondhandListingAppealRepository.Outcome.OVERTURNED, "原审核证据不足，撤销本次驳回。", 7L),
                key("appeal-decision-02")))
                .hasMessageContaining("并发处理");
        verify(appeals, never()).appendDecision(any());
    }

    private static SecondhandListing listing(PublicId listingId, PublicId sellerId,
                                             SecondhandListing.State state, long version) {
        return new SecondhandListing(listingId, TENANT, sellerId, "申诉测试商品", "商品描述",
                SecondhandListing.ConditionLevel.GOOD, com.feige.v2.kernel.money.Money.ofCnyMinor(1000),
                "books", List.of(), SecondhandListing.ContactPolicy.DM_ONLY, false, state, 0L, NOW, NOW,
                version, null, null, null);
    }

    private static SecondhandListingReviewRepository.ReviewRecord review(
            PublicId reviewId, PublicId listingId, SecondhandListingReviewRepository.ReviewRecord.Decision decision) {
        return new SecondhandListingReviewRepository.ReviewRecord(reviewId, TENANT, listingId, PublicId.random(),
                decision, "理由：商品图片不清晰。", NOW.minusSeconds(60));
    }

    private static SecondhandListingAppealRepository.Appeal appeal(PublicId appealId, PublicId listingId,
                                                                     PublicId reviewId, PublicId sellerId) {
        return new SecondhandListingAppealRepository.Appeal(appealId, TENANT, listingId, reviewId, sellerId,
                "商品图片足以说明商品状态，申请重新复核。", NOW, List.of(), null, null, null, null);
    }

    private static IdempotencyKey key(String value) {
        return IdempotencyKey.of(value);
    }

    private static ActiveTenant actor(PublicId id, ActorRole role) {
        return new ActiveTenant(id, TENANT, TENANT, role, 1L, java.util.Set.of());
    }
}
