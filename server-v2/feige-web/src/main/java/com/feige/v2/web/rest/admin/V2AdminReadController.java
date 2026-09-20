package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.AdminQueryService;
import com.feige.v2.platform.port.AdminReadGateway;
import com.feige.v2.platform.port.AdminReadGateway.AdminRow;
import com.feige.v2.platform.port.OperationAuditGateway.AuditFilter;
import com.feige.v2.platform.port.OperationAuditGateway.OperationAuditEntry;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端读路径（契约 {@code GET /api/v2/admin/{contents,users,orders,boards,announcements,pages,
 * activities,courses,ratings,feedback,audit-logs,stats/overview}}）。
 *
 * <p>列表统一走 {@link AdminQueryService#listWithinTenant}：那是"管理端读取只能看到该看的东西"的唯一
 * 关口——校级管理员被 {@code TenantScoped.self} 强制收窄到本校，请求参数里写别的 schoolId 根本进不到
 * 查询条件。本 Controller 不重复租户判定，也不拼任何查询条件。
 *
 * <p>行视图来自通用读模型 {@link AdminRow}（subjectType + 脱敏字段表），字段以
 * {@code fields[name] = {value, masked}} 原样透出：掩码位不可逆，这正是 PII 门禁静态校验的前提。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminReadController {

    private final AdminQueryService adminQueries;
    private final AdminAuditService adminAudit;
    private final com.feige.v2.content.port.AuthorQueryPort authorQuery;

    public V2AdminReadController(AdminQueryService adminQueries, AdminAuditService adminAudit,
                                 com.feige.v2.content.port.AuthorQueryPort authorQuery) {
        this.adminQueries = adminQueries;
        this.adminAudit = adminAudit;
        this.authorQuery = authorQuery;
    }

    // ------------------------------------------------------------------ 队列列表

    @GetMapping("/contents")
    public AdminContentListView contents(@RequestParam(required = false) String cursor,
                                         @RequestParam(defaultValue = "20") int limit,
                                         @RequestParam(required = false) String state,
                                         @RequestParam(required = false) Boolean reviewOnly,
                                         HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        CursorPage<AdminRow> page = adminQueries.listWithinTenant(actor, "content", parseCursor(cursor), limit);
        return new AdminContentListView(page.items().stream().map(this::contentView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 契约 {@code AdminContentRecord}：submittedAt 是 V22 落列的送审时刻（历史行为 null，
     * non_null 序列化省略）；authorId 是作者账号 ID。
     */
    public record AdminContentListView(List<AdminContentView> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code AuthorSnapshotPublic} 的形状（authorId/handle/verification 必填）。 */
    public record AuthorSnapshotPublicView(String authorId, String handle, String verification) {
    }

    public record AdminContentView(String contentId, String tenantId, String kind, String state,
                                   Instant submittedAt, String title, AuthorSnapshotPublicView author,
                                   String boardId) {
    }

    private AdminContentView contentView(AdminRow row) {
        return new AdminContentView(row.recordId().value(), V2Wire.tenant(row.tenantId()),
                field(row, "kind"), row.state(), instant(row, "submittedAt"), field(row, "title"),
                authorSnapshot(field(row, "authorId")), field(row, "boardId"));
    }

    /** 作者快照：契约 AuthorSnapshotPublic 要求 handle/verification 必填，由身份侧事实供给。 */
    private AuthorSnapshotPublicView authorSnapshot(String accountId) {
        if (accountId == null) {
            return null;
        }
        return authorQuery.findAuthor(PublicId.parse(accountId))
                .map(snapshot -> new AuthorSnapshotPublicView(accountId, snapshot.handle(),
                        snapshot.verification().name()))
                .orElseGet(() -> new AuthorSnapshotPublicView(accountId, null, null));
    }

    @GetMapping("/users")
    public AdminUserListView users(@RequestParam(required = false) String cursor,
                                   @RequestParam(defaultValue = "20") int limit,
                                   @RequestParam(required = false) String verification,
                                   @RequestParam(required = false) String keyword,
                                   HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        CursorPage<AdminRow> page = adminQueries.listWithinTenant(actor, "user", parseCursor(cursor), limit);
        return new AdminUserListView(page.items().stream().map(this::userView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 契约 {@code AdminUserRecord}：role 来自本校有效成员关系（子查询取最早授予），
     * phone 是脱敏值（掩码位在导出门禁核对）。verification/contentCount/lastActiveAt 无事实源，省略。
     */
    public record AdminUserListView(List<AdminUserView> items, String nextCursor, boolean hasMore) {
    }

    public record AdminUserView(String userId, String tenantId, String nickname, String phone, String role,
                                String status, Instant registeredAt) {
    }

    private AdminUserView userView(AdminRow row) {
        return new AdminUserView(row.recordId().value(), V2Wire.tenant(row.tenantId()),
                field(row, "nickname"), field(row, "phone"), field(row, "role"), row.state(), row.createdAt());
    }

    @GetMapping("/orders")
    public AdminOrderListView orders(@RequestParam(required = false) String cursor,
                                     @RequestParam(defaultValue = "20") int limit,
                                     @RequestParam(required = false) String bizType,
                                     @RequestParam(required = false) String state,
                                     HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        CursorPage<AdminRow> page = adminQueries.listWithinTenant(actor, "order", parseCursor(cursor), limit);
        return new AdminOrderListView(page.items().stream().map(this::orderView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 契约 {@code AdminOrderRecord}：secondhand ⋃ errand 双表联合行（bizType 区分来源）；
     * buyer/seller/rider 随来源单边为空（non_null 序列化省略）。
     */
    public record AdminOrderListView(List<AdminOrderView> items, String nextCursor, boolean hasMore) {
    }

    public record AdminOrderView(String orderId, String bizType, String tenantId, String state, Long amountMinor,
                                 String currency, Instant createdAt, String buyerUserId, String sellerUserId,
                                 String riderUserId) {
    }

    private AdminOrderView orderView(AdminRow row) {
        return new AdminOrderView(row.recordId().value(), field(row, "bizType"), V2Wire.tenant(row.tenantId()),
                row.state(), longField(row, "amountMinor"), field(row, "currency"), row.createdAt(),
                field(row, "buyerUserId"), field(row, "sellerUserId"), field(row, "riderUserId"));
    }

    @GetMapping("/boards")
    public BoardListView boards(@RequestParam(required = false) String cursor,
                                @RequestParam(defaultValue = "20") int limit,
                                HttpServletRequest request) {
        return boardsView("board", cursor, limit, request);
    }

    @GetMapping("/announcements")
    public AnnouncementListView announcements(@RequestParam(required = false) String cursor,
                                              @RequestParam(defaultValue = "20") int limit,
                                              @RequestParam(required = false) String state,
                                              HttpServletRequest request) {
        return announcementsView("announcement", cursor, limit, request);
    }

    @GetMapping("/pages")
    public PageTemplateListView pages(@RequestParam(required = false) String cursor,
                                      @RequestParam(defaultValue = "20") int limit,
                                      @RequestParam(required = false) String state,
                                      HttpServletRequest request) {
        return pagesView("page", cursor, limit, request);
    }

    @GetMapping("/activities")
    public ActivityListView activities(@RequestParam(required = false) String cursor,
                                       @RequestParam(defaultValue = "20") int limit,
                                       @RequestParam(required = false) String state,
                                       HttpServletRequest request) {
        return activitiesView("activity", cursor, limit, request);
    }

    @GetMapping("/courses")
    public CourseListView courses(@RequestParam(required = false) String cursor,
                                  @RequestParam(defaultValue = "20") int limit,
                                  @RequestParam(required = false) String keyword,
                                  HttpServletRequest request) {
        return coursesView("course", cursor, limit, request);
    }

    @GetMapping("/ratings")
    public RatingListView ratings(@RequestParam(required = false) String cursor,
                                  @RequestParam(defaultValue = "20") int limit,
                                  @RequestParam(required = false) String state,
                                  HttpServletRequest request) {
        return ratingsView("rating", cursor, limit, request);
    }

    @GetMapping("/feedback")
    public FeedbackListView feedback(@RequestParam(required = false) String cursor,
                                     @RequestParam(defaultValue = "20") int limit,
                                     @RequestParam(required = false) String state,
                                     HttpServletRequest request) {
        return feedbacksView("feedback", cursor, limit, request);
    }

    private AdminRowListView list(String subjectType, String cursor, int limit, HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        CursorPage<AdminRow> page = adminQueries.listWithinTenant(actor, subjectType, parseCursor(cursor), limit);
        return new AdminRowListView(page.items().stream().map(V2AdminReadController::toView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 七条已类型化的路由共用：租户收窄与游标翻页仍走 AdminQueryService 唯一关口。 */
    private CursorPage<AdminRow> page(String subjectType, String cursor, int limit, HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        return adminQueries.listWithinTenant(actor, subjectType, parseCursor(cursor), limit);
    }

    public record AdminRowListView(List<AdminRowView> items, String nextCursor, boolean hasMore) {
    }

    public record AdminRowView(String recordId, String tenantId, String state, Instant createdAt,
                               Map<String, AdminFieldView> fields) {
    }

    public record AdminFieldView(String value, boolean masked) {
    }

    // -------------------------------------------------------------- 类型化行视图（Task 11 第一批）

    /** 契约 {@code Board}：state 由 active 位推导（表上无 state 列）。 */
    public record BoardView(String id, String tenantId, String name, String state, Integer sortIndex) {
    }

    public record BoardListView(List<BoardView> items, String nextCursor, boolean hasMore) {
    }

    private BoardListView boardsView(String subjectType, String cursor, int limit, HttpServletRequest request) {
        CursorPage<AdminRow> page = page(subjectType, cursor, limit, request);
        return new BoardListView(page.items().stream().map(this::boardView).toList(),
                page.nextCursor(), page.hasMore());
    }

    private BoardView boardView(AdminRow row) {
        return new BoardView(row.recordId().value(), V2Wire.tenant(row.tenantId()),
                field(row, "name"), row.state(), integer(row, "sortIndex"));
    }

    /** 契约 {@code Announcement}：publishedAt/offlineAt 由 publish_at/expire_at 转 UTC 时刻。 */
    public record AnnouncementListView(List<AnnouncementView> items, String nextCursor, boolean hasMore) {
    }

    public record AnnouncementView(String id, String tenantId, String title, String state, Instant publishedAt,
                                   Instant offlineAt) {
    }

    private AnnouncementListView announcementsView(String subjectType, String cursor, int limit,
                                                   HttpServletRequest request) {
        CursorPage<AdminRow> page = page(subjectType, cursor, limit, request);
        return new AnnouncementListView(page.items().stream().map(this::announcementView).toList(),
                page.nextCursor(), page.hasMore());
    }

    private AnnouncementView announcementView(AdminRow row) {
        return new AnnouncementView(row.recordId().value(), V2Wire.tenant(row.tenantId()),
                field(row, "title"), row.state(), instant(row, "publishedAt"), instant(row, "offlineAt"));
    }

    /** 契约 {@code PageTemplate}：key 即 slug（页面的稳定标识），version 是当前修订号。 */
    public record PageTemplateListView(List<PageTemplateView> items, String nextCursor, boolean hasMore) {
    }

    public record PageTemplateView(String id, String tenantId, String key, String name, Integer version,
                                   String state) {
    }

    private PageTemplateListView pagesView(String subjectType, String cursor, int limit,
                                           HttpServletRequest request) {
        CursorPage<AdminRow> page = page(subjectType, cursor, limit, request);
        return new PageTemplateListView(page.items().stream().map(this::pageView).toList(),
                page.nextCursor(), page.hasMore());
    }

    private PageTemplateView pageView(AdminRow row) {
        return new PageTemplateView(row.recordId().value(), V2Wire.tenant(row.tenantId()),
                field(row, "key"), field(row, "name"), integer(row, "version"), row.state());
    }

    /** 契约 {@code Activity}：startsAt/endsAt/capacity/ticketAmountMinor/currency 均为表上事实列。 */
    public record ActivityListView(List<ActivityView> items, String nextCursor, boolean hasMore) {
    }

    public record ActivityView(String id, String tenantId, String title, String state, Instant startsAt,
                               Instant endsAt, Integer capacity, Long ticketAmountMinor, String currency) {
    }

    private ActivityListView activitiesView(String subjectType, String cursor, int limit,
                                            HttpServletRequest request) {
        CursorPage<AdminRow> page = page(subjectType, cursor, limit, request);
        return new ActivityListView(page.items().stream().map(this::activityView).toList(),
                page.nextCursor(), page.hasMore());
    }

    private ActivityView activityView(AdminRow row) {
        return new ActivityView(row.recordId().value(), V2Wire.tenant(row.tenantId()), field(row, "title"),
                row.state(), instant(row, "startsAt"), instant(row, "endsAt"), integer(row, "capacity"),
                longField(row, "ticketAmountMinor"), field(row, "currency"));
    }

    /** 契约 {@code Course}：creditBps = credit × 10000（基点），无学分时不颁发。 */
    public record CourseListView(List<CourseView> items, String nextCursor, boolean hasMore) {
    }

    public record CourseView(String id, String tenantId, String code, String name, Integer creditBps) {
    }

    private CourseListView coursesView(String subjectType, String cursor, int limit, HttpServletRequest request) {
        CursorPage<AdminRow> page = page(subjectType, cursor, limit, request);
        return new CourseListView(page.items().stream().map(this::courseView).toList(),
                page.nextCursor(), page.hasMore());
    }

    private CourseView courseView(AdminRow row) {
        String credit = field(row, "credit");
        Integer creditBps = credit == null ? null
                : new java.math.BigDecimal(credit).movePointRight(4).intValueExact();
        return new CourseView(row.recordId().value(), V2Wire.tenant(row.tenantId()), field(row, "code"),
                field(row, "name"), creditBps);
    }

    /** 契约 {@code Rating}：targetType 恒为 COURSE（course_rating 表只承载课程评分）。 */
    public record RatingListView(List<RatingView> items, String nextCursor, boolean hasMore) {
    }

    public record RatingView(String id, String tenantId, String targetType, String targetId, Long scoreBps,
                             String state, Instant createdAt, String raterUserId) {
    }

    private RatingListView ratingsView(String subjectType, String cursor, int limit, HttpServletRequest request) {
        CursorPage<AdminRow> page = page(subjectType, cursor, limit, request);
        return new RatingListView(page.items().stream().map(this::ratingView).toList(),
                page.nextCursor(), page.hasMore());
    }

    private RatingView ratingView(AdminRow row) {
        String score = field(row, "score");
        Long scoreBps = score == null ? null
                : new java.math.BigDecimal(score).movePointRight(4).longValueExact();
        return new RatingView(row.recordId().value(), V2Wire.tenant(row.tenantId()), "COURSE",
                field(row, "targetId"), scoreBps, row.state(), row.createdAt(), field(row, "raterUserId"));
    }

    /** 契约 {@code Feedback}：content/reply 是密文列，管理列表不下发（详情走专用解密出口）。 */
    public record FeedbackListView(List<FeedbackView> items, String nextCursor, boolean hasMore) {
    }

    public record FeedbackView(String id, String tenantId, String category, String state, Instant createdAt,
                               String submitterUserId) {
    }

    private FeedbackListView feedbacksView(String subjectType, String cursor, int limit,
                                           HttpServletRequest request) {
        CursorPage<AdminRow> page = page(subjectType, cursor, limit, request);
        return new FeedbackListView(page.items().stream().map(this::feedbackView).toList(),
                page.nextCursor(), page.hasMore());
    }

    private FeedbackView feedbackView(AdminRow row) {
        return new FeedbackView(row.recordId().value(), V2Wire.tenant(row.tenantId()), field(row, "category"),
                row.state(), row.createdAt(), field(row, "submitterUserId"));
    }

    // ------------------------------------------------------------------ 字段表访问

    private static String field(AdminRow row, String name) {
        return row.fields().stream().filter(f -> f.name().equals(name)).findFirst()
                .map(com.feige.v2.platform.port.AdminReadGateway.AdminField::value).orElse(null);
    }

    private static Integer integer(AdminRow row, String name) {
        String value = field(row, name);
        return value == null ? null : Integer.valueOf(value);
    }

    private static Long longField(AdminRow row, String name) {
        String value = field(row, name);
        return value == null ? null : Long.valueOf(value);
    }

    /** 通用行的字段值是 UTC 挂钟的 LocalDateTime 字符串；契约时刻一律带 Z。 */
    private static Instant instant(AdminRow row, String name) {
        String value = field(row, name);
        return value == null ? null
                : java.time.LocalDateTime.parse(value).atZone(java.time.ZoneOffset.UTC).toInstant();
    }

    // ------------------------------------------------------------------ 审计日志

    @GetMapping("/audit-logs")
    public AuditLogListView auditLogs(@RequestParam(required = false) String cursor,
                                      @RequestParam(defaultValue = "20") int limit,
                                      @RequestParam(required = false) String actorId,
                                      @RequestParam(required = false) String action,
                                      @RequestParam(required = false) Instant from,
                                      @RequestParam(required = false) Instant to,
                                      HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        PublicId actorFilter = actorId == null || actorId.isBlank() ? actor.actorId() : parseActorId(actorId);
        CursorPage<OperationAuditEntry> page = adminAudit.listForActor(actor, actorFilter, parseCursor(cursor),
                limit, new AuditFilter(action, from, to));
        return new AuditLogListView(page.items().stream().map(V2AdminReadController::toView).toList(),
                page.nextCursor(), page.hasMore());
    }

    public record AuditLogListView(List<AuditLogView> items, String nextCursor, boolean hasMore) {
    }

    public record AuditLogView(String id, String actorId, String actorRole, String tenantId, String action,
                               String targetType, String targetId, String state, String reason, String ipMasked,
                               String traceId, Instant occurredAt) {
    }

    // ------------------------------------------------------------------ 统计总览

    /**
     * 统计总览：本校口径（{@code scope=CURRENT_TENANT}）。跨校明细必须显式走
     * {@code CrossTenantReadGateway} 的专用入口并落 CROSS_TENANT_READ 审计——
     * 本路由不接收任何学校集合参数，客户端无法借它跨校。
     */
    @GetMapping("/stats/overview")
    public StatsOverviewView statsOverview(@RequestParam(defaultValue = "30") int rangeDays,
                                           @RequestParam(defaultValue = "20") int topN,
                                           HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        Instant to = Instant.now();
        Instant from = to.minus(java.time.Duration.ofDays(rangeDays));
        Map<String, Long> metrics = new LinkedHashMap<>();
        for (AdminReadGateway.AdminStatRow row : adminQueries.statsWithinTenant(actor, "overview", from, to)) {
            metrics.merge(row.metric(), row.value(), Long::sum);
        }
        StatMetrics totals = new StatMetrics(metrics.get("publishedContentCount"), metrics.get("newContentCount"),
                metrics.get("activeUserCount"), metrics.get("newVerificationCount"), metrics.get("orderCount"),
                metrics.get("gmvAmountMinor"), metrics.get("refundAmountMinor"), "CNY");
        return new StatsOverviewView(to, V2Wire.tenant(actor.tenantId()), "CURRENT_TENANT", rangeDays, totals,
                List.of(new TenantStat(V2Wire.tenant(actor.tenantId()), null, totals)), false);
    }

    public record StatsOverviewView(Instant generatedAt, String tenantId, String scope, int rangeDays,
                                    StatMetrics totals, List<TenantStat> tenants, boolean truncated) {
    }

    public record StatMetrics(Long publishedContentCount, Long newContentCount, Long activeUserCount,
                              Long newVerificationCount, Long orderCount, Long gmvAmountMinor,
                              Long refundAmountMinor, String currency) {
    }

    public record TenantStat(String tenantId, String tenantName, StatMetrics metrics) {
    }

    // ------------------------------------------------------------------ 私有

    private static AdminRowView toView(AdminRow row) {
        Map<String, AdminFieldView> fields = new LinkedHashMap<>();
        for (AdminReadGateway.AdminField field : row.fields()) {
            fields.put(field.name(), new AdminFieldView(field.value(), field.masked()));
        }
        return new AdminRowView(row.recordId().value(), V2Wire.tenant(row.tenantId()), row.state(), row.createdAt(), fields);
    }

    private static AuditLogView toView(OperationAuditEntry entry) {
        // state 表达的是"这次管理动作已被受理并记录在案"：operation_audit 没有 state 列，而所有写入方
        // （AdminAuditService.record，以及 AdminQueryService/ModerationApplicationService/
        // OperationApplicationService 三个服务里各自直接 append 的用例）都是在动作成功之后才落行，
        // 所以这里恒为 APPLIED。动作的业务结局——结算命令幂等重放（NO_OP）、资金侧拒绝（REJECTED）——
        // 在 after_summary 里，回执侧另有 state。"动作根本没执行"（DENIED/FAILED）不落表：
        // 没有需要追责的事实；真要把那两种形态下发，先给表补列，不要拿 APPLIED 顶。
        return new AuditLogView(entry.id().value(), entry.actorId().value(),
                entry.actorRole() == null ? null : entry.actorRole().name(), V2Wire.tenant(entry.tenantId()), entry.action(),
                entry.targetType(), entry.targetId() == null ? null : entry.targetId().value(), "APPLIED", entry.reason(),
                entry.ipPrefix(), entry.traceId(), entry.occurredAt());
    }

    private static PublicId parseCursor(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return PublicId.parse(raw);
        } catch (IllegalArgumentException malformed) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("游标必须是合法的资源 ID");
        }
    }

    /**
     * 契约把 {@code actorId} 声明成 {@code UuidV7}：填错要回 400，不能回 500。
     * 裸 {@code PublicId.parse} 抛的是 {@code IllegalArgumentException}，落进兜底分支就成了
     * {@code INTERNAL_ERROR}——调用方（管理端审计页）当时只能自己在前端补一道形状守卫，
     * 那是替服务端圆场（§26 W7 登记过）。
     */
    private static PublicId parseActorId(String raw) {
        try {
            return PublicId.parse(raw);
        } catch (IllegalArgumentException malformed) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("操作者账号必须是合法的 UUIDv7");
        }
    }
}
