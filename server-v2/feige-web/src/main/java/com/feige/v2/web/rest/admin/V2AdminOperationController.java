package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.ActivityApplicationService;
import com.feige.v2.platform.operation.Activity;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.AdminExportJobWorker;
import com.feige.v2.platform.operation.AdminQueryService;
import com.feige.v2.platform.operation.Announcement;
import com.feige.v2.platform.operation.Board;
import com.feige.v2.platform.operation.BoardApplicationService;
import com.feige.v2.platform.operation.FeedbackTicket;
import com.feige.v2.platform.operation.OperationApplicationService;
import com.feige.v2.platform.operation.PageModel;
import com.feige.v2.platform.operation.PagePublisher;
import com.feige.v2.platform.port.AdminExportJobRepository.ExportJob;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端运营写路径（契约 {@code POST /api/v2/admin/{announcements,pages,feedback,exports,boards,activities}}）。
 *
 * <p>公告/反馈/导出/页面发布/下线/板块/活动全部委托 platform 的 application service——角色与租户
 * 判定在服务内（{@code requireAdmin} + {@code requireSameTenant}）；页面下线与板块/活动建单
 * 落 {@code operation_audit}（操作者/租户/目标/前后值摘要），凭证口径与订单强操作一致。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminOperationController {

    private final OperationApplicationService operations;
    private final PagePublisher pages;
    private final AdminQueryService adminQueries;
    private final BoardApplicationService boards;
    private final ActivityApplicationService activities;
    private final AdminAuditService adminAudit;
    private final AdminExportJobWorker exportJobs;

    public V2AdminOperationController(OperationApplicationService operations, PagePublisher pages,
                                      AdminQueryService adminQueries, BoardApplicationService boards,
                                      ActivityApplicationService activities, AdminAuditService adminAudit,
                                      AdminExportJobWorker exportJobs) {
        this.operations = operations;
        this.pages = pages;
        this.adminQueries = adminQueries;
        this.boards = boards;
        this.activities = activities;
        this.adminAudit = adminAudit;
        this.exportJobs = exportJobs;
    }

    // ------------------------------------------------------------------ 公告

    @PostMapping("/announcements")
    @ResponseStatus(HttpStatus.CREATED)
    public AnnouncementView publishAnnouncement(@RequestBody @Valid AnnouncementCreateRequest body,
                                                HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        Announcement draft = operations.createAnnouncement(admin, body.title(), body.body());
        Announcement result = body.publishImmediately() == null || body.publishImmediately()
                ? operations.publishAnnouncement(admin, draft.id(), null, body.offlineAt())
                : draft;
        return toView(result);
    }

    public record AnnouncementCreateRequest(@NotBlank @Size(max = 120) String title,
                                            @NotBlank String body,
                                            String audience,
                                            PublicId boardId,
                                            Boolean publishImmediately,
                                            Instant offlineAt) {
    }

    public record AnnouncementView(String id, String tenantId, String title, String body, String state,
                                   Instant publishedAt, Instant offlineAt, long version) {
    }

    // ------------------------------------------------------------------ 页面模板

    /**
     * 发布/回滚/下线页面版本。契约的 {@code targetVersion} 在 PUBLISH 语义下即"要发布的修订号"，
     * {@code expectedVersion} 是模板头的乐观锁版本；OFFLINE 只需要 expectedVersion——下线的是
     * 当前线上版本，不是某个指定修订。
     *
     * <p>下线是敏感动作：领域迁移成功后落一行 {@code operation_audit}（PAGE_OFFLINE，理由取
     * 请求体的 reason，缺省按契约可空补"页面下线"），回执里带上审计行 id 无法直发（本路由的
     * 回执是发布单事实），审计以 target=page_template/<id> 可查。
     */
    @PostMapping("/pages")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public PageReleaseView releasePage(@RequestBody @Valid PageReleaseRequest body,
                                       HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        if (body.action() == PageReleaseRequest.PageAction.OFFLINE) {
            if (body.expectedVersion() == null) {
                throw ErrorCode.VALIDATION_FAILED.of("页面下线必须携带模板乐观锁版本 expectedVersion");
            }
            PageModel.Release takenDown = pages.offline(admin, body.pageId(), body.expectedVersion());
            String reason = body.reason() == null || body.reason().isBlank() ? "页面下线" : body.reason();
            adminAudit.record(admin, AdminAuditService.SensitiveAction.PAGE_OFFLINE, "page_template",
                    body.pageId(), reason, null, PageModel.Template.PUBLISHED, PageModel.Template.ARCHIVED
                            + " release=" + takenDown.id().value() + " revision=" + takenDown.revision(),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return toView(takenDown);
        }
        if (body.targetVersion() == null) {
            throw ErrorCode.VALIDATION_FAILED.of(
                    body.action() + " 必须携带 targetVersion（PUBLISH=要发布的修订号，ROLLBACK=回退到的修订号）");
        }
        if (body.expectedVersion() == null) {
            throw ErrorCode.VALIDATION_FAILED.of("页面发布必须携带模板乐观锁版本 expectedVersion");
        }
        return switch (body.action()) {
            case PUBLISH -> toView(pages.publish(admin, body.pageId(), body.targetVersion(), body.expectedVersion()));
            case ROLLBACK -> toView(pages.rollback(admin, body.pageId(), body.targetVersion(), body.expectedVersion()));
            case OFFLINE -> throw new IllegalStateException("OFFLINE 已在上方分支处理");
        };
    }

    public record PageReleaseRequest(@NotNull PublicId pageId, PageAction action, Integer targetVersion,
                                     Long expectedVersion, @Size(max = 500) String reason) {

        public enum PageAction {
            PUBLISH, OFFLINE, ROLLBACK
        }
    }

    public record PageReleaseView(String id, String tenantId, String pageId, int revision, String state,
                                  String publishedBy, Instant publishedAt) {
    }

    // ------------------------------------------------------------------ 反馈

    /**
     * 反馈处置：受理（IN_PROGRESS）与结单（RESOLVED/REJECTED）走运营服务。
     * 契约的 {@code reply} 文本当前没有落点（FeedbackTicket 无回复列），不静默吞掉——
     * 暂以处理动作为准，回执的 reply 字段保持为空，待反馈回复用例落地后补。
     */
    @PostMapping("/feedback")
    public FeedbackView replyFeedback(@RequestBody @Valid FeedbackReplyRequest body,
                                      HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        FeedbackTicket ticket = switch (body.state() == null ? FeedbackState.IN_PROGRESS : body.state()) {
            case IN_PROGRESS -> operations.startHandlingFeedback(admin, body.feedbackId());
            case RESOLVED, REJECTED -> operations.closeFeedback(admin, body.feedbackId());
        };
        return toView(ticket);
    }

    public enum FeedbackState {
        IN_PROGRESS, RESOLVED, REJECTED
    }

    public record FeedbackReplyRequest(@NotNull PublicId feedbackId, @NotBlank @Size(max = 4000) String reply,
                                       FeedbackState state) {
    }

    public record FeedbackView(String id, String tenantId, String submitterUserId, String category, String state,
                               Instant createdAt, Instant repliedAt) {
    }

    // ------------------------------------------------------------------ 导出

    @PostMapping("/exports")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ExportJobView createExport(@RequestBody @Valid ExportCreateRequest body,
                                      HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.moneyOperator(request);
        // 先问"这个主体服务端读得到吗"，再挑请求体的毛病：能力不存在时回"你漏了列清单"是误导。
        String subjectType = body.resource().subjectType();
        if (body.columns() == null || body.columns().isEmpty()) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of(
                    "导出必须登记列清单：哪些列被脱敏（masked_columns）是 PII 门禁静态校验的前提");
        }
        ExportJob job = adminQueries.createExportJob(operator, subjectType, body.resource().name(),
                "resource=" + body.resource() + " format=" + body.format()
                        + " from=" + body.from() + " to=" + body.to() + " piiMode=" + body.piiModeOrDefault(),
                body.columns());
        // resource 回的是**契约取值**而不是服务端主体名：客户端提交的词表与读模型的内部词表
        // 不是同一套，把后者透出去等于让客户端去依赖一个契约里没有的字符串。
        return new ExportJobView(job.id().value(), body.resource().name(),
                AdminStateVocabulary.requireEmitted("ExportJob.state", mapState(job.state()), job.id()),
                job.rowCount(),
                null, job.downloadUrlExpiresAt(), null);
    }

    /**
     * 契约 {@code GET /api/v2/admin/exports/{jobId}}：取件即重签。
     *
     * <p>URL 从不落库（签名可由 key+过期时刻随时重推），因此取件是幂等 GET：任务 DONE 且地址
     * 未过期时返回带新签名的视图；未完成/已过期/不属于当前学校一律 404，租户错配 403
     * （判定在 {@code AdminExportJobWorker#download}）。resource 原样透出创建时登记的契约词表。
     */
    @GetMapping("/exports/{jobId}")
    public ExportJobView getExport(@PathVariable String jobId, HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.moneyOperator(request);
        AdminExportJobWorker.Download download = exportJobs.download(operator, PublicId.parse(jobId));
        return new ExportJobView(download.jobId().value(), download.resourceScope(),
                AdminStateVocabulary.requireEmitted("ExportJob.state", mapState(download.state()), download.jobId()),
                download.rowCount(), download.url(), download.expiresAt(), download.failureReason());
    }

    /**
     * 导出请求：{@code resource}/{@code format}/{@code piiMode} 按契约枚举收型。
     *
     * <p>此前 {@code resource} 是自由字符串并被**原样**当成 subjectType 传给读模型，于是契约的九个取值
     * 全部 400 "未登记主体"——一个完全合法的请求换来一句"你的请求不合法"。收型之后：词表由类型保证，
     * 映射只在这里发生一处，读不到的主体按能力未配置显式拒绝（见 {@link ExportResource}）。
     *
     * <p>{@code format} 与 {@code piiMode} 收型但**不改变行为**：今天没有任何一种格式会真的产出文件
     * （没有 worker、契约也没有取件路由），所以两者只作为事实记进任务的 filterSummary。
     * 刻意不给 XLSX 单独报错——那会让人以为 CSV 这条路是通的。
     */
    public record ExportCreateRequest(@NotNull ExportResource resource, @NotNull ExportFormat format,
                                      Instant from, Instant to,
                                      List<String> columns, ExportPiiMode piiMode) {

        /** 契约把 {@code piiMode} 的默认值写在 schema 里（MASKED）而不是要求客户端必填，所以在这里兑现。 */
        public ExportPiiMode piiModeOrDefault() {
            return piiMode == null ? ExportPiiMode.MASKED : piiMode;
        }
    }

    public enum ExportFormat {
        CSV, XLSX
    }

    public enum ExportPiiMode {
        MASKED, ENCRYPTED
    }

    /**
     * 契约 {@code ExportCreateRequest.resource} → 管理端读模型的 subjectType。
     *
     * <p>九个契约取值全部有读规格：前五个对应内容/用户/订单/评价/反馈的既有主体；
     * {@code PAYMENTS→payment}（payment_order）、{@code LEDGER→ledger}（money_ledger_entry）、
     * {@code VERIFICATIONS→verification}（student_verification，学号密文与 HMAC 以 masked 占位行
     * 登记）、{@code AUDIT_LOGS→audit_log}（operation_audit，前后值密文以 masked 占位行登记）——
     * 词表翻译只发生在这一处，任务落库后 worker 拿网关主体名直接重跑导出。
     */
    public enum ExportResource {
        CONTENTS("content"),
        USERS("user"),
        ORDERS("order"),
        RATINGS("rating"),
        FEEDBACK("feedback"),
        PAYMENTS("payment"),
        LEDGER("ledger"),
        VERIFICATIONS("verification"),
        AUDIT_LOGS("audit_log");

        private final String subjectType;

        ExportResource(String subjectType) {
            this.subjectType = subjectType;
        }

        public String subjectType() {
            return subjectType;
        }
    }

    public record ExportJobView(String jobId, String resource, String state, Long rowCount, String downloadUrl,
                                Instant expiresAt, String failureReason) {
    }

    // ------------------------------------------------------------------ 板块 / 活动

    /**
     * 新建板块（契约 {@code BoardCreateRequest} → {@code board} 行）：slug 即唯一键 code 的来源，
     * 重复 slug 409；description 在表上没有列，非空值由服务层响亮拒绝。建单落
     * {@code operation_audit}（BOARD_CREATE），服务层完成。
     */
    @PostMapping("/boards")
    @ResponseStatus(HttpStatus.CREATED)
    public BoardView createBoard(@RequestBody @Valid BoardCreateRequest body, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        Board board = boards.create(admin, new BoardApplicationService.CreateBoard(body.name(), body.slug(),
                body.description(), Boolean.TRUE.equals(body.requiresVerification()), body.sortIndex()));
        return toView(board);
    }

    public record BoardCreateRequest(@NotBlank @Size(max = 32) String name,
                                     @Size(max = 32) String slug,
                                     @Size(max = 200) String description,
                                     Boolean requiresVerification,
                                     @jakarta.validation.constraints.Min(0) @jakarta.validation.constraints.Max(10000)
                                     Integer sortIndex) {
    }

    public record BoardView(String id, String tenantId, String name, String slug, Boolean requiresVerification,
                            Integer sortIndex, String state) {
    }

    /**
     * 新建活动（契约 {@code ActivityCreateRequest} → {@code activity} 行）：起期在未来直接 OPEN
     * （报名型活动"建单即开报"），票价 0 即免费；location/coverMediaId 在表上没有列，非空值由
     * 服务层响亮拒绝。建单落 {@code operation_audit}（ACTIVITY_CREATE），服务层完成。
     */
    @PostMapping("/activities")
    @ResponseStatus(HttpStatus.CREATED)
    public ActivityView createActivity(@RequestBody @Valid ActivityCreateRequest body,
                                       HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        Activity activity = activities.create(admin, new ActivityApplicationService.CreateActivity(body.title(),
                body.description(), body.location(), body.capacity(), body.ticketAmountMinor(), body.currency(),
                body.startsAt(), body.endsAt(), null, body.coverMediaId()));
        return toView(activity);
    }

    public record ActivityCreateRequest(@NotBlank @Size(max = 120) String title,
                                        @Size(max = 20000) String description,
                                        @Size(max = 200) String location,
                                        Integer capacity,
                                        Long ticketAmountMinor,
                                        String currency,
                                        @NotNull Instant startsAt,
                                        @NotNull Instant endsAt,
                                        PublicId coverMediaId) {
    }

    public record ActivityView(String id, String tenantId, String title, String state, Integer capacity,
                               Long ticketAmountMinor, String currency, Instant startsAt, Instant endsAt,
                               long signedUpCount) {
    }

    // ------------------------------------------------------------------ 私有

    private static AnnouncementView toView(Announcement a) {
        return new AnnouncementView(a.id().value(), V2Wire.tenant(a.tenantId()), a.title(), a.body(),
                AdminStateVocabulary.requireEmitted("Announcement.state", a.state(), a.id()), a.publishAt(),
                a.expireAt(), a.version());
    }

    private static PageReleaseView toView(com.feige.v2.platform.operation.PageModel.Release release) {
        return new PageReleaseView(release.id().value(), V2Wire.tenant(release.tenantId()), release.templateId().value(),
                release.revision(),
                AdminStateVocabulary.requireEmitted("PageReleaseReceipt.state", release.state(), release.id()),
                release.publishedBy() == null ? null : release.publishedBy().value(), release.publishedAt());
    }

    private static FeedbackView toView(FeedbackTicket t) {
        return new FeedbackView(t.id().value(), V2Wire.tenant(t.tenantId()), t.accountId().value(),
                AdminStateVocabulary.emitOrOmit("Feedback.category", t.kind()),
                AdminStateVocabulary.requireEmitted("Feedback.state", t.state(), t.id()),
                t.createdAt(), t.closedAt());
    }

    private static String mapState(String state) {
        return switch (state == null ? "" : state) {
            case ExportJob.STATE_PENDING -> "QUEUED";
            case ExportJob.STATE_RUNNING -> "RUNNING";
            case ExportJob.STATE_DONE -> "SUCCEEDED";
            case ExportJob.STATE_FAILED -> "FAILED";
            case ExportJob.STATE_EXPIRED -> "EXPIRED";
            // 原来是 default -> state：库里多一个状态就直接把库里的词透到线上，
            // 页面拿到一个契约里没有的字符串（DONE 而不是 SUCCEEDED 那一类）。缺格必须是数据事故，不是静默放行。
            default -> throw ErrorCode.INTERNAL_ERROR.of("导出任务的 state 是契约说不出来的值 \"" + state
                    + "\"，回执无法下发");
        };
    }

    private static BoardView toView(Board board) {
        return new BoardView(board.id().value(), V2Wire.tenant(board.tenantId()), board.name(), board.code(),
                board.verifiedOnly(), board.sortOrder(),
                AdminStateVocabulary.requireEmitted("Board.state",
                        board.active() ? "ACTIVE" : "INACTIVE", board.id()));
    }

    private static ActivityView toView(Activity activity) {
        // 建单回执的 signedUpCount 恒 0：任务刚落库，报名事实表不可能有行——这不是"暂时为空的值"
        return new ActivityView(activity.id().value(), V2Wire.tenant(activity.tenantId()), activity.title(),
                AdminStateVocabulary.requireEmitted("Activity.state", activity.state(), activity.id()),
                activity.capacity(), activity.fee().minor(), activity.fee().currency(),
                activity.startsAt(), activity.endsAt(), 0L);
    }
}
