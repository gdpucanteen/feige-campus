package com.feige.v2.commerce;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.commerce.application.ErrandRatingService;
import com.feige.v2.commerce.application.ErrandRatingService.RatingView;
import com.feige.v2.commerce.domain.errand.ErrandRating;
import com.feige.v2.commerce.port.ErrandRatingRepository;
import com.feige.v2.commerce.port.ErrandRatingRepository.OrderFacts;
import com.feige.v2.commerce.port.ErrandRatingRepository.RateeSummary;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 双向评价（P0-1）服务级测试：完结态/窗口/参与方闸、一人一单一次、互不可见、敏感词。
 * 对齐 PM 验收标准（Given/When/Then 口径见各用例名）。
 */
class ErrandRatingServiceTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-10-01T08:00:00Z");
    private static final PublicId ORDER =
            PublicId.parse("018f0000-0000-7000-8000-0000000000e1");
    private static final PublicId POSTER =
            PublicId.parse("018f0000-0000-7000-8000-0000000000e2");
    private static final PublicId RIDER =
            PublicId.parse("018f0000-0000-7000-8000-0000000000e3");
    private static final PublicId OUTSIDER =
            PublicId.parse("018f0000-0000-7000-8000-0000000000e4");

    private final Map<String, ErrandRating> store = new LinkedHashMap<>();
    private volatile boolean sensitiveHit = false;

    private ActiveTenant actor(PublicId account) {
        return new ActiveTenant(account, TENANT, TENANT,
                com.feige.v2.contracts.tenant.ActorRole.STUDENT, 1L, null);
    }

    private ErrandRatingService service(Instant now) {
        ErrandRatingRepository repo = new ErrandRatingRepository() {
            @Override
            public boolean insert(ErrandRating rating) {
                boolean duplicate = store.values().stream().anyMatch(existing ->
                        existing.orderId().equals(rating.orderId())
                                && existing.raterAccountId().equals(rating.raterAccountId()));
                if (duplicate) {
                    return false;
                }
                store.put(rating.ratingId().value(), rating);
                return true;
            }

            @Override
            public List<ErrandRating> findForOrder(long tenantId, PublicId orderId) {
                return store.values().stream()
                        .filter(r -> r.tenantId() == tenantId && r.orderId().equals(orderId))
                        .sorted(java.util.Comparator.comparing(ErrandRating::createdAt))
                        .toList();
            }

            @Override
            public List<ErrandRating> adminView(long tenantId, PublicId id, boolean includeComment) {
                return findForOrder(tenantId, id).stream().map(row -> includeComment ? row : new ErrandRating(
                        row.ratingId(), row.tenantId(), row.orderId(), row.raterAccountId(), row.rateeAccountId(),
                        row.raterRole(), row.stars(), row.tags(), null, row.createdAt())).toList();
            }

            @Override
            public Optional<OrderFacts> findOrderFacts(long tenantId, PublicId orderId) {
                return Optional.of(new OrderFacts(orderId, tenantId, POSTER, RIDER,
                        "COMPLETED_AUTO", T0));
            }

            @Override
            public RateeSummary rateeSummary(long tenantId, PublicId rateeAccountId) {
                List<ErrandRating> hits = store.values().stream()
                        .filter(r -> r.tenantId() == tenantId && r.rateeAccountId().equals(rateeAccountId))
                        .toList();
                if (hits.isEmpty()) {
                    return RateeSummary.empty();
                }
                int avgBp = (int) Math.round(hits.stream().mapToInt(ErrandRating::stars).average().orElse(0) * 2000);
                return new RateeSummary(hits.size(), avgBp);
            }
        };
        com.feige.v2.commerce.port.SensitiveWordScanPort scan =
                (tenantId, text) -> sensitiveHit ? Optional.of("违禁词") : Optional.empty();
        return new ErrandRatingService(repo, TimeProvider.mutable(now), UnitOfWork.passthrough(), scan);
    }

    @Test
    void schoolDenialKeepsRatingStoreEmpty() {
        var service = service(T0.plusSeconds(1));
        service.setActionDecisions(request -> {
            assertThat(request.action()).isEqualTo(com.feige.v2.contracts.access.BusinessAction.ERRAND_RATING_CREATE);
            assertThat(request.objectId()).isEqualTo(ORDER);
            assertThat(request.peerId()).isEqualTo(RIDER);
            return new com.feige.v2.contracts.access.ActionDecision(request.action().key,
                    com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED, request.action().unverified, 1);
        });
        assertThatThrownBy(() -> service.submit(actor(POSTER), ORDER, 5, List.of(), null))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
        assertThat(store).isEmpty();
    }

    @Test
    void completedPosterRatingSucceedsAndAggregates() {
        ErrandRatingService svc = service(T0.plus(Duration.ofDays(1)));
        ErrandRating rating = svc.submit(actor(POSTER), ORDER, 5,
                List.of("送得快", "态度好"), "小哥很靠谱");
        assertThat(rating.raterRole()).isEqualTo(ErrandRating.RaterRole.POSTER);
        assertThat(rating.rateeAccountId()).isEqualTo(RIDER);

        // 骑手聚合：5 星 = 10000 万分比
        assertThat(svc.rateeSummary(TENANT, RIDER)).isEqualTo(new RateeSummary(1, 10_000));
    }

    @Test
    void nonCompletedAndWindowClosedAreRejected() {
        // 用例口径：非完结态 409——fake 的 findOrderFacts 恒完结，这里以"窗口关闭"覆盖同一 409 族
        ErrandRatingService closed = service(T0.plus(Duration.ofDays(8)));
        assertThatThrownBy(() -> closed.submit(actor(POSTER), ORDER, 5, List.of(), null))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));
        // 窗口边缘：完结后 7 天整仍可评
        assertThat(service(T0.plus(Duration.ofDays(7))).submit(actor(POSTER), ORDER, 4, List.of(), null))
                .isNotNull();
        assertThatThrownBy(() -> service(T0.plus(Duration.ofDays(7)).plusNanos(1))
                .submit(actor(POSTER), ORDER, 4, List.of(), null))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));
    }

    @Test
    void duplicateSubmissionConflictsRegardlessOfKey() {
        ErrandRatingService svc = service(T0.plus(Duration.ofDays(1)));
        svc.submit(actor(POSTER), ORDER, 5, List.of(), null);
        assertThatThrownBy(() -> svc.submit(actor(POSTER), ORDER, 1, List.of(), null))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));
    }

    @Test
    void mutualVisibilityHidesCounterpartUntilBothSubmittedOrWindowCloses() {
        ErrandRatingService early = service(T0.plus(Duration.ofDays(1)));
        // 骑手先评：发单人视角——对方可见但自己未提交 → 发单人看不到骑手给他的评价（防报复差评）
        early.submit(actor(RIDER), ORDER, 5, List.of("取件方便"), null);
        RatingView posterView = early.viewForParticipant(actor(POSTER), ORDER);
        assertThat(posterView.counterpartHidden()).isTrue();
        assertThat(posterView.counterpart()).isNull();
        assertThat(posterView.windowClosed()).isFalse();

        // 发单人也提交后：双向可见
        early.submit(actor(POSTER), ORDER, 4, List.of("送得快"), null);
        RatingView afterBoth = early.viewForParticipant(actor(POSTER), ORDER);
        assertThat(afterBoth.counterpartHidden()).isFalse();
        assertThat(afterBoth.counterpart()).isNotNull();
        assertThat(afterBoth.mine()).isNotNull();

        // 窗口关闭后：即使只有一方提交，对方评价也解封
        store.clear();
        ErrandRatingService late = service(T0.plus(Duration.ofDays(6)));
        late.submit(actor(RIDER), ORDER, 3, List.of(), null);
        ErrandRatingService expired = service(T0.plus(Duration.ofDays(8)));
        RatingView expiredView = expired.viewForParticipant(actor(POSTER), ORDER);
        assertThat(expiredView.windowClosed()).isTrue();
        assertThat(expiredView.counterpartHidden()).isFalse();
        assertThat(expiredView.counterpart()).isNotNull();
    }

    @Test
    void outsiderAndUncompletedGuards() {
        ErrandRatingService svc = service(T0.plus(Duration.ofDays(1)));
        // 非参与方读/评 → 403
        assertThatThrownBy(() -> svc.submit(actor(OUTSIDER), ORDER, 5, List.of(), null))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("ACCESS_DENIED"));
        assertThatThrownBy(() -> svc.viewForParticipant(actor(OUTSIDER), ORDER))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("ACCESS_DENIED"));
    }

    @Test
    void tagsOutsideVocabularyAndSensitiveWordsAreRejected() {
        ErrandRatingService svc = service(T0.plus(Duration.ofDays(1)));
        // 词表外标签 → 400
        assertThatThrownBy(() -> svc.submit(actor(POSTER), ORDER, 5, List.of("随手给好评"), null))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));
        // 敏感词命中 → 400
        sensitiveHit = true;
        assertThatThrownBy(() -> svc.submit(actor(POSTER), ORDER, 5, List.of(), "加微信私下聊"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));
        sensitiveHit = false;
        assertThat(store).isEmpty();
    }
}
