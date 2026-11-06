package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.conflictKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.conflictsOn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.instant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.pageOf;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireInstant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.port.CourseRatingRepository;
import com.feige.v2.platform.rating.CourseRating;
import com.feige.v2.platform.rating.RatingAggregate;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code course_rating} 的 jOOQ 仓储（V7 + V17 快照列）。
 *
 * <p>两条硬约束的落点：
 * <ul>
 *   <li><b>一人一课一条事实</b>：{@code uk_rating (course_id, account_id)} 的显式 1062 →
 *       {@link #insert} 返回 false，调用方拒绝而不是覆盖（先查后插挡不住并发评价）；
 *       PRIMARY 冲突（评价 id 复用）照抛 CONFLICT。</li>
 *   <li><b>可见性快照随行固化</b>（V17 {@code snapshot_*} 列）：{@link #insert} 把
 *       {@link ContentVisibilitySnapshot} 的策略版本/作者认证状态/匿名别名/可见性档位
 *       与评价行同事务落库；详情与列表读回**同一份**快照，杜绝"列表挡得住、详情挡不住"。
 *       掩码判定本身不在本类做——调用方拿 {@link RatingRow} 去问 {@code ContentAccessGateway}。</li>
 * </ul>
 * 聚合均值/分布不落本表：由 {@code listPublishedOfCourse} 派生后写 {@code stats_counter}。
 */
public final class JooqCourseRatingRepository implements CourseRatingRepository {

    private static final Table<?> RATING = table(name("course_rating"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> COURSE_ID = field(name("course_id"), byte[].class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<BigDecimal> SCORE = field(name("score"), BigDecimal.class);
    private static final Field<byte[]> COMMENT = field(name("comment_ciphertext"), byte[].class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<Long> SNAPSHOT_POLICY = field(name("snapshot_policy_version"), Long.class);
    private static final Field<String> SNAPSHOT_VERIFICATION =
            field(name("snapshot_author_verification"), String.class);
    private static final Field<Long> SNAPSHOT_VERIFICATION_SCHOOL =
            field(name("snapshot_author_verification_school_id"), Long.class);
    private static final Field<Boolean> SNAPSHOT_ANONYMOUS = field(name("snapshot_anonymous"), Boolean.class);
    private static final Field<byte[]> SNAPSHOT_PSEUDONYM = field(name("snapshot_pseudonym_id"), byte[].class);
    private static final Field<String> SNAPSHOT_VISIBILITY = field(name("snapshot_visibility"), String.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, COURSE_ID, ACCOUNT_ID, SCORE, COMMENT, STATE,
            CREATED_AT, VERSION, SNAPSHOT_POLICY, SNAPSHOT_VERIFICATION, SNAPSHOT_VERIFICATION_SCHOOL,
            SNAPSHOT_ANONYMOUS, SNAPSHOT_PSEUDONYM, SNAPSHOT_VISIBILITY};

    private static final String UK_RATING = "uk_rating";

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqCourseRatingRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public Optional<CourseRating> findById(PublicId id) {
        return rows(ID.eq(bytes(id)), 1).stream().findFirst();
    }

    @Override
    public Optional<RatingRow> rowOf(PublicId id) {
        return rowRows(ID.eq(bytes(id)), 1).stream().findFirst();
    }

    @Override
    public boolean insert(CourseRating rating, ContentVisibilitySnapshot visibility) {
        Objects.requireNonNull(rating, "rating");
        Objects.requireNonNull(visibility, "visibility");
        try {
            dsl.insertInto(RATING)
                    .set(ID, bytes(rating.id()))
                    .set(TENANT_ID, rating.tenantId())
                    .set(COURSE_ID, bytes(rating.courseId()))
                    .set(ACCOUNT_ID, bytes(rating.accountId()))
                    .set(SCORE, rating.score())
                    .set(COMMENT, rating.comment() == null ? null
                            : cipher.encrypt(rating.comment(), aad(rating.id())))
                    .set(STATE, rating.state())
                    .set(CREATED_AT, utc(rating.createdAt()))
                    .set(VERSION, rating.version())
                    .set(SNAPSHOT_POLICY, visibility.policyVersion())
                    .set(SNAPSHOT_VERIFICATION, visibility.authorVerification() == null
                            ? null : visibility.authorVerification().name())
                    .set(SNAPSHOT_VERIFICATION_SCHOOL, visibility.authorVerificationSchoolId())
                    .set(SNAPSHOT_ANONYMOUS, visibility.anonymous())
                    .set(SNAPSHOT_PSEUDONYM, bytes(visibility.authorPseudonymId()))
                    .set(SNAPSHOT_VISIBILITY, visibility.visibility().name())
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            if (conflictsOn(ex, UK_RATING)) {
                // 一人一课一条：并发评价的唯一键裁决，调用方应拒绝而不是覆盖
                return false;
            }
            throw ErrorCode.CONFLICT.of("评价 id 冲突: " + conflictKey(ex));
        }
        return true;
    }

    @Override
    public boolean update(CourseRating rating, long expectedVersion) {
        Objects.requireNonNull(rating, "rating");
        requireNextVersion(rating.version(), expectedVersion + 1, "CourseRating", rating.id());
        return dsl.update(RATING)
                .set(COMMENT, rating.comment() == null ? null
                        : cipher.encrypt(rating.comment(), aad(rating.id())))
                .set(STATE, rating.state())
                .set(VERSION, rating.version())
                .where(ID.eq(bytes(rating.id())))
                .and(TENANT_ID.eq(rating.tenantId()))
                .and(VERSION.eq(expectedVersion))
                .execute() == 1;
    }

    @Override
    public Optional<CourseRating> byCourseAndAccount(PublicId courseId, PublicId accountId) {
        return rows(COURSE_ID.eq(bytes(courseId)).and(ACCOUNT_ID.eq(bytes(accountId))), 1)
                .stream().findFirst();
    }

    @Override
    public List<RatingRow> listPublishedOfCourse(PublicId courseId, int limit) {
        return rowRows(COURSE_ID.eq(bytes(courseId)).and(STATE.eq(CourseRating.PUBLISHED)), limit);
    }

    /**
     * 聚合重算的事实源：{@code GROUP BY score} 在库侧完成，只回 ≤10 行计数。
     * 不选 {@code comment_ciphertext}，因此不触发任何解密，也不受评价总数影响。
     */
    @Override
    public List<RatingAggregate.ScoreCount> publishedScoreHistogram(PublicId courseId) {
        Field<Integer> hits = org.jooq.impl.DSL.count();
        return dsl.select(SCORE, hits)
                .from(RATING)
                .where(COURSE_ID.eq(bytes(courseId)).and(STATE.eq(CourseRating.PUBLISHED)))
                .groupBy(SCORE)
                .orderBy(SCORE)
                .fetch(record -> new RatingAggregate.ScoreCount(record.get(SCORE),
                        record.get(hits).longValue()));
    }

    @Override
    public CursorPage<RatingRow> listOfCourse(PublicId courseId, String state, PublicId cursor, int limit) {
        Condition condition = COURSE_ID.eq(bytes(courseId))
                .and(STATE.eq(state))
                .and(cursor == null ? org.jooq.impl.DSL.trueCondition() : ID.greaterThan(bytes(cursor)));
        List<RatingRow> fetched = rowRows(condition, limit + 1);
        return pageOf(fetched, limit, row -> row.rating().id().value());
    }

    @Override
    public long countOfCourse(PublicId courseId, String state) {
        Long count = dsl.selectCount()
                .from(RATING)
                .where(COURSE_ID.eq(bytes(courseId)))
                .and(STATE.eq(state))
                .fetchOne(0, long.class);
        return count == null ? 0L : count;
    }

    private List<CourseRating> rows(Condition condition, int limit) {
        return dsl.select(COLUMNS)
                .from(RATING)
                .where(condition)
                .orderBy(ID)
                .limit(limit)
                .fetch(this::mapRating);
    }

    private List<RatingRow> rowRows(Condition condition, int limit) {
        return dsl.select(COLUMNS)
                .from(RATING)
                .where(condition)
                .orderBy(ID)
                .limit(limit)
                .fetch(this::mapRow);
    }

    private CourseRating mapRating(Record row) {
        PublicId ratingId = requireColumn(id(row.get(ID)), "id", "CourseRating", null);
        byte[] comment = row.get(COMMENT);
        return new CourseRating(ratingId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "CourseRating", ratingId),
                requireColumn(id(row.get(COURSE_ID)), "course_id", "CourseRating", ratingId),
                requireColumn(id(row.get(ACCOUNT_ID)), "account_id", "CourseRating", ratingId),
                requireColumn(row.get(SCORE), "score", "CourseRating", ratingId),
                comment == null ? null
                        : new String(cipher.decrypt(comment, aad(ratingId)), StandardCharsets.UTF_8),
                requireColumn(row.get(STATE), "state", "CourseRating", ratingId),
                requireInstant(row.get(CREATED_AT), "created_at", "CourseRating", ratingId),
                requireColumn(row.get(VERSION), "version", "CourseRating", ratingId));
    }

    private RatingRow mapRow(Record row) {
        CourseRating rating = mapRating(row);
        return new RatingRow(rating, mapSnapshot(row, rating));
    }

    private ContentVisibilitySnapshot mapSnapshot(Record row, CourseRating rating) {
        VerificationStatus verification = row.get(SNAPSHOT_VERIFICATION) == null ? null
                : VerificationStatus.fromStorage(row.get(SNAPSHOT_VERIFICATION));
        String visibility = requireColumn(row.get(SNAPSHOT_VISIBILITY), "snapshot_visibility",
                "CourseRating", rating.id());
        try {
            return new ContentVisibilitySnapshot(rating.id(),
                    rating.tenantId(),
                    rating.accountId(),
                    verification,
                    row.get(SNAPSHOT_VERIFICATION_SCHOOL),
                    Boolean.TRUE.equals(row.get(SNAPSHOT_ANONYMOUS)),
                    id(row.get(SNAPSHOT_PSEUDONYM)),
                    ContentVisibilitySnapshot.Visibility.valueOf(visibility),
                    requireColumn(row.get(SNAPSHOT_POLICY), "snapshot_policy_version",
                            "CourseRating", rating.id()));
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.INTERNAL_ERROR.of("评价 " + rating.id().value() + " 的可见性快照非法: " + visibility);
        }
    }

    private static String aad(PublicId id) {
        return "course_rating:" + id.value() + ":comment";
    }
}
