package com.feige.v2.platform.rating;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.ContentAccessGateway;
import com.feige.v2.platform.port.ContentReportRepository;
import com.feige.v2.platform.port.CourseRatingRepository;
import com.feige.v2.platform.port.QuestionAccessGateway;
import com.feige.v2.platform.port.QuestionBankRepository;
import com.feige.v2.platform.port.StatsCounterGateway;
import com.feige.v2.platform.port.ScheduleRepository;
import com.feige.v2.platform.schedule.Course;

/**
 * 评价应用服务：课程评价、评分聚合、举报/隐藏状态机、题库读取授权。
 *
 * <p>三条规则（附录B Task 11）：
 * <ol>
 *   <li><b>聚合不读改写</b>：{@link #recomputeAggregate} 从 SQL 侧直方图用
 *       {@link RatingAggregate#deriveFromHistogram} 派生绝对值，再通过
 *       {@link StatsCounterGateway#recompute} 覆盖读模型；没有"取当前值 + 增量"的代码路径，
 *       所以并发评价不丢更新；也不把全量评价行读进内存，热门课程不会撞扫描上限。</li>
 *   <li><b>匿名掩码走同一策略端口</b>：评价列表的可读性与作者掩码全部来自
 *       {@link ContentAccessGateway}，与详情页/搜索/AI 同一份判定。</li>
 *   <li><b>答案不出现在普通读接口</b>：{@link #listQuestions} 走仓储的不选答案列版本，
 *       再叠加 {@link QuestionBankItem#withoutAnswer()}；答案只能经
 *       {@link QuestionAccessGateway} 授权后由 {@link #questionWithAnswer} 单条取得。</li>
 * </ol>
 */
public final class RatingApplicationService {

    public static final String SUBJECT_TYPE_COURSE = "COURSE";
    public static final String METRIC_RATING_AVERAGE_BASIS = "rating_average_bps";
    public static final String METRIC_RATING_COUNT = "rating_count";
    public static final String METRIC_RATING_STARS_PREFIX = "rating_stars_";
    public static final String TARGET_TYPE_RATING = "COURSE_RATING";

    private final CourseRatingRepository ratings;
    private final QuestionBankRepository questions;
    private final ScheduleRepository schedule;
    private final StatsCounterGateway stats;
    private final ContentReportRepository reports;
    private final ContentAccessGateway access;
    private final QuestionAccessGateway questionAccess;
    private final TimeProvider time;

    public RatingApplicationService(CourseRatingRepository ratings,
                                    QuestionBankRepository questions,
                                    ScheduleRepository schedule,
                                    StatsCounterGateway stats,
                                    ContentReportRepository reports,
                                    ContentAccessGateway access,
                                    QuestionAccessGateway questionAccess,
                                    TimeProvider time) {
        this.ratings = Objects.requireNonNull(ratings, "ratings");
        this.questions = Objects.requireNonNull(questions, "questions");
        this.schedule = Objects.requireNonNull(schedule, "schedule");
        this.stats = Objects.requireNonNull(stats, "stats");
        this.reports = Objects.requireNonNull(reports, "reports");
        this.access = Objects.requireNonNull(access, "access");
        this.questionAccess = Objects.requireNonNull(questionAccess, "questionAccess");
        this.time = Objects.requireNonNull(time, "time");
    }

    // ------------------------------------------------------------------ 评价

    /** 提交评价（默认实名、校内可见）。 */
    public CourseRating submitRating(ActiveTenant tenant, PublicId courseId, java.math.BigDecimal score,
                                     String comment) {
        return submitRating(tenant, RatingDraft.named(courseId, score, comment,
                ContentVisibilitySnapshot.Visibility.SCHOOL_ONLY));
    }

    /**
     * 提交评价：一人一课一条事实，重复提交拒绝而不是覆盖。
     *
     * <p>匿名评价的别名 ID、作者认证状态与策略版本都在写入时固化进可见性快照
     * （对应 {@code content_comment} 的 {@code author_*} 列族），之后即使作者状态变化也不覆盖；
     * 展示阶段的掩码判定统一交回 {@link ContentAccessGateway}。
     */
    public CourseRating submitRating(ActiveTenant tenant, RatingDraft draft) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(draft, "draft");
        require(draft.courseId() != null, ErrorCode.VALIDATION_FAILED, "课程缺失");
        require(draft.score() != null, ErrorCode.VALIDATION_FAILED, "评分缺失");
        require(draft.comment() == null || draft.comment().length() <= 1000, ErrorCode.VALIDATION_FAILED,
                "评价正文不得超过 1000 字");
        if (draft.anonymous()) {
            require(draft.authorPseudonymId() != null, ErrorCode.VALIDATION_FAILED,
                    "匿名评价必须提供服务端签发的稳定别名 ID");
        }
        var course = schedule.courseById(draft.courseId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("课程不存在: " + draft.courseId()));
        tenant.requireSameTenant(course.tenantId());
        if (ratings.byCourseAndAccount(draft.courseId(), tenant.actorId()).isPresent()) {
            throw ErrorCode.CONFLICT.of("你已评价过该课程（uk_rating 唯一键）");
        }
        Instant now = time.now();
        CourseRating rating = CourseRating.publish(PublicId.random(), tenant.tenantId(), draft.courseId(),
                tenant.actorId(), draft.score(), draft.comment(), now);
        ContentVisibilitySnapshot snapshot = draft.snapshotFor(rating.id(), tenant.tenantId(), tenant.actorId(),
                access.currentPolicyVersion(tenant.tenantId()));
        if (!ratings.insert(rating, snapshot)) {
            throw ErrorCode.CONFLICT.of("评价写入冲突，请重试");
        }
        recomputeAggregate(tenant.tenantId(), draft.courseId());
        return rating;
    }

    /**
     * 评价列表：可读性与作者掩码由策略端口决定。
     *
     * <p>被拒的评价仍然出现在列表里但只有占位摘要（保持分页数量稳定），
     * 与搜索出口同一套处理方式。
     */
    public CursorPage<RatingView> listRatingsOfCourse(ViewerAccess viewer, PublicId courseId, int limit) {
        Objects.requireNonNull(viewer, "viewer");
        require(limit > 0 && limit <= 100, ErrorCode.VALIDATION_FAILED, "分页大小必须在 1~100");
        requireCourseInTenant(courseId, viewer.activeTenantId());
        List<CourseRatingRepository.RatingRow> rows = ratings.listPublishedOfCourse(courseId, limit);
        List<PublicId> ids = rows.stream().map(row -> row.rating().id()).toList();
        Map<PublicId, AccessDecision> decisions = access.decideBatch(viewer, ids);
        List<RatingView> views = new ArrayList<>(rows.size());
        for (CourseRatingRepository.RatingRow row : rows) {
            AccessDecision decision = decisions.get(row.rating().id());
            if (decision == null) {
                decision = access.decide(viewer, row.visibility());
            }
            views.add(toView(row, decision));
        }
        return new CursorPage<>(views, null, false);
    }

    /** 单条评价详情：与列表同一份快照、同一个策略端口。 */
    public RatingView ratingOf(ViewerAccess viewer, PublicId ratingId) {
        Objects.requireNonNull(viewer, "viewer");
        CourseRatingRepository.RatingRow row = ratings.rowOf(ratingId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("评价不存在: " + ratingId));
        // 跨校 id 一律 TENANT_MISMATCH：可见性策略判定的是"能不能读"，不能代替"属不属你学校"
        if (row.rating().tenantId() != viewer.activeTenantId()) {
            throw ErrorCode.TENANT_MISMATCH.of("评价不属于当前学校: " + ratingId);
        }
        // 快照缺失一律按不可读处理，绝不因"查不到判定依据"而放宽
        AccessDecision decision = row.visibility() == null
                ? AccessDecision.deny(ErrorCode.CONTENT_VISIBILITY_DENIED)
                : access.decide(viewer, row.visibility());
        if (!decision.allowed()) {
            throw decision.errorCodeOrDefault().of("评价不可读: " + ratingId);
        }
        return toView(row, decision);
    }

    /**
     * 课程归属校验：courseId 来自请求路径，必须落在本校。
     *
     * <p>缺这一条时，跨校课程 id 会把别校的评价原样列出来——可见性策略回答的是
     * "这条内容你能不能读"，回答不了"这门课是不是你们学校的"，两者不能互相替代。
     * 提交侧 {@link #submitRating} 早已有 {@code tenant.requireSameTenant}，这里是补读侧。
     */
    private void requireCourseInTenant(PublicId courseId, long tenantId) {
        Course course = schedule.courseById(courseId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("课程不存在: " + courseId));
        if (course.tenantId() != tenantId) {
            throw ErrorCode.TENANT_MISMATCH.of("课程不属于当前学校: " + courseId);
        }
    }

    /**
     * 重算课程评分聚合：事实 → 派生值 → 覆盖读模型。
     *
     * <p>事实来自 {@link CourseRatingRepository#publishedScoreHistogram}——在 SQL 侧
     * {@code GROUP BY score} 聚合后的计数（至多 10 行），而不是把全部评价行读进内存。
     * 这里不再有"扫描上限 + 读不全就抛 500"的分支：那会让一门课的第 1001 条评价
     * 必然失败（评价已写入、聚合算不出来），是最典型的"越热门越用不了"。
     *
     * <p>{@code tenantId} 由调用方给出而不是从事实行里反推：事实行可能为空
     * （最后一条评价被删除/隐藏），此时仍然要写零值把读模型清干净，而不是留着陈旧均值。
     *
     * @return 派生出的聚合值
     */
    public RatingAggregate recomputeAggregate(long tenantId, PublicId courseId) {
        List<RatingAggregate.ScoreCount> histogram = ratings.publishedScoreHistogram(courseId);
        RatingAggregate aggregate = RatingAggregate.deriveFromHistogram(histogram);
        if (tenantId <= 0L) {
            return aggregate;
        }
        stats.recompute(tenantId, SUBJECT_TYPE_COURSE, courseId, METRIC_RATING_AVERAGE_BASIS,
                aggregate.averageBasisPoints());
        stats.recompute(tenantId, SUBJECT_TYPE_COURSE, courseId, METRIC_RATING_COUNT, aggregate.count());
        for (int star = 1; star <= 5; star++) {
            stats.recompute(tenantId, SUBJECT_TYPE_COURSE, courseId, METRIC_RATING_STARS_PREFIX + star,
                    aggregate.distribution().get(star - 1));
        }
        return aggregate;
    }

    /** 读模型当前值（列表页展示用，不参与判定）。 */
    public long currentRatingCount(PublicId courseId, long tenantId) {
        return stats.value(tenantId, SUBJECT_TYPE_COURSE, courseId, METRIC_RATING_COUNT);
    }

    /**
     * 课程评分聚合（<b>只读派生，不写读模型</b>）：供课程详情展示。
     *
     * <p>这里刻意不走 {@link #recomputeAggregate}：那是"事实变更后覆盖读模型"的写路径，
     * GET 详情调用它会让一次读请求带副作用。直接从 SQL 侧直方图派生同一份口径
     * （{@link RatingAggregate#deriveFromHistogram}），代价与评价条数无关。
     */
    public RatingAggregate aggregateOf(PublicId courseId) {
        return RatingAggregate.deriveFromHistogram(ratings.publishedScoreHistogram(courseId));
    }

    // ------------------------------------------------------------------ 举报 / 隐藏

    /** 举报一条评价：同一举报人对同一目标同一理由不重复开单。 */
    public ContentReportRepository.Report reportRating(ActiveTenant tenant, PublicId ratingId, String reasonCode,
                                                       String detail) {
        Objects.requireNonNull(tenant, "tenant");
        CourseRating rating = require(ratingId);
        tenant.requireSameTenant(rating.tenantId());
        require(reasonCode != null && !reasonCode.isBlank(), ErrorCode.VALIDATION_FAILED, "举报理由编码缺失");
        ContentReportRepository.Report report = ContentReportRepository.Report.open(PublicId.random(),
                tenant.tenantId(), tenant.actorId(), TARGET_TYPE_RATING, ratingId, reasonCode,
                detail == null ? null : abbreviate(detail, 1024), time.now());
        if (!reports.insert(report)) {
            throw ErrorCode.CONFLICT.of("你已用该理由举报过这条评价");
        }
        return report;
    }

    /**
     * 处置举报：成立则隐藏评价，不成立则仅结单。
     *
     * <p>状态机单向：OPEN → UPHELD / REJECTED，已处置的举报不可改判（改判需新举报单）。
     */
    public ContentReportRepository.Report handleReport(ActiveTenant tenant, PublicId reportId, boolean uphold,
                                                       String reason) {
        Objects.requireNonNull(tenant, "tenant");
        require(tenant.isAdmin(), ErrorCode.ACCESS_DENIED, "处置举报需要管理角色");
        require(reason != null && reason.trim().length() >= 4, ErrorCode.VALIDATION_FAILED,
                "处置必须写明理由");
        ContentReportRepository.Report report = reports.findById(reportId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("举报单不存在: " + reportId));
        tenant.requireSameTenant(report.tenantId());
        if (!report.open()) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("举报已处置，当前 " + report.state());
        }
        if (!TARGET_TYPE_RATING.equals(report.targetType())) {
            throw ErrorCode.VALIDATION_FAILED.of("本入口只处置课程评价举报");
        }
        Instant now = time.now();
        ContentReportRepository.Report handled = new ContentReportRepository.Report(report.id(),
                report.tenantId(), report.reporterId(), report.targetType(), report.targetId(),
                report.reasonCode(), report.detail(), uphold ? "UPHELD" : "REJECTED", tenant.actorId(), now,
                report.createdAt(), report.version() + 1);
        if (!reports.update(handled, report.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("举报单并发变更，请重读");
        }
        if (uphold) {
            hideRating(report.targetId(), tenant, reason.trim());
        }
        return handled;
    }

    /** 隐藏/恢复评价（状态机：PUBLISHED ↔ HIDDEN，DELETED 为终态）。 */
    public CourseRating hideRating(PublicId ratingId, ActiveTenant tenant, String reason) {
        CourseRating current = require(ratingId);
        // 这两个入口收得到 ActiveTenant 却一直没用它：按 id 直读意味着 A 校管理员可以隐藏 B 校的
        // 评价并连带重算 B 校的课程聚合。同类的 handleReport 早就有这一行断言。
        tenant.requireSameTenant(current.tenantId());
        if (!current.countsTowardAggregate()) {
            return current;
        }
        CourseRating hidden = current.hidden();
        if (!ratings.update(hidden, current.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("评价并发变更: " + ratingId);
        }
        recomputeAggregate(current.tenantId(), current.courseId());
        return hidden;
    }

    /**
     * 恢复展示（状态机：HIDDEN → PUBLISHED）。
     *
     * <p>非 HIDDEN 一律以 {@code CONFLICT} 拒绝，与 {@link #editCommentByAdmin} 同一口径。
     * 这里必须显式判，不能把判定留给 {@link CourseRating#restored()}：那条路抛的是
     * {@code IllegalStateException}，交付层没有对应处理器，会把"对 PUBLISHED 评价做恢复"
     * 这个纯粹的请求错误翻成 500——既污染 5xx 止损阈值，也让可自纠的错误看起来像服务端故障。
     */
    public CourseRating restoreRating(PublicId ratingId, ActiveTenant tenant) {
        CourseRating current = require(ratingId);
        tenant.requireSameTenant(current.tenantId());
        if (!CourseRating.HIDDEN.equals(current.state())) {
            throw ErrorCode.CONFLICT.of("评价当前 " + current.state()
                    + "，只有 HIDDEN 可以恢复展示：已删除为终态，未隐藏无需恢复");
        }
        CourseRating restored = current.restored();
        if (!ratings.update(restored, current.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("评价并发变更: " + ratingId);
        }
        recomputeAggregate(current.tenantId(), current.courseId());
        return restored;
    }

    /**
     * 管理员改写评价正文（契约 verdict=EDITED）：权限档位与 {@link #hideRating} 一致
     * （{@code schoolAdministrator}），不存在/越校分别得到 RESOURCE_NOT_FOUND / TENANT_MISMATCH。
     *
     * <p>与 hide/restore 的两点差别是有意的：
     * <ol>
     *   <li><b>只对 PUBLISHED 改写</b>：隐藏态必须先恢复（改写一个公众看不见的评价没有意义），
     *       DELETED 是用户自删的终态；两处都以 CONFLICT 拒绝，而不是静默改成功；</li>
     *   <li><b>不触发聚合重算</b>：{@link RatingAggregate} 只从评分派生，正文不在聚合口径里，
     *       改写不改 score 就没有可重算的东西。</li>
     * </ol>
     *
     * <p>审计动作码 {@code RATING_EDIT} 由交付层在用例成功后登记（与内容/账号动作同一顺序：
     * 领域动作成功 → 写审计行），原文不进审计——改写依据是 PII，只记"已改写"这一事实。
     *
     * @return 改写后的评价事实（state 不变、version + 1）
     */
    public CourseRating editCommentByAdmin(PublicId ratingId, ActiveTenant tenant, String reason,
                                           String newComment) {
        Objects.requireNonNull(tenant, "tenant");
        require(reason != null && !reason.isBlank(), ErrorCode.VALIDATION_FAILED, "改写必须写明理由");
        if (newComment == null || newComment.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("改写后的正文不能为空");
        }
        String validatedComment = newComment;
        if (validatedComment.length() > 1000) {
            throw ErrorCode.VALIDATION_FAILED.of("评价正文不得超过 1000 字");
        }
        CourseRating current = require(ratingId);
        tenant.requireSameTenant(current.tenantId());
        if (!current.countsTowardAggregate()) {
            throw ErrorCode.CONFLICT.of("评价当前 " + current.state()
                    + "，不可改写：隐藏的评价请先恢复，已删除为终态");
        }
        CourseRating edited = current.withEditedComment(validatedComment);
        if (!ratings.update(edited, current.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("评价并发变更: " + ratingId);
        }
        return edited;
    }

    public CourseRating deleteOwnRating(ActiveTenant tenant, PublicId ratingId) {
        CourseRating current = require(ratingId);
        if (!current.accountId().equals(tenant.actorId())) {
            throw ErrorCode.ACCESS_DENIED.of("只能删除自己的评价");
        }
        CourseRating deleted = current.deleted();
        if (!ratings.update(deleted, current.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("评价并发变更: " + ratingId);
        }
        recomputeAggregate(current.tenantId(), current.courseId());
        return deleted;
    }

    // ------------------------------------------------------------------ 题库

    /** 普通读接口：仓储不选答案列，视图再兜一层，双保险。 */
    public CursorPage<QuestionBankItem> listQuestions(ViewerAccess viewer, long schoolId, PublicId courseId,
                                                      String kind, PublicId cursor, int limit) {
        Objects.requireNonNull(viewer, "viewer");
        require(limit > 0 && limit <= 100, ErrorCode.VALIDATION_FAILED, "分页大小必须在 1~100");
        requireCourseAccess(viewer, schoolId);
        CursorPage<QuestionBankItem> page = questions.listStems(schoolId, courseId, kind, cursor, limit);
        return new CursorPage<>(page.items().stream().map(QuestionBankItem::withoutAnswer).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 答案读取：必须逐题经 {@link QuestionAccessGateway} 授权。 */
    public Optional<QuestionBankItem> questionWithAnswer(ViewerAccess viewer, PublicId questionId) {
        // 先按 id 确认题目存在（不存在要 404 而不是空集），答案只在授权通过后单独取。
        questions.findById(questionId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("题目不存在: " + questionId));
        AccessDecision decision = questionAccess.decideAnswer(viewer, questionId);
        if (!decision.allowed()) {
            return Optional.empty();
        }
        return questions.findWithAnswer(questionId);
    }

    /** 批量取可答题目：不可答的一律不带答案。 */
    public List<QuestionBankItem> questionsForPractice(ViewerAccess viewer, long schoolId, PublicId courseId,
                                                       int limit) {
        requireCourseAccess(viewer, schoolId);
        List<QuestionBankItem> stems = questions.stemBatch(schoolId, courseId, limit);
        List<PublicId> ids = stems.stream().map(QuestionBankItem::id).toList();
        List<PublicId> answerable = questionAccess.answerReadableBy(viewer, ids);
        List<QuestionBankItem> result = new ArrayList<>(stems.size());
        for (QuestionBankItem stem : stems) {
            if (answerable.contains(stem.id())) {
                questions.findWithAnswer(stem.id()).ifPresent(result::add);
            } else {
                result.add(stem.withoutAnswer());
            }
        }
        return List.copyOf(result);
    }

    // ------------------------------------------------------------------ 内部

    private RatingView toView(CourseRatingRepository.RatingRow row, AccessDecision decision) {
        CourseRating rating = row.rating();
        if (decision == null || !decision.allowed()) {
            String excerpt = decision == null || decision.excerpt() == null
                    ? AccessDecision.MASKED_EXCERPT : decision.excerpt();
            return new RatingView(rating.id(), rating.courseId(), null, rating.score(), excerpt, true,
                    rating.createdAt());
        }
        // maskAuthor 只替换作者标识，正文仍可展示；被拒时正文才降级为占位
        PublicId exposed = decision.maskAuthor()
                ? Optional.ofNullable(row.visibility()).map(ContentVisibilitySnapshot::exposedAuthorId)
                        .orElse(rating.accountId())
                : rating.accountId();
        return new RatingView(rating.id(), rating.courseId(), exposed, rating.score(), rating.comment(), false,
                rating.createdAt());
    }

    private CourseRating require(PublicId ratingId) {
        return ratings.findById(ratingId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("评价不存在: " + ratingId));
    }

    /** 题目读取的学校范围：只允许本校（或平台角色的显式范围），判定来自策略端口的结论字段。 */
    private void requireCourseAccess(ViewerAccess viewer, long schoolId) {
        PolicyFilterSupport.requireSameOrPlatform(viewer, schoolId);
    }

    private static String abbreviate(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static void require(boolean condition, ErrorCode code, String detail) {
        if (!condition) {
            throw code.of(detail);
        }
    }

    /**
     * 评价视图。
     *
     * @param masked true 表示正文已被策略替换为占位（评价仍存在，只是不可读）
     */
    public record RatingView(
            PublicId ratingId,
            PublicId courseId,
            PublicId authorId,
            java.math.BigDecimal score,
            String comment,
            boolean masked,
            Instant createdAt) {
    }

    /**
     * 评价草稿：作者认证状态与别名由调用方（服务端从 identity 取得）传入，本模块不参与判定。
     *
     * @param authorPseudonymId 匿名时对外展示的稳定别名，绝不携带真实 userId
     */
    public record RatingDraft(
            PublicId courseId,
            java.math.BigDecimal score,
            String comment,
            boolean anonymous,
            PublicId authorPseudonymId,
            VerificationStatus authorVerification,
            Long authorVerificationSchoolId,
            ContentVisibilitySnapshot.Visibility visibility) {

        public static RatingDraft named(PublicId courseId, java.math.BigDecimal score, String comment,
                                        ContentVisibilitySnapshot.Visibility visibility) {
            return new RatingDraft(courseId, score, comment, false, null, VerificationStatus.UNVERIFIED, null,
                    visibility);
        }

        public ContentVisibilitySnapshot snapshotFor(PublicId ratingId, long tenantId, PublicId authorId,
                                                     long policyVersion) {
            return new ContentVisibilitySnapshot(ratingId, tenantId, authorId, authorVerification,
                    authorVerificationSchoolId, anonymous,
                    anonymous ? authorPseudonymId : authorId,
                    visibility == null ? ContentVisibilitySnapshot.Visibility.SCHOOL_ONLY : visibility,
                    policyVersion);
        }
    }

    /** 学校范围判定的小工具：只使用 contracts 已给出的结论字段。 */
    private static final class PolicyFilterSupport {

        private PolicyFilterSupport() {
        }

        static void requireSameOrPlatform(ViewerAccess viewer, long schoolId) {
            if (viewer.activeTenantId() == schoolId) {
                return;
            }
            throw ErrorCode.TENANT_MISMATCH.of("题库只允许在本校范围内读取，请求学校 " + schoolId
                    + "，当前租户 " + viewer.activeTenantId());
        }
    }
}
