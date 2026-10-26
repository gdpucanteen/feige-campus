package com.feige.v2.commerce.port;

import com.feige.v2.kernel.id.PublicId;

/**
 * 用户好评率聚合读端口（V115 起替代原信用分）。
 *
 * <p>口径：被某账号<b>收到</b>的评价总数与好评数，跨校汇总——
 * {@code errand_rating.ratee_account_id}（跑腿评价）+
 * {@code secondhand_transaction_rating.ratee_id}（二手评价）。
 * 好评/差评由评价行的 {@code is_positive} 列判定（写入时按星级/综合分阈值落库，见各领域
 * {@code isPositive()}）。这是账号级信誉事实，不挂当前租户谓词。
 */
public interface UserReputationQuery {

    /**
     * 聚合某账号收到的评价数与好评数（跨全部学校租户）。
     *
     * @param accountId 被评人账号 id
     * @return 总数与好评数；从未被评价时 totalCount=0
     */
    Reputation summary(PublicId accountId);

    /** 好评率聚合行。 */
    record Reputation(long totalCount, long positiveCount) {

        public Reputation {
            if (positiveCount > totalCount) {
                throw new IllegalArgumentException("好评数不能超过评价总数");
            }
        }

        public static Reputation empty() {
            return new Reputation(0, 0);
        }
    }
}
