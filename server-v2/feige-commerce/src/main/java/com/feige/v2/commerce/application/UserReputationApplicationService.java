package com.feige.v2.commerce.application;

import java.util.Objects;

import com.feige.v2.commerce.port.UserReputationQuery;
import com.feige.v2.commerce.port.UserReputationQuery.Reputation;
import com.feige.v2.kernel.id.PublicId;

/**
 * 用户好评率应用服务（V115 起替代原信用分）。
 *
 * <p>口径：好评率 = 收到的好评数 / 收到的评价总数（跑腿 + 二手评价跨校汇总）。
 * 从未被评价（totalCount=0）时 rate=0、rating="暂无评价"，前端据此展示空态，
 * 不把 0 当成差评。
 */
public final class UserReputationApplicationService {

    private final UserReputationQuery query;

    public UserReputationApplicationService(UserReputationQuery query) {
        this.query = Objects.requireNonNull(query, "query");
    }

    /** 某账号的好评率视图。 */
    public RatingView ratingOf(PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        Reputation rep = query.summary(accountId);
        long total = rep.totalCount();
        long positive = rep.positiveCount();
        if (total == 0) {
            return new RatingView(0, 0, 0.0, "暂无评价");
        }
        // 好评率保留两位小数（0.9 = 90%）；展示文案四舍五入成整百分数。
        double rate = Math.round((double) positive / total * 100.0) / 100.0;
        int percent = (int) Math.round((double) positive / total * 100.0);
        return new RatingView(positive, total, rate, percent + "%");
    }

    /** 好评率视图（契约 {@code UserRating}）。 */
    public record RatingView(long positiveCount, long totalCount, double rate, String rating) {
    }
}
