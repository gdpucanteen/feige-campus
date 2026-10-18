package com.feige.v2.web.rest.campus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.rating.RatingAggregate;
import com.feige.v2.platform.rating.RatingApplicationService;
import com.feige.v2.platform.schedule.Course;
import com.feige.v2.platform.schedule.ScheduleApplicationService;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 课程与课程评价的用户侧交付面（契约 {@code GET /api/v2/courses}、
 * {@code GET /api/v2/courses/{courseId}}、{@code GET|POST /api/v2/courses/{courseId}/ratings}、
 * {@code DELETE /api/v2/ratings/{ratingId}}）。
 *
 * <p><b>为什么评价入口必须连课程列表一起给</b>：课程只由教务导入产生，用户端此前没有任何课程出口，
 * 学生拿不到 courseId。只补"提交评价"端点，等于交付一个调用方取不到参数的空壳——
 * 那是假闭环。所以这一侧同时是课程域的<b>第一个用户端读出口</b>。
 *
 * <p>纪律与其他用户端控制器一致：
 * <ul>
 *   <li>租户一律取服务端签发的 {@link V2Requests#tenant}；任何路由都不接收 schoolId/作者 id，
 *       "看哪个学校""以谁的身份写"都不是请求方可表达的事；</li>
 *   <li>跨校 courseId 由应用服务判 {@code TENANT_MISMATCH}（403），不存在 404，
 *       不泄露"这条数据存在但不属于你"；</li>
 *   <li>评分用 {@code scoreX10} 整数传输（5 = 0.5 星，50 = 5.0 星），
 *       与项目"禁止浮点传输"的口径一致，进入领域前才还原为 {@link BigDecimal}；</li>
 *   <li>聚合只读派生（{@link RatingApplicationService#aggregateOf}），
 *       GET 不带副作用——重算只发生在评价写入/删除之后。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v2")
public class V2CourseController {

    private static final int MIN_SCORE_X10 = 5;
    private static final int MAX_SCORE_X10 = 50;

    private final ScheduleApplicationService schedule;
    private final RatingApplicationService ratings;
    private final StudentVerificationApplicationService profiles;

    public V2CourseController(ScheduleApplicationService schedule,
                              RatingApplicationService ratings,
                              StudentVerificationApplicationService profiles) {
        this.schedule = Objects.requireNonNull(schedule, "schedule");
        this.ratings = Objects.requireNonNull(ratings, "ratings");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
    }

    // ------------------------------------------------------------------ 课程

    /**
     * 本校课程列表（契约 {@code GET /api/v2/courses}）。
     *
     * <p>租户只信令牌；课程行没有"批次/历史"概念（历史只存在于排课），所以不带 termCode，
     * 列的就是当前全部课程事实。学生端靠它取 courseId。
     */
    @GetMapping("/courses")
    public CourseListResponse courses(@RequestParam(required = false) String cursor,
                                      @RequestParam(defaultValue = "20") int limit,
                                      HttpServletRequest request) {
        ActiveTenantHolder holder = actor(request);
        CursorPage<Course> page = schedule.coursesOf(holder.tenant(), parseCursor(cursor), limit);
        return new CourseListResponse(page.items().stream().map(V2CourseController::courseView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 课程详情（契约 {@code GET /api/v2/courses/{courseId}}）：课程字段 + 评分聚合。 */
    @GetMapping("/courses/{courseId}")
    public CourseDetailResponse course(@PathVariable String courseId, HttpServletRequest request) {
        ActiveTenantHolder holder = actor(request);
        Course course = schedule.courseOf(holder.tenant(), requireCourseId(courseId));
        CourseView view = courseView(course);
        return new CourseDetailResponse(view.id(), view.tenantId(), view.code(), view.name(), view.teacherId(),
                view.creditBps(), aggregateView(ratings.aggregateOf(course.id())));
    }

    // ------------------------------------------------------------------ 课程评价

    /**
     * 课程评价列表（契约 {@code GET /api/v2/courses/{courseId}/ratings}）。
     *
     * <p>被策略判定不可读的评价<b>仍然占位</b>（{@code masked=true}、正文替换为占位），
     * 分页数量因此稳定——与内容/搜索出口同一套处理。
     */
    @GetMapping("/courses/{courseId}/ratings")
    public CourseRatingListResponse courseRatings(@PathVariable String courseId,
                                                  @RequestParam(defaultValue = "20") int limit,
                                                  HttpServletRequest request) {
        ActiveTenantHolder holder = actor(request);
        PublicId parsed = requireCourseId(courseId);
        CursorPage<RatingApplicationService.RatingView> page =
                ratings.listRatingsOfCourse(holder.viewer(), parsed, limit);
        return new CourseRatingListResponse(page.items().stream().map(V2CourseController::ratingView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 提交课程评价（契约 {@code POST /api/v2/courses/{courseId}/ratings}）。
     *
     * <p>一人一课一条事实：重复提交 409，不做"覆盖式改分"——改分走先删再提交，
     * 让每次提交都留下独立事实。提交成功后重算该课程聚合。
     */
    @PostMapping("/courses/{courseId}/ratings")
    @ResponseStatus(HttpStatus.CREATED)
    public CourseRatingView submitCourseRating(@PathVariable String courseId,
                                               @RequestBody CourseRatingSubmissionRequest body,
                                               HttpServletRequest request) {
        ActiveTenantHolder holder = actor(request);
        if (body == null || body.scoreX10() == null) {
            throw ErrorCode.VALIDATION_FAILED.of("评分缺失");
        }
        if (body.scoreX10() < MIN_SCORE_X10 || body.scoreX10() > MAX_SCORE_X10) {
            throw ErrorCode.VALIDATION_FAILED.of("评分必须在 0.5~5.0 之间（scoreX10 取值 5~50）");
        }
        if (body.comment() != null && body.comment().length() > 1000) {
            throw ErrorCode.VALIDATION_FAILED.of("评价正文不得超过 1000 字");
        }
        BigDecimal score = new BigDecimal(body.scoreX10()).movePointLeft(1);
        var rating = ratings.submitRating(holder.tenant(), requireCourseId(courseId), score, body.comment());
        return ratingView(new RatingApplicationService.RatingView(rating.id(), rating.courseId(),
                rating.accountId(), rating.score(), rating.comment(), false, rating.createdAt()));
    }

    /**
     * 删除自己的课程评价（契约 {@code DELETE /api/v2/ratings/{ratingId}}）。
     *
     * <p>作者归属在服务层按签名态判定（{@code deleteOwnRating}），不是本人一律 403；
     * 不存在 404，不泄露"这条评价存在但不属于你"。删除后重算该课程聚合。
     */
    @DeleteMapping("/ratings/{ratingId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteOwnRating(@PathVariable String ratingId, HttpServletRequest request) {
        ActiveTenantHolder holder = actor(request);
        if (!PublicId.isValid(ratingId)) {
            throw ErrorCode.VALIDATION_FAILED.of("ratingId 不是合法的 UUIDv7 标识");
        }
        ratings.deleteOwnRating(holder.tenant(), PublicId.parse(ratingId));
    }

    // ------------------------------------------------------------------ 契约视图

    /** 契约 {@code Course}。学分走 creditBps 整数制（×100），无值缺席。 */
    public record CourseView(String id, String tenantId, String code, String name, String teacherId,
                             Integer creditBps) {
    }

    public record CourseListResponse(List<CourseView> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code CourseRatingAggregate}。{@code average} 两位小数字符串，无评价时缺席。 */
    public record CourseRatingAggregateView(long count, String average, List<Long> distribution) {
    }

    /**
     * 契约 {@code CourseDetail}：<b>扁平</b>，不套一层 {@code course}。
     *
     * <p>嵌套会让客户端读 {@code detail.course.id}，而契约说的是 {@code detail.id}——
     * 契约生成类型与服务端 DTO 各说各话，MockMvc 测不到（它直接构造 DTO），
     * 只能靠契约门禁的响应体字段对账拦住。
     */
    public record CourseDetailResponse(String id, String tenantId, String code, String name, String teacherId,
                                       Integer creditBps, CourseRatingAggregateView rating) {
    }

    /** 契约 {@code CourseRatingSubmission}。{@code scoreX10}：5 = 0.5 星，50 = 5.0 星。 */
    public record CourseRatingSubmissionRequest(Integer scoreX10, String comment) {
    }

    /** 契约 {@code CourseRatingItem}。{@code masked} 为真时正文已被可见性策略替换为占位。 */
    public record CourseRatingView(String id, String courseId, String authorId, int scoreX10, String comment,
                                   boolean masked, Instant createdAt) {
    }

    public record CourseRatingListResponse(List<CourseRatingView> items, String nextCursor, boolean hasMore) {
    }

    // ------------------------------------------------------------------ 私有

    /** 请求态：租户身份 + 读路径的读者快照（评价可见性判定要用）。 */
    private record ActiveTenantHolder(ActiveTenant tenant, ViewerAccess viewer) {
    }

    private ActiveTenantHolder actor(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        return new ActiveTenantHolder(actor, new ViewerAccess(actor.actorId(), actor.role(), actor.tenantId(),
                snapshot.status(), snapshot.verificationSchoolId(), snapshot.policyVersion(), actor.viewScope()));
    }

    /** 路径上的 courseId：拼错 400（VALIDATION_FAILED），不静默当"不存在"处理。 */
    private static PublicId requireCourseId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("courseId 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    /** 游标是资源 ID：拼错的游标 400，不静默当作首页。 */
    private static PublicId parseCursor(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的游标");
        }
        return PublicId.parse(raw);
    }

    private static CourseView courseView(Course course) {
        Integer creditBps = course.credit() == null ? null : course.credit().movePointRight(2).intValueExact();
        return new CourseView(course.id().value(), V2Wire.tenant(course.tenantId()), course.code(),
                course.name(), course.teacherId() == null ? null : course.teacherId().value(), creditBps);
    }

    private static CourseRatingAggregateView aggregateView(RatingAggregate aggregate) {
        return new CourseRatingAggregateView(aggregate.count(),
                aggregate.count() == 0L ? null : aggregate.average().toPlainString(),
                aggregate.distribution());
    }

    private static CourseRatingView ratingView(RatingApplicationService.RatingView view) {
        return new CourseRatingView(view.ratingId().value(), view.courseId().value(),
                view.authorId() == null ? null : view.authorId().value(),
                view.score().movePointRight(1).intValueExact(), view.comment(), view.masked(),
                view.createdAt());
    }
}
