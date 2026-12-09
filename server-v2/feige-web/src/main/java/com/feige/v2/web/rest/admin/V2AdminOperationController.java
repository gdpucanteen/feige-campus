package com.feige.v2.web.rest.admin;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.media.MediaObject;
import com.feige.v2.platform.operation.ActivityApplicationService;
import com.feige.v2.platform.operation.Activity;
import com.feige.v2.platform.operation.ActivityCancellationNotifier;
import com.feige.v2.platform.operation.ActivitySignupApplicationService;
import com.feige.v2.platform.operation.ActivitySettlementApplicationService;
import com.feige.v2.platform.port.ActivitySignupRepository;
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
import com.feige.v2.platform.port.BlobStorageGateway;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.identity.port.IdempotentRequestLog;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.platform.lowcode.LowcodeSchemaPrecheck;
import com.feige.v2.web.security.V2Requests;
import com.feige.v2.web.rest.campus.ActivityTicketPaymentSupport;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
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
    private final ActivitySettlementApplicationService settlements;
    private final AdminAuditService adminAudit;
    private final AdminExportJobWorker exportJobs;
    private final IdempotentRequestLog idempotency;
    private final MediaApplicationService mediaLibrary;
    private final AuditTrailPort auditTrail;
    private final ActivitySignupApplicationService signups;
    private final ActivityTicketPaymentSupport tickets;
    private final UnitOfWork unitOfWork;
    private final ActivityCancellationNotifier cancellationNotifier;

    public V2AdminOperationController(OperationApplicationService operations, PagePublisher pages,
                                      AdminQueryService adminQueries, BoardApplicationService boards,
                                      ActivityApplicationService activities,
                                      ActivitySettlementApplicationService settlements,
                                      AdminAuditService adminAudit,
                                      AdminExportJobWorker exportJobs, IdempotentRequestLog idempotency,
                                      MediaApplicationService mediaLibrary, AuditTrailPort auditTrail,
                                      ActivitySignupApplicationService signups,
                                      ActivityTicketPaymentSupport tickets, UnitOfWork unitOfWork,
                                      ActivityCancellationNotifier cancellationNotifier) {
        this.operations = operations;
        this.pages = pages;
        this.adminQueries = adminQueries;
        this.boards = boards;
        this.activities = activities;
        this.settlements = settlements;
        this.adminAudit = adminAudit;
        this.exportJobs = exportJobs;
        this.idempotency = idempotency;
        this.mediaLibrary = mediaLibrary;
        this.auditTrail = auditTrail;
        this.signups = signups;
        this.tickets = tickets;
        this.unitOfWork = unitOfWork;
        this.cancellationNotifier = cancellationNotifier;
    }

    // ------------------------------------------------------------------ 公告

    /**
     * 创建（并默认立即发布）公告。契约要求 `Idempotency-Key`，这里不再"收下但不读"：
     *
     * <p>服务端按 `操作者 + 本校 + announcements.create + 键值` 作用域落幂等记录；同键同体重放
     * 直接返回首次落库的公告（按 id 重读当前状态），同键不同体 409 `IDEMPOTENT_KEY_REUSED`。
     * 创建、发布与幂等完成标记在同一个 {@link UnitOfWork} 事务内提交，避免"公告已发、键没记上"
     * 的重试二次落库；失败时释放未完成的抢占，允许客户端带同一个键重试。
     */
    @PostMapping("/announcements")
    @ResponseStatus(HttpStatus.CREATED)
    public AnnouncementView publishAnnouncement(@RequestBody @Valid AnnouncementCreateRequest body,
                                                HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        IdempotencyKey key = requireIdempotencyKey(request);
        String scopedKey = scopedKey(admin, "announcements.create", key);
        String fingerprint = fingerprint("createAnnouncement",
                body.title().trim(), body.body().trim(),
                body.audience() == null || body.audience().isBlank()
                        ? Announcement.AUDIENCE_ALL : body.audience().trim(),
                Boolean.TRUE.equals(body.publishImmediately()) || body.publishImmediately() == null
                        ? "publish" : "draft",
                body.offlineAt() == null ? "" : body.offlineAt().toString());
        AnnouncementView replay = replayAnnouncementIfPresent(admin, scopedKey, fingerprint);
        if (replay != null) {
            return replay;
        }
        reserveOrReject(scopedKey, fingerprint);
        try {
            Announcement result = unitOfWork.inTransaction(() -> {
                Announcement draft = operations.createAnnouncement(admin, body.title(), body.body(), body.audience());
                Announcement effective = body.publishImmediately() == null || body.publishImmediately()
                        ? operations.publishAnnouncement(admin, draft.id(), null, body.offlineAt())
                        : draft;
                idempotency.complete(scopedKey, fingerprint, effective.id().value(), Instant.now());
                return effective;
            });
            return toView(result);
        } catch (RuntimeException ex) {
            idempotency.abandon(scopedKey);
            throw ex;
        }
    }

    /** 公告详情（契约 {@code adminGetAnnouncement}）：列表不解密正文，编辑弹窗按 id 取一次。 */
    @GetMapping("/announcements/{id}")
    public AnnouncementView announcementDetail(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        return toView(operations.announcementOf(admin, requireId(id)));
    }

    /**
     * 编辑草稿/已撤回公告（契约 {@code adminUpdateAnnouncement}）：标题与正文整体替换。
     * 已发布内容不可编辑（先撤回再改），避免读者看到的公告被悄悄改写。
     */
    @PutMapping("/announcements/{id}")
    public AnnouncementView updateAnnouncement(@PathVariable String id,
                                               @RequestBody @Valid AnnouncementUpdateRequest body,
                                               HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotencyKey(request);
        return toView(operations.updateAnnouncement(admin, requireId(id), body.title(), body.body()));
    }

    public record AnnouncementUpdateRequest(@NotBlank @Size(max = 120) String title,
                                            @NotBlank String body) {
    }

    /**
     * 撤回已发布公告（契约 {@code adminWithdrawAnnouncement}）：读者列表立即不再返回。
     *
     * <p>领域用例早已存在（含审计与状态机），但此前没有 REST 入口——管理员发错公告后
     * 只能等过期或再发一条更正。撤回是显式写动作：必须带幂等键，只有 PUBLISHED 可撤回，
     * DRAFT/WITHDRAWN 一律 409（不把"已撤回"重复撤回成新事实）。
     */
    @PostMapping("/announcements/{id}/withdraw")
    public AnnouncementView withdrawAnnouncement(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotencyKey(request);
        return toView(operations.withdrawAnnouncement(admin, requireId(id)));
    }

    public record AnnouncementCreateRequest(@NotBlank @Size(max = 120) String title,
                                            @NotBlank String body,
                                            String audience,
                                            Boolean publishImmediately,
                                            Instant offlineAt) {
    }

    public record AnnouncementView(String id, String tenantId, String title, String body, String audience,
                                   String state, Instant publishedAt, Instant offlineAt, long version) {
    }

    // ------------------------------------------------------------------ 页面模板

    @GetMapping("/pages/agreement-references")
    public AgreementPageReferenceView agreementReferences(@RequestParam String docKey,
                                                          @RequestParam(required = false) String cursor,
                                                          HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        if (!admin.isPlatformAdmin()) {
            throw ErrorCode.ACCESS_DENIED.of("需要平台管理员权限");
        }
        var page = pages.agreementReferences(admin, docKey, cursor);
        return new AgreementPageReferenceView(page.items(), page.nextCursor(), page.hasMore());
    }

    public record AgreementPageReferenceView(List<PagePublisher.AgreementReference> items, String nextCursor,
                                             boolean hasMore) { }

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
        // 契约对所有写操作要求 Idempotency-Key。本路由此前不读该头，网络重试只能靠
        // expectedVersion 撞 409 兜底，重放也拿不到首次回执（审查 P1-6）。
        // 与 appendDraft 同一套 reserve / replay / abandon 纪律。
        IdempotencyKey key = requireIdempotencyKey(request);
        String scopedKey = scopedKey(admin, "pages.release:" + body.pageId() + ":" + body.action(), key);
        String fingerprint = fingerprint("release", body.pageId().value(), body.action().name(),
                String.valueOf(body.targetVersion()), String.valueOf(body.expectedVersion()), auditReason(body));
        PageReleaseView replay = replayReleaseIfPresent(admin, scopedKey, fingerprint, body.pageId().value());
        if (replay != null) {
            return replay;
        }
        reserveOrReject(scopedKey, fingerprint);
        try {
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
                idempotency.complete(scopedKey, fingerprint, takenDown.id().value(), Instant.now());
                return toView(takenDown);
            }
            if (body.targetVersion() == null) {
                throw ErrorCode.VALIDATION_FAILED.of(
                        body.action() + " 必须携带 targetVersion（PUBLISH=要发布的修订号，ROLLBACK=回退到的修订号）");
            }
            if (body.expectedVersion() == null) {
                throw ErrorCode.VALIDATION_FAILED.of("页面发布必须携带模板乐观锁版本 expectedVersion");
            }
            // v3 页面红线预检（PUBLISH 与 ROLLBACK 都过：不允许旧修订带着危险内容回线上）；
            // 带 schemaVersion 的内容才校验，存量 v2 block 模型由既有管道负责（见 LowcodeSchemaPrecheck）。
            String schema = pages.revisionSchema(admin, body.pageId(), body.targetVersion());
            if (LowcodeSchemaPrecheck.declaresSchemaVersion(schema)) {
                LowcodeSchemaPrecheck.requireV3Safe(schema);
            }
            // 领域成功后写审计（与 OFFLINE 同一纪律）：releaseId/revision 进 afterSummary，
            // 审计可定位操作者、页面、版本与结果（工程手册 §7.2 第 6 步 / §7.5 验收）。
            PageModel.Release released = switch (body.action()) {
                case PUBLISH -> pages.publish(admin, body.pageId(), body.targetVersion(), body.expectedVersion());
                case ROLLBACK -> pages.rollback(admin, body.pageId(), body.targetVersion(), body.expectedVersion());
                case OFFLINE -> throw new IllegalStateException("OFFLINE 已在上方分支处理");
            };
            adminAudit.record(admin, body.action() == PageReleaseRequest.PageAction.ROLLBACK
                    ? AdminAuditService.SensitiveAction.PAGE_ROLLBACK
                    : AdminAuditService.SensitiveAction.PAGE_PUBLISH, "page_template",
                    body.pageId(), auditReason(body), null,
                    "revision=" + body.targetVersion(),
                    "state=" + released.state() + " release=" + released.id().value()
                            + " revision=" + released.revision(),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            idempotency.complete(scopedKey, fingerprint, released.id().value(), Instant.now());
            return toView(released);
        } catch (RuntimeException ex) {
            idempotency.abandon(scopedKey);
            throw ex;
        }
    }

    private static String auditReason(PageReleaseRequest body) {
        if (body.reason() != null && !body.reason().isBlank()) {
            return body.reason();
        }
        return body.action() == PageReleaseRequest.PageAction.ROLLBACK ? "页面回滚到修订 " + body.targetVersion() : "页面发布修订 " + body.targetVersion();
    }

    public record PageReleaseRequest(@NotNull PublicId pageId, PageAction action, Integer targetVersion,
                                     Long expectedVersion, @Size(max = 500) String reason) {

        public enum PageAction {
            PUBLISH, OFFLINE, ROLLBACK
        }
    }

    public record PageReleaseView(String id, String tenantId, String pageId, int revision, String state,
                                  String publishedBy, Instant publishedAt, String failureReason,
                                  String rollbackOf) {
    }

    // ------------------------------------------------------------------ 页面草稿

    /** 页面 schema 的 REST 层上限：契约 {@code maxLength} 同值（512KB），与领域硬上限一致。 */
    private static final int MAX_PAGE_SCHEMA_BYTES = 512 * 1024;

    /**
     * 新建页面草稿（契约 {@code POST /api/v2/admin/pages/drafts}，201 + {@code PageDraft}）。
     *
     * <p>slug 同校唯一：重复 409（与板块建单同口径），并发创建由表上的唯一键兜底。
     * 响应里的 {@code revision=1} 不是装饰值——它就是发布动作
     * （{@code POST /api/v2/admin/pages}，{@code action=PUBLISH}）的 {@code targetVersion}
     * 可以直接指向的第一格：草稿修订号与发布版本号是同一条线。
     */
    @PostMapping("/pages/drafts")
    @ResponseStatus(HttpStatus.CREATED)
    public PageDraftView createPageDraft(@RequestBody @Valid PageDraftCreateRequest body,
                                         HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        IdempotencyKey key = requireIdempotencyKey(request);
        requireSchemaWithinLimit(body.schema());
        String scopedKey = scopedKey(admin, "pages.createDraft", key);
        String fingerprint = fingerprint("create", body.slug(), body.name(), body.schema());
        PageDraftView replay = replayDraftIfPresent(admin, scopedKey, fingerprint);
        if (replay != null) {
            return replay;
        }
        reserveOrReject(scopedKey, fingerprint);
        try {
            // v3 内容在草稿创建时即 fail-fast。预检比对的是逻辑页 pageKey（schema 声明），
            // 不是方案 slug：同页多方案共用 pageKey，slug 只标识这一套方案。
            PagePublisher.DraftSnapshot snapshot;
            if (LowcodeSchemaPrecheck.declaresSchemaVersion(body.schema())) {
                String pageKey = LowcodeSchemaPrecheck.declaredPageKey(body.schema());
                LowcodeSchemaPrecheck.requireV3Safe(body.schema(), pageKey);
                snapshot = pages.createDraft(admin, body.slug(), pageKey, body.name(), body.schema());
            } else {
                // 存量 v2 block 模型不带 schemaVersion，仍由发布闸门负责。
                snapshot = pages.createDraft(admin, body.slug(), body.name(), body.schema());
            }
            PageDraftView result = toDraftView(snapshot, "DRAFT");
            idempotency.complete(scopedKey, fingerprint, snapshot.template().id().value(), Instant.now());
            return result;
        } catch (RuntimeException ex) {
            idempotency.abandon(scopedKey);
            throw ex;
        }
    }

    /**
     * 追加草稿修订（契约 {@code PUT /api/v2/admin/pages/{pageId}/drafts}）。
     *
     * <p>{@code expectedVersion} 是模板头的乐观锁版本（来自上一次草稿读/写响应的 {@code version}）：
     * 不一致 409 提示重读。修订 append-only、线性递增，响应的 {@code revision} 就是下一次
     * PUBLISH 的 {@code targetVersion} 候选。
     */
    @PutMapping("/pages/{pageId}/drafts")
    public PageDraftView appendPageDraft(@PathVariable String pageId, @RequestBody @Valid PageDraftAppendRequest body,
                                         HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        IdempotencyKey key = requireIdempotencyKey(request);
        if (body.expectedVersion() == null) {
            throw ErrorCode.VALIDATION_FAILED.of("追加草稿必须携带模板乐观锁版本 expectedVersion");
        }
        requireSchemaWithinLimit(body.schema());
        PublicId templateId = requireId(pageId);
        // 与 createDraft 同一口径：v3 修订落库前即 fail-fast。比对的是模板逻辑页 pageKey，
        // 不是方案 slug——同页多套方案各自 append，schema.pageKey 始终指向同一逻辑页。
        if (LowcodeSchemaPrecheck.declaresSchemaVersion(body.schema())) {
            LowcodeSchemaPrecheck.requireV3Safe(body.schema(),
                    pages.headDraft(admin, templateId).template().pageKey());
        }
        String scopedKey = scopedKey(admin, "pages.appendDraft:" + templateId.value(), key);
        String fingerprint = fingerprint("append", templateId.value(), body.schema(), String.valueOf(body.expectedVersion()));
        PageDraftView replay = replayDraftIfPresent(admin, scopedKey, fingerprint);
        if (replay != null) {
            return replay;
        }
        reserveOrReject(scopedKey, fingerprint);
        try {
            PagePublisher.DraftSnapshot snapshot = pages.appendDraft(admin, templateId, body.schema(),
                    body.expectedVersion());
            PageDraftView result = toDraftView(snapshot, "DRAFT");
            idempotency.complete(scopedKey, fingerprint, snapshot.template().id().value(), Instant.now());
            return result;
        } catch (RuntimeException ex) {
            idempotency.abandon(scopedKey);
            throw ex;
        }
    }

    /**
     * 当前 head 草稿（契约 {@code GET /api/v2/admin/pages/{pageId}/drafts}）。没有草稿修订 404。
     */
    @GetMapping("/pages/{pageId}/drafts")
    public PageDraftView getPageDraft(@PathVariable String pageId, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        PagePublisher.DraftSnapshot snapshot = pages.headDraft(admin, requireId(pageId));
        return toDraftView(snapshot, "DRAFT");
    }

    /**
     * 草稿修订线（契约 {@code GET /api/v2/admin/pages/{pageId}/revisions}）：
     * append-only 修订的元数据（不含 schema 大字段），最新在前，上限 100。
     */
    @GetMapping("/pages/{pageId}/revisions")
    public List<PageRevisionSummaryView> listPageRevisions(@PathVariable String pageId, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        return pages.revisionSummaries(admin, requireId(pageId), 100).stream()
                .map(item -> new PageRevisionSummaryView(item.revision(), item.createdAt(), item.createdBy().value()))
                .toList();
    }

    public record PageRevisionSummaryView(int revision, Instant createdAt, String createdBy) {
    }

    /**
     * 本租户发布看板：最近 50 条发布/回滚单，按插入时间倒序；不跨校，不需要 pageId。
     */
    @GetMapping("/pages/releases")
    public List<PageReleaseView> listRecentPageReleases(@RequestParam(defaultValue = "50") int limit,
                                                        HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        int bounded = Math.max(1, Math.min(limit, 50));
        return pages.history(admin, bounded).stream()
                .map(V2AdminOperationController::toView)
                .toList();
    }

    /**
     * 发布历史（契约 {@code GET /api/v2/admin/pages/{pageId}/releases}）：
     * 最近 50 条发布/回滚单，含失败原因与被回滚的发布单，按插入时间倒序。
     */
    @GetMapping("/pages/{pageId}/releases")
    public List<PageReleaseView> listPageReleases(@PathVariable String pageId,
                                                  @RequestParam(defaultValue = "50") int limit,
                                                  HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        int bounded = Math.max(1, Math.min(limit, 50));
        return pages.history(admin, requireId(pageId), bounded).stream()
                .map(V2AdminOperationController::toView)
                .toList();
    }

    /**
     * 读取指定草稿修订（契约 {@code GET /api/v2/admin/pages/{pageId}/revisions/{revision}}）：
     * schema 全文 + 当前模板头乐观锁版本（编辑器载回历史修订后追加新修订时回填 expectedVersion）。
     * 修订不存在 404；没有修订线的页面 404。
     */
    @GetMapping("/pages/{pageId}/revisions/{revision}")
    public PageDraftView getPageRevision(@PathVariable String pageId, @PathVariable int revision,
                                         HttpServletRequest request) {
        if (revision < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("revision 从 1 开始");
        }
        ActiveTenant admin = V2AdminRequests.administrator(request);
        PublicId templateId = requireId(pageId);
        PagePublisher.DraftSnapshot head = pages.headDraft(admin, templateId);
        String schema = pages.revisionSchema(admin, templateId, revision);
        return new PageDraftView(pageId, revision,
                AdminStateVocabulary.requireEmitted("PageDraft.state", "DRAFT", templateId),
                schema, head.template().version(), head.template().updatedAt());
    }

    /**
     * 管理端素材库（契约 {@code GET /api/v2/admin/media}）：本租户内审核通过（APPROVED）、
     * 未隔离、未删除的媒体元数据（游标分页，id 升序）。供低代码编辑器素材选择等场景；
     * 只出元数据、不含存储定位字段（object_key），内容读取一律走短时效签名 URL 授权。
     */
    @GetMapping("/media")
    public AdminMediaPageView listAdminMedia(@RequestParam(required = false) String cursor,
                                             @RequestParam(defaultValue = "20") int limit,
                                             HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        if (limit < 1 || limit > 100) {
            throw ErrorCode.VALIDATION_FAILED.of("limit 必须在 1~100");
        }
        PublicId cursorId = null;
        if (cursor != null && !cursor.isBlank()) {
            cursorId = requireId(cursor);
        }
        CursorPage<MediaObject> page = mediaLibrary.approvedLibrary(admin, cursorId, limit);
        List<AdminMediaSummaryView> items = page.items().stream()
                .map(object -> new AdminMediaSummaryView(object.id().value(), object.mimeType(),
                        object.byteSize(), object.createdAt()))
                .toList();
        return new AdminMediaPageView(items, page.nextCursor(), page.hasMore());
    }

    public record AdminMediaSummaryView(String id, String mimeType, long sizeBytes, Instant createdAt) {
    }

    public record AdminMediaPageView(List<AdminMediaSummaryView> items, String nextCursor, boolean hasMore) {
    }

    /**
     * 管理端素材预览签名地址（契约 {@code GET /api/v2/admin/media/{mediaId}/download-url}）：
     * 仅 APPROVED 且未隔离未删除的本租户媒体可签；供低代码编辑器素材预览。
     * 学生端属主/内容可见性授权语义不变。
     */
    @GetMapping("/media/{mediaId}/download-url")
    public AdminMediaDownloadUrlView adminMediaDownloadUrl(@PathVariable String mediaId, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        BlobStorageGateway.SignedUrl signed = mediaLibrary.issueAdminPreviewUrl(admin, requireId(mediaId));
        return new AdminMediaDownloadUrlView(mediaId, signed.url(), signed.expiresAt());
    }

    public record AdminMediaDownloadUrlView(String mediaId, String url, Instant expiresAt) {
    }

    /**
     * 管理端素材批量预览签发（契约 {@code POST /api/v2/admin/media/download-urls}，2026-11-20）：
     * 授权语义与单签（GET media/{id}/download-url）完全一致（APPROVED、未隔离、未删除、本租户）。
     * 供审核队列缩略图一次一签——此前逐图 GET 一页最多 180 个请求。响应复用契约
     * {@code MediaDownloadUrlBatch}（urls map + rejected 穷尽，论坛 P2-7 检验过的形状）；
     * C 端批量端点（POST /api/v2/media/download-urls）走学生端属主/可见性语义，
     * 对审核队列里的待审图会拒签，因此管理台必须有独立的 admin 语义批量入口。
     */
    @PostMapping("/media/download-urls")
    public AdminMediaDownloadUrlBatchView adminMediaBatchDownloadUrls(
            @RequestBody @Valid AdminMediaDownloadUrlsRequest body, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        MediaApplicationService.BatchDownloadUrls batch =
                mediaLibrary.issueAdminPreviewUrls(admin,
                        body.mediaIds().stream().map(V2AdminOperationController::requireId).toList());
        // LinkedHashMap 保序：响应顺序与入参一致，便于与队列行对照排查
        Map<String, AdminMediaDownloadUrlEntryView> urls = new LinkedHashMap<>();
        for (MediaApplicationService.IssuedUrl entry : batch.issued()) {
            urls.put(entry.mediaId().value(),
                    new AdminMediaDownloadUrlEntryView(entry.signed().url(), entry.signed().expiresAt()));
        }
        List<AdminMediaRejectedView> rejected = new java.util.ArrayList<>(batch.rejected().size());
        for (MediaApplicationService.RejectedMedia entry : batch.rejected()) {
            rejected.add(new AdminMediaRejectedView(entry.mediaId().value(), entry.errorCode().name()));
        }
        return new AdminMediaDownloadUrlBatchView(urls, List.copyOf(rejected));
    }

    public record AdminMediaDownloadUrlsRequest(
            @NotNull @Size(min = 1, max = MediaApplicationService.MAX_BATCH_DOWNLOAD_URLS)
            List<String> mediaIds) {
    }

    /** 契约 {@code MediaDownloadUrlBatch.urls} 的值形状：只有 url 与 expiresAt。 */
    public record AdminMediaDownloadUrlEntryView(String url, Instant expiresAt) {
    }

    /** 契约 {@code MediaDownloadUrlBatch.rejected} 的条目形状：mediaId + 失败码。 */
    public record AdminMediaRejectedView(String mediaId, String errorCode) {
    }

    public record AdminMediaDownloadUrlBatchView(Map<String, AdminMediaDownloadUrlEntryView> urls,
                                                 List<AdminMediaRejectedView> rejected) {
    }

    /**
     * 管理端审核预览签名地址（契约 {@code GET /api/v2/admin/media/{mediaId}/audit-url}）：
     * 不限 APPROVED——待审/已拒/隔离的媒体在审核语境下可看（产品 2026-10-08 拍板）。
     * 每次签发写 {@code operation_audit}（动作码 {@code media.audit-preview}，含媒体当时审核态）——
     * "管理员看了未过审的学生媒体"是高敏感动作，必须留痕；已删除（回收流程中）仍 404/409。
     */
    @GetMapping("/media/{mediaId}/audit-url")
    public AdminMediaAuditUrlView adminMediaAuditUrl(@PathVariable String mediaId, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        PublicId id = requireId(mediaId);
        Instant now = Instant.now();
        String traceId = TraceIdFilter.of(request);
        try {
            MediaApplicationService.AuditPreview preview = mediaLibrary.issueAdminAuditUrl(admin, id);
            auditTrail.allow(admin, "media.audit-preview", "media", mediaId,
                    "moderationState=" + preview.moderationState(), now, traceId);
            return new AdminMediaAuditUrlView(mediaId, preview.signed().url(), preview.signed().expiresAt(),
                    AdminStateVocabulary.requireEmitted("AdminMediaAuditUrl.moderationState",
                            preview.moderationState(), id));
        } catch (V2Exception ex) {
            // 拒绝也必须审计（AuditTrailPort 契约）：未授权/已删除的审核预览尝试是攻击面探测信号
            auditTrail.deny(admin, "media.audit-preview", "media", mediaId,
                    ex.errorCode().name(), now, traceId);
            throw ex;
        }
    }

    public record AdminMediaAuditUrlView(String mediaId, String url, Instant expiresAt, String moderationState) {
    }

    public record PageDraftCreateRequest(@NotBlank @Size(max = 64) String slug,
                                         @Size(max = 120) String name,
                                         @NotBlank String schema) {
    }

    public record PageDraftAppendRequest(@NotBlank String schema,
                                         @NotNull Long expectedVersion) {
    }

    /**
     * 契约 {@code PageDraft}：{@code schema} 只在 GET（与创建/追加的回执不回显大字段，
     * 响应体因此保持小而稳定）；{@code version} 是模板头乐观锁，写回执必带。
     */
    public record PageDraftView(String pageId, int revision, String state, String schema, Long version,
                                Instant updatedAt) {
    }

    // ------------------------------------------------------------------ 反馈

    /**
     * 反馈处置：受理（IN_PROGRESS）与结单（RESOLVED/REJECTED）走运营服务。
     * V36 起契约的 {@code reply} 有落点（feedback_ticket.reply_ciphertext）：随受理/结单动作
     * 一并落库并在回执回显；空白回复按"只处置不回复"处理，不产生"回复了空字符串"的假事实。
     */
    @PostMapping("/feedback")
    public FeedbackView replyFeedback(@RequestBody @Valid FeedbackReplyRequest body,
                                      HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        FeedbackTicket ticket = switch (body.state() == null ? FeedbackState.IN_PROGRESS : body.state()) {
            case IN_PROGRESS -> operations.startHandlingFeedback(admin, body.feedbackId(), body.reply());
            case RESOLVED, REJECTED ->
                    operations.closeFeedback(admin, body.feedbackId(), body.reply(), body.state().name());
        };
        return toView(ticket);
    }

    /**
     * 反馈工单详情（契约 {@code adminGetFeedback}）：管理列表只有 id/category/state，
     * 不随页解密正文（N 行 × 解密成本 + PII 暴露面）。管理员在处置前按 id 取一次：
     * 正文与已有回复走 {@link OperationApplicationService#feedbackOf}（联系方式已抹除），
     * 租户归属由服务层 {@code requireSameTenant} 裁决，跨校 404。
     */
    @GetMapping("/feedback/{feedbackId}")
    public FeedbackView feedbackDetail(@PathVariable String feedbackId, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        FeedbackTicket ticket = operations.feedbackOf(admin, requireId(feedbackId))
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("反馈工单不存在: " + feedbackId));
        return toView(ticket);
    }

    public enum FeedbackState {
        IN_PROGRESS, RESOLVED, REJECTED
    }

    public record FeedbackReplyRequest(@NotNull PublicId feedbackId, @NotBlank @Size(max = 4000) String reply,
                                       FeedbackState state) {
    }

    public record FeedbackView(String id, String tenantId, String submitterUserId, String category, String content,
                               String state, String outcome, Instant createdAt, String reply, Instant repliedAt,
                               Instant responseDeadline, Instant resolutionDeadline) {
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
                body.columns(), body.format().name());
        // resource 回的是**契约取值**而不是服务端主体名：客户端提交的词表与读模型的内部词表
        // 不是同一套，把后者透出去等于让客户端去依赖一个契约里没有的字符串。
        return new ExportJobView(job.id().value(), body.resource().name(),
                AdminStateVocabulary.requireEmitted("ExportJob.state", mapState(job.state()), job.id()),
                job.rowCount(),
                null, job.downloadUrlExpiresAt(), null,
                AdminStateVocabulary.requireEmitted("ExportJob.format", job.format(), job.id()));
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
                download.rowCount(), download.url(), download.expiresAt(), download.failureReason(),
                AdminStateVocabulary.requireEmitted("ExportJob.format", download.format(), download.jobId()));
    }

    /**
     * 导出记录列表（契约 {@code GET /api/v2/admin/exports}）：当前学校最近的导出任务。
     *
     * <p>复用 {@code admin_export_job.listRecent}：只列本校任务，列表项**不带** downloadUrl——
     * 完成的任务点单条走 {@link #getExport} 重签短时效地址。这给业务页内嵌「导出记录」区
     * （不新增前端路由）提供数据。
     */
    @GetMapping("/exports")
    public ExportJobListResponse listExports(@RequestParam(defaultValue = "20") int limit,
                                             HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.moneyOperator(request);
        List<ExportJobView> items = adminQueries.listRecentExports(operator, limit).stream()
                .map(job -> new ExportJobView(job.id().value(), job.scope(),
                        AdminStateVocabulary.requireEmitted("ExportJob.state", mapState(job.state()), job.id()),
                        job.rowCount(), null, null, job.failureReason(),
                        AdminStateVocabulary.requireEmitted("ExportJob.format", job.format(), job.id())))
                .toList();
        return new ExportJobListResponse(items);
    }

    /** 契约 {@code ExportJobListResponse}：命名包装让出参值域闸能对上「行」坐标（裸数组不行）。 */
    public record ExportJobListResponse(List<ExportJobView> items) {
    }

    /**
     * 导出请求：{@code resource}/{@code format}/{@code piiMode} 按契约枚举收型。
     *
     * <p>此前 {@code resource} 是自由字符串并被**原样**当成 subjectType 传给读模型，于是契约的九个取值
     * 全部 400 "未登记主体"——一个完全合法的请求换来一句"你的请求不合法"。收型之后：词表由类型保证，
     * 映射只在这里发生一处，读不到的主体按能力未配置显式拒绝（见 {@link ExportResource}）。
     *
     * <p>{@code format} 与 {@code piiMode} 收型但**不改变行为**：今天只有 CSV 一种产出格式，
     * 所以两者只作为事实记进任务的 filterSummary。刻意不给 XLSX 单独报错——那会让人以为
     * XLSX 这条路是通的。（2026-10-12 全维度审查修正：此处原写"没有任何一种格式会真的产出文件
     * （没有 worker、契约也没有取件路由）"，**三处都与事实相反**——worker 是
     * {@code AdminExportJobWorker}（342 行、{@code V2PlatformConfiguration} 装配、
     * {@code AdminExportJobDispatcher} 每 5 秒调度），取件路由是
     * {@code GET /api/v2/admin/exports/{jobId}}，实现就在本文件下方的
     * {@code exportJobs.download(...)}。删掉的是那半句理由，前半句"收型但不改变行为"经核对仍然成立。）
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
        AUDIT_LOGS("audit_log"),
        WITHDRAWALS("withdrawal"),
        OPERATIONAL_REPORTS("operational_report");

        private final String subjectType;

        ExportResource(String subjectType) {
            this.subjectType = subjectType;
        }

        public String subjectType() {
            return subjectType;
        }
    }

    public record ExportJobView(String jobId, String resource, String state, Long rowCount, String downloadUrl,
                                Instant expiresAt, String failureReason, String format) {
    }

    // ------------------------------------------------------------------ 板块 / 活动

    /**
     * 新建板块（契约 {@code BoardCreateRequest} → {@code board} 行）：slug 即唯一键 code 的来源，
     * 重复 slug 409；description 自 V156 起是真实列（≤200 字，超长响亮 400）。建单落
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

    /**
     * 编辑板块（V157，契约 {@code PUT /api/v2/admin/boards/{boardId}}）：建完还能改的五格——
     * 名称/描述/仅认证可发帖/排序/上下线。slug 与 kind 是板块身份，不在编辑语义内；版本冲突 409。
     */
    @PutMapping("/boards/{boardId}")
    public BoardView updateBoard(@PathVariable String boardId, @RequestBody @Valid BoardUpdateRequest body,
                                 HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        Board board = boards.update(admin, requireId(boardId), new BoardApplicationService.UpdateBoard(body.name(),
                body.description(), Boolean.TRUE.equals(body.requiresVerification()), body.sortIndex(), body.state()));
        return toView(board);
    }

    public record BoardCreateRequest(@NotBlank @Size(max = 32) String name,
                                     @Size(max = 32) String slug,
                                     @Size(max = 200) String description,
                                     Boolean requiresVerification,
                                     @jakarta.validation.constraints.Min(0) @jakarta.validation.constraints.Max(10000)
                                     Integer sortIndex) {
    }

    public record BoardUpdateRequest(@NotBlank @Size(max = 32) String name,
                                     @Size(max = 200) String description,
                                     Boolean requiresVerification,
                                     @jakarta.validation.constraints.Min(0) @jakarta.validation.constraints.Max(10000)
                                     Integer sortIndex,
                                     String state) {
    }

    public record BoardView(String id, String tenantId, String name, String slug, String description,
                            Boolean requiresVerification, Integer sortIndex, String state) {
    }

    /**
     * 新建活动（契约 {@code ActivityCreateRequest} → {@code activity} 行）：起期在未来直接 OPEN
     * （报名型活动"建单即开报"），票价 0 即免费；正文/地点都是真实列（V155/V158），
     * {@code coverMediaId} 自 V158 起是真实列，服务层在落库前校验本租户/已过审/未删除。
     * 建单落 {@code operation_audit}（ACTIVITY_CREATE），服务层完成。
     */
    @PostMapping("/activities")
    @ResponseStatus(HttpStatus.CREATED)
    public ActivityView createActivity(@RequestBody @Valid ActivityCreateRequest body,
                                       HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        Activity activity = unitOfWork.inTransaction(() -> activities.create(admin,
                new ActivityApplicationService.CreateActivity(body.title(), body.description(), body.location(),
                        body.capacity(), body.ticketAmountMinor(), body.currency(), body.startsAt(), body.endsAt(),
                        null, body.coverMediaId())));
        return toView(activity);
    }

    /**
     * 活动详情（V158，契约 {@code GET /api/v2/admin/activities/{activityId}}）：编辑弹窗必须拿到
     * 解密后的正文回填——管理端列表走通用读模型，投影的是 {@code body_ciphertext} 的不可读形态，
     * 拿它当回填源会把正文覆盖成空。
     */
    @GetMapping("/activities/{activityId}")
    public ActivityView getActivity(@PathVariable String activityId, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        return toView(activities.byId(admin, requireId(activityId)));
    }

    /**
     * 编辑活动文案与封面（V158/V161，契约 {@code PUT /api/v2/admin/activities/{activityId}}）：
     * 只收标题/正文/地点/封面。时间、容量、票价刻意不在请求体里——改它们等于单方面变更用户已据此
     * 报名的承诺条件，本迭代没有变更通知/退款链路，因此不提供入口；版本冲突 409。
     */
    @PutMapping("/activities/{activityId}")
    public ActivityView updateActivity(@PathVariable String activityId,
                                       @RequestBody @Valid ActivityUpdateCopyRequest body,
                                       HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        Activity activity = unitOfWork.inTransaction(() -> activities.updateCopy(admin, requireId(activityId),
                new ActivityApplicationService.UpdateActivityCopy(body.title(), body.description(), body.location(),
                        body.coverMediaId())));
        return toView(activity);
    }

    /**
     * 取消活动（V159，契约 {@code POST /api/v2/admin/activities/{activityId}/cancel}）。
     *
     * <p>这是一条“状态 + 名单 + 钱”一起动的路径，必须同事务：活动落 CANCELLED、所有有效报名落 CANCELLED
     * 并释放座位、已支付票逐笔登记原路退款。任一步失败整体回滚——不能出现“活动取消了，但用户还显示
     * 报名成功、钱没退”的半程事实。退款用固定幂等键，响应丢包后重试不会重复退。
     */
    @PostMapping("/activities/{activityId}/cancel")
    public ActivityCancelView cancelActivity(@PathVariable String activityId, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        String traceId = TraceIdFilter.of(request);
        record CancelOutcome(Activity activity,
                             ActivitySignupApplicationService.ActivityCancelReceipt receipt,
                             List<com.feige.v2.web.rest.money.V2PaymentController.RefundView> refunds) {
        }
        PublicId id = requireId(activityId);
        CancelOutcome outcome = unitOfWork.inTransaction(() -> {
            activities.cancel(admin, id);
            ActivitySignupApplicationService.ActivityCancelReceipt receipt =
                    signups.cancelAllForActivity(admin, id);
            List<com.feige.v2.web.rest.money.V2PaymentController.RefundView> refunds = receipt
                    .refundInstructions().stream()
                    .map(instruction -> tickets.refund(admin, instruction, traceId))
                    .toList();
            // 取消前读到的 signedUpCount 是旧值；名单作废后必须重读，回执里的容量占用要与库里一致
            Activity cancelledActivity = activities.byId(admin, id);
            // 通知注册在事务内、执行在提交后：事务回滚时不会告诉用户“活动取消了”；
            // 通知失败也不回滚已成立的取消事实，失败由通知器逐条记录并计数。
            unitOfWork.afterCommit(() -> cancellationNotifier.notifyCancelled(admin, cancelledActivity,
                    receipt.cancelled(), traceId));
            return new CancelOutcome(cancelledActivity, receipt, refunds);
        });
        return new ActivityCancelView(
                AdminStateVocabulary.requirePresent("ActivityCancelResponse.activity", toView(outcome.activity()), id),
                outcome.receipt().cancelled().size(), outcome.refunds().size());
    }

    /** 取消回执：活动最终状态 + 作废的报名行数 + 已发起退款笔数（金额不回传，退款单里有实付额）。 */
    public record ActivityCancelView(ActivityView activity, int cancelledSignups, int refunds) {
    }

    /**
     * 活动结算封账（V161，契约 {@code POST /api/v2/admin/activities/{activityId}/settle}）。
     *
     * <p>只能在 {@code endsAt} 之后调用，且必须没有待支付锁座；回执里带报名/候补/签到/取消/失效的
     * 封账计数——这些数字是结算时刻的事实快照，活动随后进入 SETTLED 只读态。
     * 已 SETTLED 重放幂等返回同一份快照，不重复写审计。整段放在同一事务里。
     */
    @PostMapping("/activities/{activityId}/settle")
    public ActivitySettlementView settleActivity(@PathVariable String activityId, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        PublicId id = requireId(activityId);
        ActivitySettlementApplicationService.SettlementReceipt receipt =
                unitOfWork.inTransaction(() -> settlements.settle(admin, id));
        ActivitySignupRepository.SignupCounts counts = receipt.counts();
        return new ActivitySettlementView(
                AdminStateVocabulary.requirePresent("ActivitySettlementResponse.activity",
                        toView(receipt.activity()), id),
                counts.signedUp(), counts.checkedIn(), counts.waitlisted(), counts.cancelled(),
                counts.expired(), counts.pendingPayment(), counts.total());
    }

    /** 结算回执：封账后的活动 + 六类报名计数 + 总行数。 */
    public record ActivitySettlementView(ActivityView activity, int signedUp, int checkedIn, int waitlisted,
                                         int cancelled, int expired, int pendingPayment, int totalSignups) {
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

    public record ActivityUpdateCopyRequest(@NotBlank @Size(max = 120) String title,
                                             @Size(max = 20000) String description,
                                             @Size(max = 200) String location,
                                             PublicId coverMediaId) {
    }

    public record ActivityView(String id, String tenantId, String title, String description, String location,
                               String state, Integer capacity, Long ticketAmountMinor, String currency,
                               Instant startsAt, Instant endsAt, long signedUpCount, PublicId coverMediaId,
                               Instant settledAt) {
    }

    // ------------------------------------------------------------------ 私有

    private static void requireSchemaWithinLimit(String schema) {
        if (schema != null && schema.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_PAGE_SCHEMA_BYTES) {
            throw ErrorCode.VALIDATION_FAILED.of("页面 schema 超过 512KB 上限");
        }
    }

    private static PageDraftView toDraftView(PagePublisher.DraftSnapshot snapshot, String state) {
        PageModel.Template template = snapshot.template();
        PageModel.Revision revision = snapshot.revision();
        return new PageDraftView(template.id().value(), revision.revision(),
                AdminStateVocabulary.requireEmitted("PageDraft.state", state, template.id()),
                revision.schema(), template.version(), revision.createdAt());
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    /**
     * 草稿两条写路由的幂等键前置（契约 {@code Idempotency-Key} 为 required）：
     * 追加修订尤其不是幂等动作——一次超时重试没有键的约束就会变成两个修订。
     * 缺头 400 让客户端显式带上重试意识，而不是收下之后既不去重也不告知。
     */
    private static IdempotencyKey requireIdempotencyKey(HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("管理端写操作必须携带 Idempotency-Key 头");
        }
        return key;
    }

    private String scopedKey(ActiveTenant admin, String action, IdempotencyKey key) {
        return key.scopedTo(admin.tenantId() + ":" + admin.actorId().value(), action);
    }

    private void reserveOrReject(String scopedKey, String fingerprint) {
        if (!idempotency.tryReserve(scopedKey, fingerprint, Instant.now())) {
            IdempotentRequestLog.RecordedResult existing = idempotency.find(scopedKey).orElse(null);
            if (existing != null && !existing.requestFingerprint().equals(fingerprint)) {
                throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键被不同请求体复用");
            }
            throw ErrorCode.IDEMPOTENT_REPLAY.of("同一幂等键的请求正在处理，请稍后重试");
        }
    }

    private PageDraftView replayDraftIfPresent(ActiveTenant admin, String scopedKey, String fingerprint) {
        IdempotentRequestLog.RecordedResult existing = idempotency.find(scopedKey).orElse(null);
        if (existing == null) {
            return null;
        }
        if (!existing.requestFingerprint().equals(fingerprint)) {
            throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键被不同请求体复用");
        }
        if (existing.resultRef() == null) {
            throw ErrorCode.IDEMPOTENT_REPLAY.of("同一幂等键的请求正在处理，请稍后重试");
        }
        PagePublisher.DraftSnapshot snapshot = pages.headDraft(admin, requireId(existing.resultRef()));
        return toDraftView(snapshot, "DRAFT");
    }

    /**
     * 发布类请求的重放：幂等记录里存的是 releaseId；按模板历史把那次发布单找回来。
     * 找不到（比如历史窗口已被裁掉）就如实报"仍在处理"，不伪造一个新的发布回执。
     */
    private PageReleaseView replayReleaseIfPresent(ActiveTenant admin, String scopedKey, String fingerprint,
                                                  String pageId) {
        IdempotentRequestLog.RecordedResult existing = idempotency.find(scopedKey).orElse(null);
        if (existing == null) {
            return null;
        }
        if (!existing.requestFingerprint().equals(fingerprint)) {
            throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键被不同请求体复用");
        }
        if (existing.resultRef() == null) {
            throw ErrorCode.IDEMPOTENT_REPLAY.of("同一幂等键的请求正在处理，请稍后重试");
        }
        PublicId templateId = requireId(pageId);
        String releaseId = existing.resultRef();
        return pages.history(templateId, 50).stream()
                .filter((release) -> release.id().value().equals(releaseId))
                .findFirst()
                .map((com.feige.v2.platform.operation.PageModel.Release release) -> toView(release))
                .orElseThrow(() -> ErrorCode.IDEMPOTENT_REPLAY.of("同一幂等键的发布仍在处理，请稍后重试"));
    }

    private AnnouncementView replayAnnouncementIfPresent(ActiveTenant admin, String scopedKey, String fingerprint) {
        IdempotentRequestLog.RecordedResult existing = idempotency.find(scopedKey).orElse(null);
        if (existing == null) {
            return null;
        }
        if (!existing.requestFingerprint().equals(fingerprint)) {
            throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键被不同请求体复用");
        }
        if (existing.resultRef() == null) {
            throw ErrorCode.IDEMPOTENT_REPLAY.of("同一幂等键的公告请求正在处理，请稍后重试");
        }
        // 结果引用是公告 id：重放按 id 重读当前状态，正文仍由 announcementOf 解密，不信任客户端回传。
        return toView(operations.announcementOf(admin, requireId(existing.resultRef())));
    }

    private static String fingerprint(String... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            StringBuilder canonical = new StringBuilder();
            for (String part : parts) {
                String value = part == null ? "" : part;
                canonical.append(value.length()).append(":").append(value);
            }
            byte[] hash = digest.digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(hash.length * 2);
            for (byte value : hash) {
                result.append(String.format(java.util.Locale.ROOT, "%02x", value));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw ErrorCode.INTERNAL_ERROR.of("SHA-256 不可用", ex);
        }
    }

    private static AnnouncementView toView(Announcement a) {
        return new AnnouncementView(a.id().value(), V2Wire.tenant(a.tenantId()), a.title(), a.body(), AdminStateVocabulary.emitOrOmit("Announcement.audience", a.audience()),
                AdminStateVocabulary.requireEmitted("Announcement.state", a.state(), a.id()), a.publishAt(),
                a.expireAt(), a.version());
    }

    private static PageReleaseView toView(com.feige.v2.platform.operation.PageModel.Release release) {
        return new PageReleaseView(release.id().value(), V2Wire.tenant(release.tenantId()), release.templateId().value(),
                release.revision(),
                AdminStateVocabulary.requireEmitted("PageReleaseReceipt.state", release.state(), release.id()),
                release.publishedBy() == null ? null : release.publishedBy().value(), release.publishedAt(),
                release.failureReason(), release.rollbackOf() == null ? null : release.rollbackOf().value());
    }

    private static FeedbackView toView(FeedbackTicket t) {
        // repliedAt 是 V36 落列的"最近一次回复时刻"：从未回复的工单没有这一格的事实
        // （non_null 序列化省略），不再拿结单时刻冒充回复时刻。
        return new FeedbackView(t.id().value(), V2Wire.tenant(t.tenantId()),
                t.accountId() == null ? null : t.accountId().value(),
                AdminStateVocabulary.emitOrOmit("Feedback.category", t.kind()),
                t.detail(),
                AdminStateVocabulary.requireEmitted("Feedback.state", t.state(), t.id()),
                AdminStateVocabulary.emitOrOmit("Feedback.outcome", t.outcome()),
                t.createdAt(), t.reply(), t.repliedAt(), t.responseDeadline(), t.resolutionDeadline());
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
                board.description(), board.verifiedOnly(), board.sortOrder(),
                AdminStateVocabulary.requireEmitted("Board.state",
                        board.active() ? "ACTIVE" : "INACTIVE", board.id()));
    }

    private static ActivityView toView(Activity activity) {
        // V94 起 signedUpCount 是 activity.signed_up_count 上的真实事实；建单回执上它必然是 0
        // （任务刚落库，报名事实表不可能有行），但取值仍走聚合而不是写死字面量——
        // 写死 0 的话，将来若这里被复用到别的出口就会开始说谎
        return new ActivityView(activity.id().value(), V2Wire.tenant(activity.tenantId()), activity.title(),
                activity.description(), activity.location(),
                AdminStateVocabulary.requireEmitted("Activity.state", activity.state(), activity.id()),
                activity.capacity(), activity.fee().minor(), activity.fee().currency(),
                activity.startsAt(), activity.endsAt(), activity.signedUpCount(), activity.coverMediaId(),
                activity.settledAt());
    }
}
