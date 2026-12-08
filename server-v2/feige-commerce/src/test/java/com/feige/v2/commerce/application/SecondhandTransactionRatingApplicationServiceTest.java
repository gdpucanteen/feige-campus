package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.domain.support.TradeDeadlineSource;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating;
import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating.Dimensions;
import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating.RatedSide;
import com.feige.v2.commerce.port.SecondhandTransactionRatingRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SecondhandTransactionRatingApplicationServiceTest {

    private static final long TENANT = 101L;
    private static final Instant NOW = Instant.parse("2026-10-01T08:00:00Z");

    private final PublicId orderId = PublicId.random();
    private final PublicId buyerId = PublicId.random();
    private final PublicId sellerId = PublicId.random();
    private final InMemoryRatings ratings = new InMemoryRatings();
    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(NOW);
    private final SecondhandTransactionRatingApplicationService service =
            new SecondhandTransactionRatingApplicationService(ratings, time);
    private ActiveTenant buyer;
    private ActiveTenant seller;

    @BeforeEach
    void setUp() {
        buyer = new ActiveTenant(buyerId, TENANT, TENANT, ActorRole.STUDENT, 1, java.util.Set.of());
        seller = new ActiveTenant(sellerId, TENANT, TENANT, ActorRole.STUDENT, 1, java.util.Set.of());
        ratings.order = new SecondhandTransactionRatingRepository.OrderFacts(
                orderId, TENANT, buyerId, sellerId, TradeOrderState.COMPLETED);
    }

    @Test
    @DisplayName("运营发布边界：评价按租户收紧字符上限")
    void tenantPublishBoundsTightenRatingComment() {
        service.setCommentLimit(tenantId -> tenantId == TENANT ? 2 : 500);
        var tooLong = new SecondhandTransactionRatingApplicationService.RateCommand(
                orderId, 88, new Dimensions(90, 80, 94), "abcd");
        assertThat(catchThrowable(() -> service.rate(buyer, tooLong))).isInstanceOf(V2Exception.class);
        assertThat(ratings.saved).isEmpty();
    }

    @Test
    @DisplayName("completed order: buyer and seller each may create one independent rating")
    void eachParticipantMayRateOnceOnCompletedOrder() {
        var fromBuyer = service.rate(buyer, command(91));
        var fromSeller = service.rate(seller, command(84));

        assertThat(fromBuyer.raterId()).isEqualTo(buyerId);
        assertThat(fromBuyer.rateeId()).isEqualTo(sellerId);
        assertThat(fromBuyer.side()).isEqualTo(RatedSide.BUYER);
        assertThat(fromSeller.raterId()).isEqualTo(sellerId);
        assertThat(fromSeller.rateeId()).isEqualTo(buyerId);
        assertThat(fromSeller.side()).isEqualTo(RatedSide.SELLER);
        assertThat(ratings.findForOrder(TENANT, orderId)).hasSize(2);
    }

    @Test
    @DisplayName("学校策略拒绝交易评价时不写入评价")
    void actionDecisionDeniesRatingBeforeInsert() {
        service.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().key, com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED,
                request.action().unverified, 4L));

        assertThatThrownBy(() -> service.rate(buyer, command(91)))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
        assertThat(ratings.saved).isEmpty();
    }

    @Test
    @DisplayName("non-completed, missing, or cross-tenant orders cannot be rated")
    void onlyCompletedTenantOrderCanBeRated() {
        ratings.order = new SecondhandTransactionRatingRepository.OrderFacts(
                orderId, TENANT, buyerId, sellerId, TradeOrderState.SHIPPED);
        assertThat(catchThrowable(() -> service.rate(buyer, command(90)))).isInstanceOf(V2Exception.class);

        ratings.order = null;
        assertThat(catchThrowable(() -> service.rate(buyer, command(90)))).isInstanceOf(V2Exception.class);

        ratings.order = new SecondhandTransactionRatingRepository.OrderFacts(
                orderId, TENANT + 1, buyerId, sellerId, TradeOrderState.COMPLETED);
        assertThat(catchThrowable(() -> service.rate(buyer, command(90)))).isInstanceOf(V2Exception.class);
        assertThat(ratings.saved).isEmpty();
    }

    @Test
    @DisplayName("an unrelated tenant user cannot rate even if they know the order id")
    void nonParticipantCannotRate() {
        ActiveTenant stranger = new ActiveTenant(PublicId.random(), TENANT, TENANT,
                ActorRole.STUDENT, 1, java.util.Set.of());

        assertThat(catchThrowable(() -> service.rate(stranger, command(90)))).isInstanceOf(V2Exception.class);
        assertThat(ratings.saved).isEmpty();
    }

    @Test
    @DisplayName("overall and dimension scores are constrained to 0..100")
    void scoreRangeIsValidated() {
        assertThat(catchThrowable(() -> command(-1))).isInstanceOf(V2Exception.class);
        assertThat(catchThrowable(() -> command(101))).isInstanceOf(V2Exception.class);
        assertThat(catchThrowable(() -> new Dimensions(100, 0, 101)))
                .isInstanceOf(V2Exception.class);

        var zero = service.rate(buyer, command(0));
        assertThat(zero.score()).isZero();
    }

    @Test
    @DisplayName("dimensions are stored, comments are trimmed and bounded")
    void dimensionsAndCommentAreValidatedAndNormalized() {
        var rating = service.rate(buyer, new SecondhandTransactionRatingApplicationService.RateCommand(
                orderId, 88, new Dimensions(90, 80, 94), "  娴溿倖妲楁い鍝勫焺  "));

        assertThat(rating.dimensions()).isEqualTo(new Dimensions(90, 80, 94));
        assertThat(rating.comment()).isEqualTo("娴溿倖妲楁い鍝勫焺");

        assertThat(catchThrowable(() -> new SecondhandTransactionRatingApplicationService.RateCommand(
                orderId, 88, new Dimensions(90, 80, 94), "x".repeat(501))))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("duplicate submission is rejected by the application and repository uniqueness boundary")
    void sameParticipantCannotRateTwice() {
        service.rate(buyer, command(90));

        assertThat(catchThrowable(() -> service.rate(buyer, command(100)))).isInstanceOf(V2Exception.class);
        assertThat(ratings.findForOrder(TENANT, orderId)).hasSize(1);
    }

    @Test
    @DisplayName("评价窗口现货：完结 20 天后按默认 15 天窗口必须拒绝，14 天内仍可评（边界 = 到点即拒）")
    void ratingWindowIsEnforcedFromCompletion() {
        ratings.order = new SecondhandTransactionRatingRepository.OrderFacts(
                orderId, TENANT, buyerId, sellerId, TradeOrderState.COMPLETED, NOW.minus(Duration.ofDays(20)));

        assertThatThrownBy(() -> service.rate(buyer, command(90)))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("Rating window has closed");
        assertThat(ratings.saved).isEmpty();

        // 差一天：仍在窗口内
        time.advance(Duration.ofDays(-19));
        var accepted = service.rate(buyer, command(90));
        assertThat(accepted.score()).isEqualTo(90);

        // 恰好在截止时刻：现在 >= 截止即拒（不给"最后一秒"制造不确定的边界）
        ratings.saved.clear();
        time.advance(Duration.ofDays(1));
        ratings.order = new SecondhandTransactionRatingRepository.OrderFacts(
                orderId, TENANT, buyerId, sellerId, TradeOrderState.COMPLETED, time.now().minus(Duration.ofDays(15)));
        assertThatThrownBy(() -> service.rate(buyer, command(90)))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("Rating window has closed");

        var deadline = service.ratingDeadline(orderId, time.now().minus(Duration.ofDays(15)));
        assertThat(deadline).contains(time.now());
    }

    @Test
    @DisplayName("窗口设成 0 = 不设限：完结一百天后仍可评，且不向客户端下发截止时刻")
    void zeroWindowMeansNoDeadline() {
        var unlimited = new SecondhandTransactionRatingApplicationService(ratings, time, ratingWindow(null));
        ratings.order = new SecondhandTransactionRatingRepository.OrderFacts(
                orderId, TENANT, buyerId, sellerId, TradeOrderState.COMPLETED, NOW.minus(Duration.ofDays(100)));

        var rating = unlimited.rate(buyer, command(90));

        assertThat(rating.score()).isEqualTo(90);
        assertThat(unlimited.ratingDeadline(orderId, NOW.minus(Duration.ofDays(100)))).isEmpty();
    }

    @Test
    @DisplayName("窗口读热值：同一单在改小窗口后立刻按新值判（不靠重启、不锁存旧快照）")
    void windowFollowsCurrentConfiguration() {
        var wide = new SecondhandTransactionRatingApplicationService(ratings, time,
                ratingWindow(Duration.ofDays(90)));
        var narrow = new SecondhandTransactionRatingApplicationService(ratings, time,
                ratingWindow(Duration.ofDays(3)));
        ratings.order = new SecondhandTransactionRatingRepository.OrderFacts(
                orderId, TENANT, buyerId, sellerId, TradeOrderState.COMPLETED, NOW.minus(Duration.ofDays(10)));

        assertThat(wide.rate(buyer, command(90)).score()).isEqualTo(90);
        ratings.saved.clear();
        assertThatThrownBy(() -> narrow.rate(buyer, command(90)))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("Rating window has closed");
    }

    /** 只钉评价窗口的时限替身：其余窗口全关（本类用例只关心评价）。 */
    private static TradeDeadlineSource ratingWindow(Duration window) {
        return new TradeDeadlineSource() {
            @Override
            public Optional<Duration> paymentWindow() {
                return Optional.empty();
            }

            @Override
            public Optional<Duration> shipmentWindow() {
                return Optional.empty();
            }

            @Override
            public Optional<Duration> buyerAutoConfirmWindow() {
                return Optional.empty();
            }

            @Override
            public Optional<Duration> refundApproveWindow() {
                return Optional.empty();
            }

            @Override
            public Optional<Duration> ratingWindow() {
                return Optional.ofNullable(window);
            }
        };
    }

    private SecondhandTransactionRatingApplicationService.RateCommand command(int score) {
        return new SecondhandTransactionRatingApplicationService.RateCommand(orderId, score,
                new Dimensions(90, 80, 95), "valid comment");
    }

    private static final class InMemoryRatings implements SecondhandTransactionRatingRepository {
        private OrderFacts order;
        private final List<SecondhandTransactionRating> saved = new ArrayList<>();

        @Override
        public Optional<OrderFacts> findOrder(long tenantId, PublicId orderId) {
            return Optional.ofNullable(order).filter(value -> value.tenantId() == tenantId
                    && value.orderId().equals(orderId));
        }

        @Override
        public boolean insert(SecondhandTransactionRating rating) {
            if (saved.stream().anyMatch(value -> value.tenantId() == rating.tenantId()
                    && value.orderId().equals(rating.orderId()) && value.raterId().equals(rating.raterId()))) {
                return false;
            }
            saved.add(rating);
            return true;
        }

        @Override
        public List<SecondhandTransactionRating> findForOrder(long tenantId, PublicId orderId) {
            return saved.stream().filter(value -> value.tenantId() == tenantId && value.orderId().equals(orderId))
                    .toList();
        }

        @Override
        public List<SecondhandTransactionRating> findRecentForUser(long tenantId, PublicId userId, int limit) {
            return findForUser(tenantId, userId);
        }

        @Override
        public List<SecondhandTransactionRating> findForUser(long tenantId, PublicId userId) {
            return saved.stream().filter(value -> value.tenantId() == tenantId && value.rateeId().equals(userId))
                    .toList();
        }
    }
}
