package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.function.Function;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.CourseRatingRepository.RatingRow;
import com.feige.v2.platform.rating.CourseRating;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqCourseRatingRepository} 的语句形状断言：uk_rating 的 1062 = 一人一课已评价、
 * 可见性快照随行写入与读回（详情与列表共用同一份）、正文密文 AAD 绑评价 id。
 */
class JooqCourseRatingRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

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

    private static final Field<?>[] ROW = {ID, TENANT_ID, COURSE_ID, ACCOUNT_ID, SCORE, COMMENT, STATE,
            CREATED_AT, VERSION, SNAPSHOT_POLICY, SNAPSHOT_VERIFICATION, SNAPSHOT_VERIFICATION_SCHOOL,
            SNAPSHOT_ANONYMOUS, SNAPSHOT_PSEUDONYM, SNAPSHOT_VISIBILITY};

    private static final Function<String, byte[]> BYTES =
            text -> text == null ? null : com.feige.v2.infrastructure.db.UuidBytes.toBytes(text);

    private RecordingDatabase db;
    private AesGcmCipher cipher;
    private JooqCourseRatingRepository repository;
    private PublicId ratingId;
    private PublicId courseId;
    private PublicId accountId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        cipher = new AesGcmCipher(key);
        repository = new JooqCourseRatingRepository(db.dsl(), cipher);
        ratingId = PublicId.random();
        courseId = PublicId.random();
        accountId = PublicId.random();
    }

    private CourseRating rating() {
        return CourseRating.publish(ratingId, 7L, courseId, accountId, new BigDecimal("4.5"), "讲得不错",
                T0);
    }

    private ContentVisibilitySnapshot snapshot() {
        return new ContentVisibilitySnapshot(ratingId, 7L, accountId, VerificationStatus.VERIFIED, 7L,
                false, accountId, ContentVisibilitySnapshot.Visibility.SCHOOL_ONLY, 3L);
    }

    private Object[] row(CourseRating source) {
        return new Object[] {BYTES.apply(source.id().value()), source.tenantId(),
                BYTES.apply(source.courseId().value()), BYTES.apply(source.accountId().value()),
                source.score(),
                source.comment() == null ? null
                        : cipher.encrypt(source.comment(), "course_rating:" + source.id().value()
                                + ":comment"),
                source.state(), LocalDateTime.ofInstant(source.createdAt(), ZoneOffset.UTC),
                source.version(), 3L, "VERIFIED", 7L, Boolean.FALSE,
                BYTES.apply(accountId.value()), "SCHOOL_ONLY"};
    }

    @Test
    @DisplayName("insert：uk_rating 冲突返回 false（一人一课）；快照列随行固化")
    void insertDuplicateRating() {
        assertThat(repository.insert(rating(), snapshot())).isTrue();
        assertThat(db.lastBindings()).contains("PUBLISHED", "SCHOOL_ONLY", 3L);

        db.enqueueDuplicateKey("uk_rating");
        assertThat(repository.insert(rating(), snapshot()))
                .as("同一用户对同一课程已评价：调用方应拒绝而不是覆盖")
                .isFalse();

        db.enqueueDuplicateKey("PRIMARY");
        assertThatThrownBy(() -> repository.insert(rating(), snapshot()))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("update：状态迁移 CAS（隐藏/恢复），正文随版本重写")
    void updateCas() {
        CourseRating hidden = rating().hidden();

        assertThat(repository.update(hidden, 1L)).isTrue();
        assertThat(db.setPart()).contains("`state` = ?").contains("`version` = ?");
        assertThat(db.wherePart()).contains("`id` = ?").contains("`tenant_id` = ?")
                .contains("`version` = ?");

        db.enqueueUpdateCount(0);
        assertThat(repository.update(hidden, 1L)).isFalse();
    }

    @Test
    @DisplayName("listPublishedOfCourse / rowOf：PUBLISHED 谓词 + 快照完整还原（作者认证状态、档位）")
    void listPublishedWithSnapshot() {
        db.enqueueRows(ROW, row(rating()));
        var rows = repository.listPublishedOfCourse(courseId, 10);

        assertThat(db.wherePart()).contains("`course_id` = ?").contains("`state` = ?");
        assertThat(rows).hasSize(1);
        RatingRow ratingRow = rows.get(0);
        assertThat(ratingRow.rating().score()).isEqualByComparingTo(new BigDecimal("4.5"));
        assertThat(ratingRow.rating().comment()).isEqualTo("讲得不错");
        assertThat(ratingRow.visibility().authorVerification())
                .isEqualTo(VerificationStatus.VERIFIED);
        assertThat(ratingRow.visibility().visibility())
                .isEqualTo(ContentVisibilitySnapshot.Visibility.SCHOOL_ONLY);
        assertThat(ratingRow.visibility().policyVersion()).isEqualTo(3L);
    }

    @Test
    @DisplayName("listOfCourse：键集翻页（id > cursor）")
    void listOfCourseKeyset() {
        db.enqueueRows(ROW, row(rating()));
        var page = repository.listOfCourse(courseId, "PUBLISHED", null, 10);
        assertThat(page.hasMore()).isFalse();

        db.enqueueRows(ROW, row(rating()));
        repository.listOfCourse(courseId, "PUBLISHED", ratingId, 10);
        assertThat(db.wherePart()).contains("`id` > ?");
    }

    @Test
    @DisplayName("publishedScoreHistogram：GROUP BY score 在库侧聚合，只回计数不回正文")
    void publishedScoreHistogramAggregatesInSql() {
        db.enqueueRows(new Field<?>[] {SCORE, field(name("count"), Integer.class)},
                new Object[] {new BigDecimal("5.0"), 3},
                new Object[] {new BigDecimal("4.0"), 1});

        var histogram = repository.publishedScoreHistogram(courseId);

        assertThat(db.last().normalised()).as("分组必须落在 SQL 里，不能靠应用层扫全表")
                .contains("group by").contains("`score`");
        assertThat(db.wherePart()).contains("`course_id` = ?").contains("`state` = ?");
        assertThat(db.lastBindings()).contains("PUBLISHED");
        assertThat(db.lastSql()).as("聚合只取分值计数，不读密文正文").doesNotContain("comment_ciphertext");
        assertThat(histogram).hasSize(2);
        assertThat(histogram.get(0).score()).isEqualByComparingTo("5.0");
        assertThat(histogram.get(0).count()).isEqualTo(3L);
        assertThat(histogram.get(1).score()).isEqualByComparingTo("4.0");
        assertThat(histogram.get(1).count()).isEqualTo(1L);
    }

    @Test
    @DisplayName("byCourseAndAccount / countOfCourse：唯一键两列与状态计数")
    void byCourseAndAccountAndCount() {
        db.enqueueRows(ROW, row(rating()));
        assertThat(repository.byCourseAndAccount(courseId, accountId)).isPresent();
        assertThat(db.wherePart()).contains("`course_id` = ?").contains("`account_id` = ?");

        db.enqueueRows(new Field<?>[] {field(name("count"), Long.class)}, new Object[] {5L});
        assertThat(repository.countOfCourse(courseId, "PUBLISHED")).isEqualTo(5L);
        assertThat(db.wherePart()).contains("`state` = ?");
    }
}
