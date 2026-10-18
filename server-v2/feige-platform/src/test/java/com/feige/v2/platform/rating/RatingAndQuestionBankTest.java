package com.feige.v2.platform.rating;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.CourseRatingRepository;
import com.feige.v2.platform.port.QuestionAccessGateway;
import com.feige.v2.platform.port.QuestionBankRepository;
import com.feige.v2.platform.port.V2PlatformTestFakes;
import com.feige.v2.platform.schedule.Course;
import com.feige.v2.platform.schedule.CourseMaterial;
import com.feige.v2.platform.schedule.CourseSession;
import com.feige.v2.platform.schedule.Teacher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Task 11 验收：评分聚合由事实派生（不读改写）、匿名掩码走同一策略端口、
 * 举报/隐藏状态机、题库答案不出现在普通读接口。
 */
@DisplayName("评价与题库：派生聚合与答案隔离")
class RatingAndQuestionBankTest {

    private static final Instant T0 = Instant.parse("2026-08-20T00:00:00Z");

    private final PublicId courseId = V2PlatformTestFakes.id();
    private final PublicId authorOne = V2PlatformTestFakes.id();
    private final PublicId authorTwo = V2PlatformTestFakes.id();
    private final PublicId anonymousAlias = V2PlatformTestFakes.id();
    private final PublicId questionId = V2PlatformTestFakes.id();

    private FakeRatings ratings;
    private FakeSchedule schedule;
    private FakeQuestions questions;
    private V2PlatformTestFakes.FakeStats stats;
    private V2PlatformTestFakes.FakeReports reports;
    private V2PlatformTestFakes.FakeAccessGateway access;
    private FakeQuestionAccess questionAccess;
    private RatingApplicationService service;
    private ActiveTenant admin;

    @BeforeEach
    void setUp() {
        ratings = new FakeRatings();
        questions = new FakeQuestions();
        stats = new V2PlatformTestFakes.FakeStats();
        reports = new V2PlatformTestFakes.FakeReports();
        access = new V2PlatformTestFakes.FakeAccessGateway();
        questionAccess = new FakeQuestionAccess();
        schedule = new FakeSchedule();
        service = new RatingApplicationService(ratings, questions, schedule, stats, reports, access,
                questionAccess, TimeProvider.fixed(T0));
        admin = new ActiveTenant(V2PlatformTestFakes.id(), V2PlatformTestFakes.SCHOOL_A,
                V2PlatformTestFakes.SCHOOL_A, ActorRole.SCHOOL_ADMIN, 1L, java.util.Set.of());
        schedule.course = Course.imported(courseId, V2PlatformTestFakes.SCHOOL_A, "CS101", "编译原理", null,
                new BigDecimal("3.00"), null, T0);
        questions.rows.put(questionId, new QuestionBankItem(questionId, V2PlatformTestFakes.SCHOOL_A, courseId,
                "编译法的五个阶段是什么？", "词法/语法/语义/中间代码/代码生成", "ESSAY", 3, authorOne, T0));
    }

    private ActiveTenant student(PublicId id) {
        return new ActiveTenant(id, V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.SCHOOL_A,
                ActorRole.STUDENT, 1L, java.util.Set.of());
    }

    private ViewerAccess viewer(PublicId id, VerificationStatus status, Long schoolId) {
        return new ViewerAccess(id, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_A, status, schoolId,
                V2PlatformTestFakes.POLICY_VERSION);
    }

    // ------------------------------------------------------------------ 聚合

    @Test
    @DisplayName("聚合由事实派生：写读模型只 recompute，从不读改写")
    void aggregateIsDerivedNotReadModified() {
        service.submitRating(student(authorOne), courseId, new BigDecimal("5.0"), "讲得好");
        service.submitRating(student(authorTwo), courseId, new BigDecimal("3.5"), "一般般");

        RatingAggregate aggregate = service.recomputeAggregate(V2PlatformTestFakes.SCHOOL_A, courseId);

        assertThat(aggregate.count()).isEqualTo(2);
        assertThat(aggregate.average()).isEqualByComparingTo("4.25");
        // 5.0 -> 5 星档；3.5 向下归 3 星档
        assertThat(aggregate.distribution()).containsExactly(0L, 0L, 1L, 0L, 1L);
        assertThat(stats.incrementCalls).as("评分聚合不得走读改写的增量路径").isZero();
        // 两次提交各触发一次重算 + 本次显式重算 = 3 次 x 7 个指标（均值/计数/5 档分布）
        assertThat(stats.recomputeCalls).isEqualTo(21);
        assertThat(stats.value(V2PlatformTestFakes.SCHOOL_A, "COURSE", courseId,
                RatingApplicationService.METRIC_RATING_COUNT)).isEqualTo(2L);
        assertThat(stats.value(V2PlatformTestFakes.SCHOOL_A, "COURSE", courseId,
                RatingApplicationService.METRIC_RATING_AVERAGE_BASIS)).isEqualTo(425L);
        // 重算幂等：结果一致（第四次重算再写 7 个指标）
        assertThat(service.recomputeAggregate(V2PlatformTestFakes.SCHOOL_A, courseId)
                .sameValueAs(aggregate)).isTrue();
        assertThat(stats.recomputeCalls).isEqualTo(28);
        assertThat(stats.incrementCalls).isZero();
    }

    @Test
    @DisplayName("一人一课一条事实；重复评价被拒而不是覆盖")
    void oneRatingPerCoursePerAccount() {
        service.submitRating(student(authorOne), courseId, new BigDecimal("4.0"), "不错");
        assertThatThrownBy(() -> service.submitRating(student(authorOne), courseId, new BigDecimal("1.0"),
                "改主意了"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        assertThat(ratings.rows).hasSize(1);
    }

    @Test
    @DisplayName("评分越界与非一位小数被拒")
    void scoreDomainIsValidated() {
        assertThatThrownBy(() -> service.submitRating(student(authorOne), courseId, new BigDecimal("6.0"), "x"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.submitRating(student(authorOne), courseId, new BigDecimal("0.0"), "x"))
                .isInstanceOf(IllegalArgumentException.class);
        // 超过 1 位小数的输入统一到 0.1 步进（DECIMAL(3,1)），而不是拒掉用户
        service.submitRating(student(authorOne), courseId, new BigDecimal("4.25"), "x");
        assertThat(ratings.rows.get(0).rating().score()).isEqualByComparingTo(new BigDecimal("4.3"));
    }

    @Test
    @DisplayName("0.5 步进向下归星档")
    void starBucketsFloorToNearestStar() {
        assertThat(RatingAggregate.starBucket(new BigDecimal("4.5"))).isEqualTo(4);
        assertThat(RatingAggregate.starBucket(new BigDecimal("5.0"))).isEqualTo(5);
        assertThat(RatingAggregate.starBucket(new BigDecimal("0.5"))).isEqualTo(1);
    }

    @Test
    @DisplayName("聚合下推到 SQL 直方图后不再有扫描上限：1500 条评价照常重算")
    void aggregateHasNoScanCeiling() {
        // 旧实现按固定上限（1000）扫描全量评价行来派生聚合，第 1001 条起必然 INTERNAL_ERROR，
        // 于是"越热门的课越评价不了"。这里直接放 1500 条，验证聚合代价与总数无关。
        for (int i = 0; i < 1000; i++) {
            seedRating(new BigDecimal("5.0"));
        }
        for (int i = 0; i < 500; i++) {
            seedRating(new BigDecimal("4.0"));
        }

        RatingAggregate aggregate = service.recomputeAggregate(V2PlatformTestFakes.SCHOOL_A, courseId);

        assertThat(aggregate.count()).isEqualTo(1500L);
        // (1000×5.0 + 500×4.0) / 1500 = 4.6667 → 4.67
        assertThat(aggregate.average()).isEqualByComparingTo("4.67");
        assertThat(aggregate.distribution()).containsExactly(0L, 0L, 0L, 500L, 1000L);
        assertThat(stats.value(V2PlatformTestFakes.SCHOOL_A, "COURSE", courseId,
                RatingApplicationService.METRIC_RATING_COUNT)).isEqualTo(1500L);
    }

    @Test
    @DisplayName("直方图派生与逐行派生同口径：聚合下推不改变结果")
    void histogramDerivationMatchesRowDerivation() {
        RatingAggregate byRows = RatingAggregate.deriveFrom(List.of(
                seeded(new BigDecimal("5.0")), seeded(new BigDecimal("3.5")),
                seeded(new BigDecimal("3.5")), seeded(new BigDecimal("0.5"))));
        List<RatingAggregate.ScoreCount> histogram = List.of(
                new RatingAggregate.ScoreCount(new BigDecimal("0.5"), 1L),
                new RatingAggregate.ScoreCount(new BigDecimal("3.5"), 2L),
                new RatingAggregate.ScoreCount(new BigDecimal("5.0"), 1L));

        assertThat(RatingAggregate.deriveFromHistogram(histogram).sameValueAs(byRows)).isTrue();
    }

    @Test
    @DisplayName("最后一条评价被删后读模型清零，不残留陈旧均值")
    void deletingLastRatingClearsAggregate() {
        service.submitRating(student(authorOne), courseId, new BigDecimal("5.0"), "好评");
        PublicId ratingId = ratings.rows.get(0).rating().id();
        assertThat(stats.value(V2PlatformTestFakes.SCHOOL_A, "COURSE", courseId,
                RatingApplicationService.METRIC_RATING_COUNT)).isEqualTo(1L);

        service.deleteOwnRating(student(authorOne), ratingId);

        assertThat(stats.value(V2PlatformTestFakes.SCHOOL_A, "COURSE", courseId,
                RatingApplicationService.METRIC_RATING_COUNT)).as("删空后计数归零").isZero();
        assertThat(stats.value(V2PlatformTestFakes.SCHOOL_A, "COURSE", courseId,
                RatingApplicationService.METRIC_RATING_AVERAGE_BASIS)).as("删空后均值归零").isZero();
    }

    private void seedRating(BigDecimal score) {
        ratings.rows.add(new CourseRatingRepository.RatingRow(seeded(score), null));
    }

    private CourseRating seeded(BigDecimal score) {
        return CourseRating.publish(V2PlatformTestFakes.id(), V2PlatformTestFakes.SCHOOL_A, courseId,
                V2PlatformTestFakes.id(), score, null, T0);
    }

    // ------------------------------------------------------------------ 掩码

    @Test
    @DisplayName("匿名与认证策略共用同一端口：作者被替换为别名，被拒时正文降级为占位")
    void maskingUsesSameStrategyPort() {
        PublicId ratingId = submitAnonymousRating();

        access.withMode(SchoolAccessPolicyMode.OFF);
        var open = service.listRatingsOfCourse(viewer(authorTwo, VerificationStatus.UNVERIFIED, null),
                courseId, 20);
        assertThat(open.items()).hasSize(1);
        assertThat(open.items().get(0).authorId()).isEqualTo(anonymousAlias);
        assertThat(open.items().get(0).authorId()).isNotEqualTo(authorOne);
        assertThat(open.items().get(0).comment()).isEqualTo("匿名的真实感受");
        assertThat(open.items().get(0).masked()).isFalse();

        access.withMode(SchoolAccessPolicyMode.VERIFIED_ONLY);
        var masked = service.listRatingsOfCourse(viewer(authorTwo, VerificationStatus.UNVERIFIED, null),
                courseId, 20);
        assertThat(masked.items().get(0).masked()).isTrue();
        assertThat(masked.items().get(0).comment()).isEqualTo(AccessDecision.MASKED_EXCERPT);
        assertThat(masked.items().get(0).comment()).doesNotContain("真实感受");
        assertThat(masked.items().get(0).authorId()).isNull();
        assertThat(access.decideCalls()).as("判定只能来自策略端口").isPositive();
    }

    @Test
    @DisplayName("详情：认证闸门生效时按最精确的稳定错误码拒绝")
    void detailRequiresDecision() {
        PublicId ratingId = submitAnonymousRating();
        access.withMode(SchoolAccessPolicyMode.VERIFIED_ONLY);
        assertThatThrownBy(() -> service.ratingOf(viewer(authorTwo, VerificationStatus.UNVERIFIED, null), ratingId))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.STUDENT_VERIFICATION_REQUIRED);

        access.withMode(SchoolAccessPolicyMode.OFF);
        var readable = service.ratingOf(viewer(authorTwo, VerificationStatus.UNVERIFIED, null), ratingId);
        assertThat(readable.masked()).isFalse();
        assertThat(readable.authorId()).isEqualTo(anonymousAlias);
    }

    private PublicId submitAnonymousRating() {
        service.submitRating(student(authorOne),
                new RatingApplicationService.RatingDraft(courseId, new BigDecimal("5.0"), "匿名的真实感受",
                        true, anonymousAlias, VerificationStatus.VERIFIED, V2PlatformTestFakes.SCHOOL_A,
                        ContentVisibilitySnapshot.Visibility.PUBLIC));
        return ratings.rows.get(0).rating().id();
    }

    // ------------------------------------------------------------------ 举报 / 隐藏

    @Test
    @DisplayName("举报成立即隐藏评价并从聚合中消失；状态机单向")
    void reportUpholdHidesRatingAndDropsFromAggregate() {
        PublicId ratingId = submitAnonymousRating();
        service.submitRating(student(authorTwo), courseId, new BigDecimal("3.0"), "还行");
        service.recomputeAggregate(V2PlatformTestFakes.SCHOOL_A, courseId);
        assertThat(stats.value(V2PlatformTestFakes.SCHOOL_A, "COURSE", courseId,
                RatingApplicationService.METRIC_RATING_COUNT)).isEqualTo(2L);

        var report = service.reportRating(student(authorTwo), ratingId, "ABUSE", "含人身攻击");
        assertThat(report.state()).isEqualTo("OPEN");
        var handled = service.handleReport(admin, report.id(), true, "确含人身攻击，成立");

        assertThat(handled.state()).isEqualTo("UPHELD");
        assertThat(handled.handlerId()).isEqualTo(admin.actorId());
        assertThat(ratings.rows.get(0).rating().state()).isEqualTo(CourseRating.HIDDEN);
        assertThat(stats.value(V2PlatformTestFakes.SCHOOL_A, "COURSE", courseId,
                RatingApplicationService.METRIC_RATING_COUNT)).as("隐藏后聚合少一条").isEqualTo(1L);

        assertThatThrownBy(() -> service.handleReport(admin, report.id(), false, "重复处置"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONTENT_STATE_TRANSITION_DENIED);
    }

    @Test
    @DisplayName("同一举报人同一理由不重复开单；版主无权处置")
    void reportGuards() {
        PublicId ratingId = submitAnonymousRating();
        service.reportRating(student(authorTwo), ratingId, "ABUSE", "人身攻击内容");
        assertThatThrownBy(() -> service.reportRating(student(authorTwo), ratingId, "ABUSE", "又举报一次"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);

        ActiveTenant student = student(authorTwo);
        var report = reports.rows.values().iterator().next();
        assertThatThrownBy(() -> service.handleReport(student, report.id(), true, "学生不该能处置"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    @Test
    @DisplayName("删除是终态：不能恢复为隐藏或发布")
    void deletionIsTerminal() {
        PublicId ratingId = submitAnonymousRating();
        service.deleteOwnRating(student(authorOne), ratingId);
        CourseRating deleted = ratings.rows.get(0).rating();
        assertThat(deleted.state()).isEqualTo(CourseRating.DELETED);
        assertThatThrownBy(deleted::restored).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(deleted::hidden).isInstanceOf(IllegalStateException.class);
        assertThat(service.recomputeAggregate(V2PlatformTestFakes.SCHOOL_A, courseId).count()).isZero();
    }

    @Test
    @DisplayName("恢复只对 HIDDEN 生效：PUBLISHED / DELETED 一律 CONFLICT，而不是 500")
    void restoreOnlyFromHidden() {
        service.submitRating(student(authorOne), courseId, new BigDecimal("4.0"), "正文");
        PublicId ratingId = ratings.rows.get(0).rating().id();

        // 未隐藏的评价做"恢复"是纯请求错误，必须是 409 而不是让领域抛 IllegalStateException 冒成 500
        assertThatThrownBy(() -> service.restoreRating(ratingId, admin))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);

        service.hideRating(ratingId, admin, "先隐藏");
        assertThat(service.restoreRating(ratingId, admin).state()).isEqualTo(CourseRating.PUBLISHED);

        service.deleteOwnRating(student(authorOne), ratingId);
        assertThatThrownBy(() -> service.restoreRating(ratingId, admin))
                .as("已删除是终态，恢复必须拒绝")
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("只能删自己的评价")
    void cannotDeleteOthersRating() {
        PublicId ratingId = submitAnonymousRating();
        assertThatThrownBy(() -> service.deleteOwnRating(student(authorTwo), ratingId))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    // ------------------------------------------------------------------ 管理员改写（verdict=EDITED）

    @Test
    @DisplayName("管理员改写正文：PUBLISHED 可改，state 不变、version 递增，聚合不因正文波动")
    void adminEditsCommentOfPublishedRating() {
        service.submitRating(student(authorOne), courseId, new BigDecimal("4.0"), "旧正文（含手机号）");
        PublicId ratingId = ratings.rows.get(0).rating().id();
        long countBefore = stats.value(V2PlatformTestFakes.SCHOOL_A, "COURSE", courseId,
                RatingApplicationService.METRIC_RATING_COUNT);

        CourseRating edited = service.editCommentByAdmin(ratingId, admin, "正文含联系方式，按申诉改写",
                "改写后的正文");

        assertThat(edited.comment()).isEqualTo("改写后的正文");
        assertThat(edited.state()).as("改写不改状态：还是 PUBLISHED").isEqualTo(CourseRating.PUBLISHED);
        assertThat(edited.version()).isEqualTo(2L);
        assertThat(ratings.rows.get(0).rating().comment()).isEqualTo("改写后的正文");
        // 聚合只从评分派生：改写不动 score，读模型就没有可重算的东西
        assertThat(stats.value(V2PlatformTestFakes.SCHOOL_A, "COURSE", courseId,
                RatingApplicationService.METRIC_RATING_COUNT)).isEqualTo(countBefore);
    }

    @Test
    @DisplayName("越校改写被拒（TENANT_MISMATCH），原文不动")
    void crossSchoolEditIsDenied() {
        service.submitRating(student(authorOne), courseId, new BigDecimal("4.0"), "他校评价");
        PublicId ratingId = ratings.rows.get(0).rating().id();
        ActiveTenant otherSchoolAdmin = new ActiveTenant(V2PlatformTestFakes.id(), V2PlatformTestFakes.SCHOOL_B,
                V2PlatformTestFakes.SCHOOL_B, ActorRole.SCHOOL_ADMIN, 1L, java.util.Set.of());

        assertThatThrownBy(() -> service.editCommentByAdmin(ratingId, otherSchoolAdmin, "跨校改写", "新正文"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
        assertThat(ratings.rows.get(0).rating().comment()).isEqualTo("他校评价");
    }

    @Test
    @DisplayName("不存在的评价 → RESOURCE_NOT_FOUND")
    void editingMissingRatingIsNotFound() {
        assertThatThrownBy(() -> service.editCommentByAdmin(V2PlatformTestFakes.id(), admin, "改写", "新正文"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("隐藏态不可改写（CONFLICT：先恢复再改写）；已删除是终态同样拒绝")
    void editingHiddenOrDeletedRatingIsConflict() {
        service.submitRating(student(authorOne), courseId, new BigDecimal("4.0"), "待改写");
        PublicId ratingId = ratings.rows.get(0).rating().id();

        service.hideRating(ratingId, admin, "先隐藏");
        assertThatThrownBy(() -> service.editCommentByAdmin(ratingId, admin, "隐藏态改写", "新正文"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);

        service.restoreRating(ratingId, admin);
        service.deleteOwnRating(student(authorOne), ratingId);
        assertThatThrownBy(() -> service.editCommentByAdmin(ratingId, admin, "删除态改写", "新正文"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("newComment 缺失/空白 → VALIDATION_FAILED，写库零调用")
    void editingWithBlankCommentIsRejected() {
        service.submitRating(student(authorOne), courseId, new BigDecimal("4.0"), "原正文");
        PublicId ratingId = ratings.rows.get(0).rating().id();

        assertThatThrownBy(() -> service.editCommentByAdmin(ratingId, admin, "改写", "   "))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> service.editCommentByAdmin(ratingId, admin, "改写", null))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(ratings.rows.get(0).rating().comment()).isEqualTo("原正文");
    }

    // ------------------------------------------------------------------ 题库

    @Test
    @DisplayName("普通读接口拿不到答案：仓储不选列 + 视图兜底")
    void answersAbsentFromNormalReadPath() {
        var page = service.listQuestions(viewer(authorOne, VerificationStatus.UNVERIFIED, null),
                V2PlatformTestFakes.SCHOOL_A, courseId, "ESSAY", null, 20);

        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).hasAnswer()).isFalse();
        assertThat(questions.stemSelectsAnswer).isFalse();
    }

    @Test
    @DisplayName("答案只在授权后单条可读；未授权返回空")
    void answerRequiresAuthorization() {
        ViewerAccess asker = viewer(authorOne, VerificationStatus.UNVERIFIED, null);
        questionAccess.allowed = List.of();
        assertThat(service.questionWithAnswer(asker, questionId)).isEmpty();

        questionAccess.allowed = List.of(questionId);
        var withAnswer = service.questionWithAnswer(asker, questionId);
        assertThat(withAnswer).isPresent();
        assertThat(withAnswer.orElseThrow().answer()).contains("词法");
        assertThat(questions.answerSelectCount).isEqualTo(1);
    }

    @Test
    @DisplayName("练习批量：可答题带答案，其余仍为无答案视图")
    void practiceBatchMasksUnanswered() {
        PublicId second = V2PlatformTestFakes.id();
        questions.rows.put(second, new QuestionBankItem(second, V2PlatformTestFakes.SCHOOL_A, courseId,
                "第二题题干？", "第二题答案", "SINGLE", 2, authorOne, T0));
        questionAccess.allowed = List.of(second);

        var batch = service.questionsForPractice(viewer(authorOne, VerificationStatus.UNVERIFIED, null),
                V2PlatformTestFakes.SCHOOL_A, courseId, 20);

        assertThat(batch).hasSize(2);
        assertThat(batch).filteredOn(item -> item.id().equals(second)).allMatch(QuestionBankItem::hasAnswer);
        assertThat(batch).filteredOn(item -> item.id().equals(questionId)).noneMatch(QuestionBankItem::hasAnswer);
    }

    @Test
    @DisplayName("他校题库不可读")
    void questionsAreTenantScoped() {
        assertThatThrownBy(() -> service.listQuestions(
                new ViewerAccess(authorOne, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_B,
                        VerificationStatus.UNVERIFIED, null, V2PlatformTestFakes.POLICY_VERSION),
                V2PlatformTestFakes.SCHOOL_A, courseId, null, null, 20))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
    }

    @Test
    @DisplayName("他校课程的评价列表不可读：courseId 来自路径，必须落在本校")
    void ratingsOfCourseAreTenantScoped() {
        // 可见性策略回答的是"这条内容你能不能读"，回答不了"这门课是不是你们学校的"。
        // 缺了应用层的归属校验，跨校 courseId 会把别校评价原样列出来。
        assertThatThrownBy(() -> service.listRatingsOfCourse(
                new ViewerAccess(authorOne, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_B,
                        VerificationStatus.UNVERIFIED, null, V2PlatformTestFakes.POLICY_VERSION),
                courseId, 20))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
    }

    @Test
    @DisplayName("他校评价不可读：ratingOf 按评价自身的 tenantId 判，且排在可见性判定之前")
    void ratingOfIsTenantScoped() {
        CourseRating rating = seeded(new BigDecimal("5.0"));
        ratings.rows.add(new CourseRatingRepository.RatingRow(rating, null));
        ViewerAccess otherSchool = new ViewerAccess(authorOne, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_B,
                VerificationStatus.UNVERIFIED, null, V2PlatformTestFakes.POLICY_VERSION);
        assertThatThrownBy(() -> service.ratingOf(otherSchool, rating.id()))
                .as("跨校读取必须 TENANT_MISMATCH，不能退化成“可见性策略判不了就放行”")
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
    }

    @Test
    @DisplayName("aggregateOf 只派生不写回：GET 详情不能有副作用")
    void aggregateOfIsReadOnly() {
        seedRating(new BigDecimal("5.0"));
        long before = stats.value(V2PlatformTestFakes.SCHOOL_A, "COURSE", courseId,
                RatingApplicationService.METRIC_RATING_COUNT);

        RatingAggregate aggregate = service.aggregateOf(courseId);

        assertThat(aggregate.count()).isEqualTo(1L);
        assertThat(stats.value(V2PlatformTestFakes.SCHOOL_A, "COURSE", courseId,
                RatingApplicationService.METRIC_RATING_COUNT))
                .as("课程详情走只读派生，读模型不该被一次 GET 改写")
                .isEqualTo(before);
    }

    // ------------------------------------------------------------------ 替身

    private static final class FakeRatings implements CourseRatingRepository {

        final List<RatingRow> rows = new ArrayList<>();

        @Override
        public Optional<CourseRating> findById(PublicId id) {
            return rows.stream().map(RatingRow::rating).filter(row -> row.id().equals(id)).findFirst();
        }

        @Override
        public Optional<RatingRow> rowOf(PublicId id) {
            return rows.stream().filter(row -> row.rating().id().equals(id)).findFirst();
        }

        @Override
        public boolean insert(CourseRating rating, ContentVisibilitySnapshot visibility) {
            boolean duplicate = rows.stream().anyMatch(row -> row.rating().courseId().equals(rating.courseId())
                    && row.rating().accountId().equals(rating.accountId()));
            if (duplicate) {
                return false;
            }
            rows.add(new RatingRow(rating, visibility));
            return true;
        }

        @Override
        public boolean update(CourseRating rating, long expectedVersion) {
            for (int i = 0; i < rows.size(); i++) {
                if (rows.get(i).rating().id().equals(rating.id())) {
                    if (rows.get(i).rating().version() != expectedVersion) {
                        return false;
                    }
                    rows.set(i, new RatingRow(rating, rows.get(i).visibility()));
                    return true;
                }
            }
            return false;
        }

        @Override
        public Optional<CourseRating> byCourseAndAccount(PublicId courseId, PublicId accountId) {
            return rows.stream().map(RatingRow::rating)
                    .filter(row -> row.courseId().equals(courseId) && row.accountId().equals(accountId))
                    .findFirst();
        }

        @Override
        public List<RatingRow> listPublishedOfCourse(PublicId courseId, int limit) {
            return rows.stream().filter(row -> row.rating().courseId().equals(courseId)).limit(limit).toList();
        }

        /**
         * 与 jOOQ 实现同口径：只计 PUBLISHED、按 score 分组、score 升序。
         * 不设上限——真库侧靠 {@code GROUP BY score} 天然收敛到 ≤10 格。
         */
        @Override
        public List<RatingAggregate.ScoreCount> publishedScoreHistogram(PublicId courseId) {
            Map<BigDecimal, Long> counts = new java.util.TreeMap<>();
            for (RatingRow row : rows) {
                CourseRating rating = row.rating();
                if (rating.courseId().equals(courseId) && rating.countsTowardAggregate()) {
                    counts.merge(rating.score(), 1L, Long::sum);
                }
            }
            return counts.entrySet().stream()
                    .map(entry -> new RatingAggregate.ScoreCount(entry.getKey(), entry.getValue()))
                    .toList();
        }

        @Override
        public CursorPage<RatingRow> listOfCourse(PublicId courseId, String state, PublicId cursor, int limit) {
            return new CursorPage<>(listPublishedOfCourse(courseId, limit), null, false);
        }

        @Override
        public long countOfCourse(PublicId courseId, String state) {
            return rows.stream().filter(row -> row.rating().courseId().equals(courseId)
                    && row.rating().state().equals(state)).count();
        }
    }

    private static final class FakeQuestions implements QuestionBankRepository {

        final Map<PublicId, QuestionBankItem> rows = new LinkedHashMap<>();
        boolean stemSelectsAnswer;
        int answerSelectCount;

        @Override
        public boolean insert(QuestionBankItem item) {
            rows.put(item.id(), item);
            return true;
        }

        @Override
        public Optional<QuestionBankItem> findById(PublicId id) {
            // 普通读取路径：不选取答案列
            return Optional.ofNullable(rows.get(id)).map(QuestionBankItem::withoutAnswer);
        }

        @Override
        public CursorPage<QuestionBankItem> listStems(long tenantId, PublicId courseId, String kind,
                                                      PublicId cursor, int limit) {
            stemSelectsAnswer = false;
            List<QuestionBankItem> items = rows.values().stream()
                    .filter(item -> item.tenantId() == tenantId)
                    .filter(item -> courseId == null || courseId.equals(item.courseId()))
                    .map(QuestionBankItem::withoutAnswer)
                    .limit(limit)
                    .toList();
            return new CursorPage<>(items, null, false);
        }

        @Override
        public Optional<QuestionBankItem> findWithAnswer(PublicId id) {
            answerSelectCount++;
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public List<QuestionBankItem> stemBatch(long tenantId, PublicId courseId, int limit) {
            return rows.values().stream().filter(item -> item.tenantId() == tenantId)
                    .map(QuestionBankItem::withoutAnswer).limit(limit).toList();
        }
    }

    private static final class FakeQuestionAccess implements QuestionAccessGateway {

        List<PublicId> allowed = List.of();

        @Override
        public AccessDecision decideAnswer(ViewerAccess viewer, PublicId questionId) {
            return allowed.contains(questionId) ? AccessDecision.allow()
                    : AccessDecision.deny(ErrorCode.ACCESS_DENIED);
        }

        @Override
        public List<PublicId> answerReadableBy(ViewerAccess viewer, java.util.Collection<PublicId> questionIds) {
            return questionIds.stream().filter(allowed::contains).toList();
        }
    }

    /** 只提供评价服务需要的课程查询。 */
    private static final class FakeSchedule implements com.feige.v2.platform.port.ScheduleRepository {

        Course course;

        @Override
        public Optional<Course> courseById(PublicId id) {
            return course != null && course.id().equals(id) ? Optional.of(course) : Optional.empty();
        }

        @Override
        public Optional<Course> courseByCode(long tenantId, String code) {
            return Optional.ofNullable(course).filter(row -> row.code().equals(code));
        }

        @Override
        public com.feige.v2.kernel.pagination.CursorPage<Course> coursesOf(long tenantId, PublicId cursor,
                                                                          int limit) {
            List<Course> items = course != null && course.tenantId() == tenantId ? List.of(course) : List.of();
            return new com.feige.v2.kernel.pagination.CursorPage<>(items, null, false);
        }

        @Override
        public boolean insertCourse(Course course) {
            this.course = course;
            return true;
        }

        @Override
        public boolean updateCourse(Course course, long expectedVersion) {
            this.course = course;
            return true;
        }

        @Override
        public Optional<Teacher> teacherById(PublicId id) {
            return Optional.empty();
        }

        @Override
        public Optional<Teacher> teacherByNaturalKey(long tenantId, String displayName, String department) {
            return Optional.empty();
        }

        @Override
        public boolean insertTeacher(Teacher teacher) {
            return true;
        }

        @Override
        public Optional<CourseSession> sessionById(PublicId id) {
            return Optional.empty();
        }

        @Override
        public List<CourseSession> activeSessions(long tenantId, String termCode) {
            return List.of();
        }

        @Override
        public List<CourseSession> historicalSessions(long tenantId, String termCode, int limit) {
            return List.of();
        }

        @Override
        public ReplaceOutcome replaceTerm(long tenantId, String termCode, String batchKey,
                                          List<CourseSession> incoming, Instant at) {
            return ReplaceOutcome.of(batchKey, incoming.size(), 0);
        }

        @Override
        public boolean insertMaterial(CourseMaterial material) {
            return true;
        }

        @Override
        public List<CourseMaterial> materialsOf(PublicId courseId, int limit) {
            return List.of();
        }

        @Override
        public Optional<CourseMaterial> materialById(PublicId id) {
            return Optional.empty();
        }

        @Override
        public Optional<String> activeBatchKey(long tenantId, String termCode) {
            return Optional.empty();
        }
    }
}
