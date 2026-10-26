package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.feige.v2.commerce.port.UserReputationQuery;
import com.feige.v2.commerce.port.UserReputationQuery.Reputation;
import com.feige.v2.kernel.id.PublicId;

/**
 * 好评率应用服务单测（V115 起替代原信用分）：好评率 = 好评数 / 评价总数，空评价走空态。
 * 聚合 SQL 本身由 {@code JooqUserReputationQuery} 的集成测试覆盖，这里只钉口径与文案。
 */
class UserReputationApplicationServiceTest {

    private final PublicId user = PublicId.parse("018f0000-0000-7000-8000-0000000000f1");

    private UserReputationApplicationService service(Reputation rep) {
        UserReputationQuery query = accountId -> rep;
        return new UserReputationApplicationService(query);
    }

    @Test
    void noReviewsShowsEmptyState() {
        var view = service(Reputation.empty()).ratingOf(user);
        assertThat(view.positiveCount()).isZero();
        assertThat(view.totalCount()).isZero();
        assertThat(view.rate()).isZero();
        assertThat(view.rating()).isEqualTo("暂无评价");
    }

    @Test
    void computesRateFromPositiveAndTotal() {
        var view = service(new Reputation(100, 90)).ratingOf(user);
        assertThat(view.positiveCount()).isEqualTo(90);
        assertThat(view.totalCount()).isEqualTo(100);
        assertThat(view.rate()).isEqualTo(0.9);
        assertThat(view.rating()).isEqualTo("90%");
    }

    @Test
    void roundsToWholePercent() {
        var view = service(new Reputation(3, 2)).ratingOf(user);
        assertThat(view.rate()).isEqualTo(0.67);
        assertThat(view.rating()).isEqualTo("67%");
    }
}
