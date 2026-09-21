package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdminQueryService;
import com.feige.v2.platform.operation.Announcement;
import com.feige.v2.platform.operation.FeedbackTicket;
import com.feige.v2.platform.operation.OperationApplicationService;
import com.feige.v2.platform.operation.PagePublisher;
import com.feige.v2.platform.port.AdminExportJobRepository.ExportJob;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端运营写路径（契约 {@code POST /api/v2/admin/{announcements,pages,feedback,exports,boards,activities}}）。
 *
 * <p>公告/反馈/导出/页面发布全部委托 platform 的 application service——角色与租户判定在服务内
 * （{@code requireAdmin} + {@code requireSameTenant}）。板块与活动目前没有任何上下文提供
 * 用例入口，这里按"能力未配置"显式拒绝（503），不伪造成功回执。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminOperationController {

    private final OperationApplicationService operations;
    private final PagePublisher pages;
    private final AdminQueryService adminQueries;

    public V2AdminOperationController(OperationApplicationService operations, PagePublisher pages,
                                      AdminQueryService adminQueries) {
        this.operations = operations;
        this.pages = pages;
        this.adminQueries = adminQueries;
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
     * 发布/回滚页面版本。契约的 {@code targetVersion} 在 PUBLISH 语义下即"要发布的修订号"，
     * {@code expectedVersion} 是模板头的乐观锁版本；OFFLINE 尚无用例入口，按能力未配置拒绝。
     */
    @PostMapping("/pages")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public PageReleaseView releasePage(@RequestBody @Valid PageReleaseRequest body,
                                       HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        if (body.targetVersion() == null) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of(
                    body.action() + " 必须携带 targetVersion（PUBLISH=要发布的修订号，ROLLBACK=回退到的修订号）");
        }
        if (body.expectedVersion() == null) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("页面发布必须携带模板乐观锁版本 expectedVersion");
        }
        return switch (body.action()) {
            case PUBLISH -> toView(pages.publish(admin, body.pageId(), body.targetVersion(), body.expectedVersion()));
            case ROLLBACK -> toView(pages.rollback(admin, body.pageId(), body.targetVersion(), body.expectedVersion()));
            case OFFLINE -> throw com.feige.v2.kernel.error.ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                    "页面下线用例尚未装配（page.offline 走渲染 worker 回收，无同步入口）");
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
        String subjectType = body.resource().requireSubjectType();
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
     * <p>{@code subjectType == null} 不是"没写映射"，而是服务端确实读不到这个主体，两种缺法分开写：
     * <ul>
     *   <li>PAYMENTS / LEDGER：{@code JooqAdminReadGateway} 登记的主题集合里根本没有这两项
     *       （money 域只有对账视图，不是可按游标分页的主体）；</li>
     *   <li>VERIFICATIONS / AUDIT_LOGS：数据读得到，但走的是各自专用的队列读路径
     *       （{@code V2AdminVerificationController} / {@code OperationAuditGateway}），
     *       没有接进通用导出那套"按 recordId 游标翻页 + 逐行核租户"的口径。</li>
     * </ul>
     * 四条都回 503 {@code CAPABILITY_NOT_CONFIGURED} 并点名缺哪一层：400 会把"服务端还没有这个能力"
     * 说成"客户端提交错了"，运营就会去改一个没写错的请求。
     */
    public enum ExportResource {
        CONTENTS("content", null),
        USERS("user", null),
        ORDERS("order", null),
        RATINGS("rating", null),
        FEEDBACK("feedback", null),
        PAYMENTS(null, "管理端读模型没有 payment 主体：只有对账视图，不能按导出所需的游标分页"),
        LEDGER(null, "管理端读模型没有 ledger 主体：分录是 append-only 事实表，未登记为可分页主体"),
        VERIFICATIONS(null, "认证队列走 V2AdminVerificationController 的专用列表，未接进通用导出的游标口径"),
        AUDIT_LOGS(null, "审计行由 OperationAuditGateway 读，未接进通用导出的游标口径");

        private final String subjectType;
        private final String missingLayer;

        ExportResource(String subjectType, String missingLayer) {
            this.subjectType = subjectType;
            this.missingLayer = missingLayer;
        }

        /** 读得到就给出 subjectType；读不到就 503，理由点名缺失的那一层。 */
        public String requireSubjectType() {
            if (subjectType == null) {
                throw com.feige.v2.kernel.error.ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                        "导出 " + name() + " 今天做不到：" + missingLayer);
            }
            return subjectType;
        }
    }

    public record ExportJobView(String jobId, String resource, String state, Long rowCount, String downloadUrl,
                                Instant expiresAt, String failureReason) {
    }

    // ------------------------------------------------------------------ 板块 / 活动

    /** 板块管理用例（创建/排序/归档）尚无任何上下文实现：显式拒绝而不是伪造 201。 */
    @PostMapping("/boards")
    public void createBoard(@RequestBody Object body, HttpServletRequest request) {
        V2AdminRequests.administrator(request);
        throw com.feige.v2.kernel.error.ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                "板块管理用例尚未装配（BoardApplicationService 未落地）");
    }

    /** 活动管理用例同样未落地（活动目前只是内容域的一种展示形态）。 */
    @PostMapping("/activities")
    public void createActivity(@RequestBody Object body, HttpServletRequest request) {
        V2AdminRequests.administrator(request);
        throw com.feige.v2.kernel.error.ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                "活动管理用例尚未装配（ActivityApplicationService 未落地）");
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
}
