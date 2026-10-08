package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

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
    private final TimeProvider time = TimeProvider.mutable(NOW);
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
        public List<SecondhandTransactionRating> findForUser(long tenantId, PublicId userId) {
            return saved.stream().filter(value -> value.tenantId() == tenantId && value.rateeId().equals(userId))
                    .toList();
        }
    }
}
