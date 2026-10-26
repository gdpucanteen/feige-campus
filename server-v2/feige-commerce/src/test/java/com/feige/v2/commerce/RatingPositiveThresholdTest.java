package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.feige.v2.commerce.domain.errand.ErrandRating;
import com.feige.v2.commerce.domain.errand.ErrandRating.RaterRole;
import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating;
import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating.Dimensions;
import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating.RatedSide;
import com.feige.v2.kernel.id.PublicId;

/**
 * 好评/差评派生口径锁测：写入落库的 {@code is_positive} 与 V115 历史回填必须同源。
 * 跑腿 stars>=4 好评；二手 score>=60 好评。
 */
class RatingPositiveThresholdTest {

    private final PublicId id = PublicId.parse("018f0000-0000-7000-8000-0000000000a1");
    private final PublicId a = PublicId.parse("018f0000-0000-7000-8000-0000000000a2");
    private final PublicId b = PublicId.parse("018f0000-0000-7000-8000-0000000000a3");
    private final Instant now = Instant.parse("2026-10-25T08:00:00Z");

    @Test
    void errandStarsThreshold() {
        assertThat(rating(4).isPositive()).isTrue();
        assertThat(rating(5).isPositive()).isTrue();
        assertThat(rating(3).isPositive()).isFalse();
        assertThat(rating(1).isPositive()).isFalse();
    }

    @Test
    void secondhandScoreThreshold() {
        assertThat(secondhand(60).isPositive()).isTrue();
        assertThat(secondhand(100).isPositive()).isTrue();
        assertThat(secondhand(59).isPositive()).isFalse();
        assertThat(secondhand(0).isPositive()).isFalse();
    }

    private ErrandRating rating(int stars) {
        return new ErrandRating(id, 101L, a, a, b, RaterRole.POSTER, stars, List.of(), null, now);
    }

    private SecondhandTransactionRating secondhand(int score) {
        return new SecondhandTransactionRating(id, 101L, a, a, b, RatedSide.BUYER, score,
                new Dimensions(score, score, score), null, now);
    }
}
