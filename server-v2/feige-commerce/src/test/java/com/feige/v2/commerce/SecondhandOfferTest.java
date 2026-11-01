package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.commerce.domain.trade.SecondhandOffer;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

class SecondhandOfferTest {

    private static final Instant T0 = Instant.parse("2026-10-31T02:00:00Z");
    private static final PublicId BUYER = PublicId.random();
    private static final PublicId SELLER = PublicId.random();

    private static SecondhandOffer pending() {
        return SecondhandOffer.request(PublicId.random(), 1001L, PublicId.random(), BUYER, SELLER,
                Money.ofCnyMinor(9_900), "便宜点", T0);
    }

    @Test
    @DisplayName("发起：PENDING、24h 有效；金额非正/留言超长在构造期拒绝")
    void requestIsPendingWithTtl() {
        SecondhandOffer offer = pending();
        assertThat(offer.state()).isEqualTo(SecondhandOffer.State.PENDING);
        assertThat(offer.expiresAt()).isEqualTo(T0.plus(SecondhandOffer.TTL));
        assertThat(offer.respondedAt()).isNull();

        assertThatThrownBy(() -> SecondhandOffer.request(PublicId.random(), 1001L, PublicId.random(), BUYER, SELLER,
                Money.ofCnyMinor(0), null, T0))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> SecondhandOffer.request(PublicId.random(), 1001L, PublicId.random(), BUYER, SELLER,
                Money.ofCnyMinor(100), "x".repeat(201), T0))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    @DisplayName("卖家接受：只有卖家、PENDING、未过期；有效期延长 2h；买家不能接受")
    void acceptOnlyBySellerAndExtendsWindow() {
        SecondhandOffer offer = pending();
        assertThatThrownBy(() -> offer.accept(BUYER, T0))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));

        SecondhandOffer accepted = offer.accept(SELLER, T0.plus(Duration.ofHours(1)));
        assertThat(accepted.state()).isEqualTo(SecondhandOffer.State.ACCEPTED);
        assertThat(accepted.respondedAt()).isEqualTo(T0.plus(Duration.ofHours(1)));
        assertThat(accepted.expiresAt()).isEqualTo(T0.plus(Duration.ofHours(1)).plus(SecondhandOffer.ACCEPTED_TTL));

        assertThatThrownBy(() -> accepted.reject(SELLER, T0.plus(Duration.ofHours(2))))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test
    @DisplayName("拒绝/撤销：拒绝卖家专属；撤销买家专属且仅 PENDING")
    void rejectAndCancelGuards() {
        assertThatThrownBy(() -> pending().reject(BUYER, T0))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
        SecondhandOffer rejected = pending().reject(SELLER, T0);
        assertThat(rejected.state()).isEqualTo(SecondhandOffer.State.REJECTED);

        assertThatThrownBy(() -> pending().cancel(SELLER, T0))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
        assertThat(pending().cancel(BUYER, T0).state()).isEqualTo(SecondhandOffer.State.CANCELLED);

        SecondhandOffer accepted = pending().accept(SELLER, T0);
        assertThatThrownBy(() -> accepted.cancel(BUYER, T0.plusSeconds(1)))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test
    @DisplayName("消费：只有 ACCEPTED 且未过期；单次消费；过期后不可用")
    void consumeIsSingleUseAndExpiryBound() {
        SecondhandOffer accepted = pending().accept(SELLER, T0);
        SecondhandOffer consumed = accepted.consume(PublicId.random(), T0.plus(Duration.ofMinutes(10)));
        assertThat(consumed.state()).isEqualTo(SecondhandOffer.State.CONSUMED);
        assertThat(consumed.orderId()).isNotNull();
        assertThatThrownBy(() -> consumed.consume(PublicId.random(), T0.plus(Duration.ofMinutes(20))))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));

        assertThatThrownBy(() -> pending().consume(PublicId.random(), T0))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        SecondhandOffer expired = accepted.expire(T0.plus(SecondhandOffer.ACCEPTED_TTL));
        assertThat(expired.state()).isEqualTo(SecondhandOffer.State.EXPIRED);
        assertThatThrownBy(() -> expired.consume(PublicId.random(), T0.plus(SecondhandOffer.ACCEPTED_TTL)))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }
}
