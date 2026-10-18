package com.feige.v2.platform.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.rating.CourseRating;
import com.feige.v2.platform.rating.RatingAggregate;

/**
 * {@code course_rating} 仓储端口（V7）。
 *
 * <p>列对应：{@code id / tenant_id / course_id / account_id / score DECIMAL(3,1) /
 * comment_ciphertext / state(PUBLISHED/HIDDEN/DELETED) / created_at / version}，
 * 且 {@code UNIQUE KEY uk_rating (course_id, account_id)} —— 一人一课一条事实。
 *
 * <p>聚合值不落在本表：评分均值/分布由 {@link #publishedScoreHistogram} 在 SQL 侧聚合后派生，
 * 再写 {@link StatsCounterGateway}，杜绝读改写；也不把全量评价行读进内存。
 *
 * <p>{@link RatingRow#visibility()} 返回该评价的可见性快照（作者认证状态、是否匿名、策略版本），
 * 掩码判定统一通过 {@link ContentAccessGateway}，本端口不参与判定。
 */
public interface CourseRatingRepository {

    Optional<CourseRating> findById(PublicId id);

    /**
     * 详情读取：必须连同写入时固化的可见性快照一起返回。
     *
     * <p>详情与列表共用同一份快照，避免出现"列表挡得住、详情挡不住"的旁路。
     */
    Optional<RatingRow> rowOf(PublicId id);

    /** @return false 表示该用户对该课程已评价过（唯一键），调用方应拒绝而不是覆盖 */
    boolean insert(CourseRating rating, ContentVisibilitySnapshot visibility);

    boolean update(CourseRating rating, long expectedVersion);

    Optional<CourseRating> byCourseAndAccount(PublicId courseId, PublicId accountId);

    List<RatingRow> listPublishedOfCourse(PublicId courseId, int limit);

    /**
     * 评分直方图（{@code state=PUBLISHED}）：按分值分组的条数，按 score 升序。
     *
     * <p>聚合重算的<b>唯一</b>事实来源：{@code score} 是 {@code DECIMAL(3,1)}，分组结果至多 10 行，
     * 所以代价与评价总数无关，也不需要解密正文。此前用 {@link #listPublishedOfCourse} 带固定
     * 上限扫描全量行来派生聚合，热门课程一旦超过上限就会抛 {@code INTERNAL_ERROR} 使整次评价失败。
     */
    List<RatingAggregate.ScoreCount> publishedScoreHistogram(PublicId courseId);

    CursorPage<RatingRow> listOfCourse(PublicId courseId, String state, PublicId cursor, int limit);

    long countOfCourse(PublicId courseId, String state);

    /** 评价行 + 其可见性快照。 */
    record RatingRow(CourseRating rating, ContentVisibilitySnapshot visibility) {

        public RatingRow {
            if (rating == null) {
                throw new IllegalArgumentException("rating 不可为空");
            }
        }
    }
}
