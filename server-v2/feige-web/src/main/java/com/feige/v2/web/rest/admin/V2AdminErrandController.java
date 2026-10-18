package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.domain.errand.RiderDocument;
import com.feige.v2.commerce.domain.errand.RiderProfile;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.content.port.AuthorQueryPort;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.wallet.WalletAccount;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.commerce.application.ErrandApplicationService.AdminDisputeDetail;
import com.feige.v2.commerce.application.ErrandApplicationService.AdminListFilter;
import com.feige.v2.commerce.application.ErrandContactService;
import com.feige.v2.commerce.application.ErrandEvidenceService;
import com.feige.v2.commerce.application.ErrandLocationService;
import com.feige.v2.commerce.application.ErrandReceiptCodeService;
import com.feige.v2.commerce.domain.errand.ErrandAutoCompletionBlockReason;
import com.feige.v2.commerce.domain.errand.ErrandCompletionMethod;
import com.feige.v2.commerce.domain.errand.ErrandEvidence;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.ErrandRiskLevel;
import com.feige.v2.commerce.domain.errand.RiderQualification;
import com.feige.v2.commerce.domain.support.MinuteOfDayWindow;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台跑腿工作台（V4）：筛选列表、单单详情、救援队列与两个敏感动作（联系方式查看、收货码重置）。
 *
 * <p>租户口径：<b>一律 {@code actor.tenantId()}</b>——平台管理员本轮也不跨校（工作台按校运营，
 * 跨校稽核走导出与审计通道）；请求体/查询串里的 schoolId 在本控制器没有形参，不存在旁路。
 * 仓储谓词收在 {@link ErrandApplicationService} 的读用例里，交付层只透传筛选值并拒绝词表外的取值。
 *
 * <p>两个敏感动作的共同约束：能力（管理角色）+ 理由 + 审批引用（重置必带）+ {@code operation_audit}
 * 一行。联系方式查看的响应里是解密后的手机号——它只进响应体，绝不写日志、不进审计摘要、
 * 不进错误信息；收货码相关端点永不返回哈希/密文/明文（重置只回执"已重置"，详情只有计数事实——
 * 该投影在应用服务层就已经剥离了哈希与密文）。
 */
@RestController
@RequestMapping("/api/v2/admin/errand")
public class V2AdminErrandController {

    private static final int MAX_PAGE_SIZE = 100;

    private final ErrandApplicationService errands;
    private final ErrandEvidenceService evidence;
    private final ErrandLocationService locations;
    private final ErrandContactService contacts;
    private final ErrandReceiptCodeService receiptCodes;
    private final com.feige.v2.commerce.application.ErrandFulfillmentConfigService configs;
    private final com.feige.v2.commerce.application.ErrandSlaTaskService slaTasks;
    private final AdminAuditService adminAudit;
    private final TimeProvider time;
    private final WalletApplicationService wallets;
    private final com.feige.v2.content.port.AuthorQueryPort authors;
    /** P0-1：骑手审批/停用的应用入口（供给侧此前完全不通：骑手永远停在 PENDING）。 */
    private final com.feige.v2.commerce.application.RiderApplicationService riders;
    /** S1：证件照片签名 URL 签发（管理端审核预览，不限 APPROVED 但拒绝已删除）。 */
    private final MediaApplicationService mediaLibrary;

    public V2AdminErrandController(ErrandApplicationService errands,
                                   ErrandEvidenceService evidence,
                                   ErrandLocationService locations,
                                   ErrandContactService contacts,
                                   ErrandReceiptCodeService receiptCodes,
                                   com.feige.v2.commerce.application.ErrandFulfillmentConfigService configs,
                                   com.feige.v2.commerce.application.ErrandSlaTaskService slaTasks,
                                   AdminAuditService adminAudit,
                                   TimeProvider time,
                                   WalletApplicationService wallets,
                                   com.feige.v2.content.port.AuthorQueryPort authors,
                                   com.feige.v2.commerce.application.RiderApplicationService riders,
                                   MediaApplicationService mediaLibrary) {
        this.errands = Objects.requireNonNull(errands, "errands");
        this.evidence = Objects.requireNonNull(evidence, "evidence");
        this.locations = Objects.requireNonNull(locations, "locations");
        this.contacts = Objects.requireNonNull(contacts, "contacts");
        this.receiptCodes = Objects.requireNonNull(receiptCodes, "receiptCodes");
        this.configs = Objects.requireNonNull(configs, "configs");
        this.slaTasks = Objects.requireNonNull(slaTasks, "slaTasks");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
        this.time = Objects.requireNonNull(time, "time");
        this.wallets = Objects.requireNonNull(wallets, "wallets");
        this.authors = Objects.requireNonNull(authors, "authors");
        this.riders = Objects.requireNonNull(riders, "riders");
        this.mediaLibrary = Objects.requireNonNull(mediaLibrary, "mediaLibrary");
    }

    // ------------------------------------------------------------------ 列表与详情

    /** 后台跑腿订单筛选列表：租户谓词必进 SQL，词表外的筛选值当场 400。 */
    @GetMapping("/orders")
    public AdminErrandOrderPage listAdminErrandOrders(@RequestParam(required = false) String state,
                                                      @RequestParam(required = false) String blockReason,
                                                      @RequestParam(required = false) String riskLevel,
                                                      @RequestParam(required = false) Boolean disputeOpen,
                                                      @RequestParam(required = false) Boolean pendingConfirmation,
                                                      @RequestParam(required = false) String cursor,
                                                      @RequestParam(defaultValue = "20") int limit,
                                                      HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        requirePageSize(limit);
        // 本轮口径：平台管理员也不跨校——租户谓词只取当前安全租户，viewScope 不参与（见类注释）。
        CursorPage<ErrandOrder> page = errands.adminPage(actor.tenantId(),
                new AdminListFilter(requireEnum("state", state, ErrandOrderState.class),
                        requireEnum("blockReason", blockReason, ErrandAutoCompletionBlockReason.class),
                        requireEnum("riskLevel", riskLevel, ErrandRiskLevel.class),
                        disputeOpen, pendingConfirmation, time.now()),
                requireCursor(cursor), limit);
        return new AdminErrandOrderPage(page.items().stream().map(V2AdminErrandController::rowOf).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 管理端骑手列表（{@code GET /api/v2/admin/errand/riders}）：本校全部骑手档案行，
     * 携带派生生命周期、资质等级与钱包可用余额（{@code wallet_account} 投影，无钱包读模型
     * 时余额两列缺省——首笔资金事实才建档，不为列表顺手开户）。展示半区（句柄）按行组装；
     * 点击身份查完整跑腿档案（查看即审计）走 {@code GET /admin/users/{id}/errand-profile}。
     */
    @GetMapping("/riders")
    public AdminRiderPage listAdminRiders(@RequestParam(required = false) String state,
                                          @RequestParam(required = false) String cursor,
                                          @RequestParam(defaultValue = "20") int limit,
                                          HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        requirePageSize(limit);
        // state 是可选筛选：缺省 = 不过滤（仓储里派生态的 SQL 翻译对 null 直通）。
        // 值域走登记表而不是就地枚举类：与其余 subject 同一道闸，"哪些值能筛"只有一个出处
        // （RIDER_STATE 由 RiderProfile.State.values() 派生，所以接受的取值集合与改前逐字相同）。
        String normalizedState = AdminStateVocabulary.requireState("riders", state);
        RiderProfile.State stateFilter = normalizedState == null ? null : RiderProfile.State.valueOf(normalizedState);
        CursorPage<RiderProfile> page = errands.ridersForAdmin(actor.tenantId(),
                stateFilter, requireCursor(cursor), limit);
        List<AdminRiderRow> items = page.items().stream()
                .map(profile -> riderRowOf(profile, actor.tenantId()))
                .toList();
        return new AdminRiderPage(items, page.nextCursor(), page.hasMore());
    }

    // ------------------------------------------------------------------ P0-1 骑手审批 / 停用

    /**
     * 审批骑手资质（P0-1）：落 {@code approved_at}/{@code approved_by}，派生态 {@code PENDING → ACTIVE}。
     *
     * <p>此前 {@code approved_at} 在库里的唯一写入点是建档，且恒为 {@code NULL}，于是
     * <b>骑手永远停在 PENDING、永远接不了单</b>——这是跑腿供给侧断链的最后一环。
     * 重复审批由仓储谓词（{@code approved_at IS NULL}）挡住，这里翻成 409：
     * 把"已审批"报成"审批成功"会让审计记下一次从未发生的审批。
     */
    @PostMapping("/riders/{id}/approve")
    public AdminActionReceipt approveErrandRider(@PathVariable String id,
                                                 @RequestBody @Valid RiderApprovalRequest body,
                                                 HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId riderId = requireId(id);
        String approvalRef = requireApprovalRef(body.approvalId());
        riders.approve(admin, riderId, TraceIdFilter.of(request));
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_RIDER_APPROVE,
                "rider_profile", riderId, body.reason(), approvalRef, null,
                "approved_by=" + admin.actorId().value(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(riderId.value(), "ERRAND_RIDER_APPROVE",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", riderId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()),
                "骑手已审批，可接单", entry.occurredAt());
    }

    /**
     * 调整骑手资质等级（P1-13）：{@code BASIC(1) → VERIFIED(2) → PRO(3)}，与订单
     * {@code requiredRiderTier} 同一尺度；降级同样走这里。
     *
     * <p>在此之前 {@code qualification_level} 在生产链路上只有建档一个写入点且恒为 {@code BASIC}，
     * 于是每一名骑手的资质永远是 1、任何 {@code requiredRiderTier >= 2} 的订单永久无人可接，
     * 而发布者只看到"没人接我的单"——本端点是那个必然失败区间的出口。
     * 只作用于已审批档案（用例与仓储谓词同一口径），重复同级调整是空操作而不是报错。
     */
    @PostMapping("/riders/{id}/qualification")
    public AdminActionReceipt setErrandRiderQualification(@PathVariable String id,
                                                         @RequestBody @Valid RiderQualificationRequest body,
                                                         HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId riderId = requireId(id);
        String approvalRef = requireApprovalRef(body.approvalId());
        riders.setQualification(admin, riderId, body.level());
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_RIDER_QUALIFY,
                "rider_profile", riderId, body.reason(), approvalRef, null,
                "qualification_level=" + body.level().name(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(riderId.value(), "ERRAND_RIDER_QUALIFY",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", riderId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()),
                "骑手资质等级已调整为 " + body.level().name(), entry.occurredAt());
    }

    /**
     * 配置骑手可服务时段（P3-29）。两端分钟皆空 = 不限制（也是取消限制的唯一入口）。
     *
     * <p>口径与校园区域闸<b>同一把尺子</b>：{@code MinuteOfDayWindow}——当日分钟 0~1439、
     * 半开 {@code [from, to)}、{@code from > to} 跨零点、两端皆空不限制。契约用整数分钟而不是
     * "HH:mm" 串，与 {@code ErrandZoneUpsertRequest.openMinute/closeMinute} 同形：
     * 两处窗口同一条时间轴、同一种序列化，运维才不会在一个页面上学会两套配法。
     *
     * <p>{@code active_from}/{@code active_to} 在此之前<b>零写入口</b>：恒 NULL ⇒ 时段判定恒真、
     * {@code OUT_OF_SERVICE_WINDOW} 是死决策码。只开写入不改判定语义，等于把"永关窗口"
     * 从 SQL 里搬进 API，所以零宽窗口（{@code from == to}）在用例里直接 400。
     */
    @PostMapping("/riders/{id}/service-window")
    public AdminActionReceipt setErrandRiderServiceWindow(@PathVariable String id,
                                                          @RequestBody @Valid RiderServiceWindowRequest body,
                                                          HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId riderId = requireId(id);
        String approvalRef = requireApprovalRef(body.approvalId());
        LocalTime from = minuteOfDay(body.activeFromMinute(), "activeFromMinute");
        LocalTime to = minuteOfDay(body.activeToMinute(), "activeToMinute");
        riders.setServiceWindow(admin, riderId, from, to);
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_RIDER_SERVICE_WINDOW,
                "rider_profile", riderId, body.reason(), approvalRef, null,
                "service_window=" + MinuteOfDayWindow.of(from, to),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(riderId.value(), "ERRAND_RIDER_SERVICE_WINDOW",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", riderId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()),
                "骑手可服务时段已配置为 " + MinuteOfDayWindow.of(from, to), entry.occurredAt());
    }

    /**
     * 配置骑手可服务校园区域（P3-29）。{@code allowedZone} 缺席或空 = 取消限制。
     *
     * <p>这一列此前<b>零写入口 + 零判定读者</b>："骑手可服务校园"这个限制根本没有实现。
     * 读侧在 {@code RiderEligibilityPort#evaluate}（非空时要求订单校园存在一条同名且当前开放的
     * 可服务区域）。区域名必须在<b>本租户</b>已存在（用例 fail-fast 400）：写错一个字的后果是
     * 骑手永远接不了任何一单，而骑手侧只会看到"区域不含本单校园"——无法自证的故障必须在写入侧拦住。
     */
    @PostMapping("/riders/{id}/service-zone")
    public AdminActionReceipt setErrandRiderServiceZone(@PathVariable String id,
                                                        @RequestBody @Valid RiderServiceZoneRequest body,
                                                        HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId riderId = requireId(id);
        String approvalRef = requireApprovalRef(body.approvalId());
        riders.setAllowedZone(admin, riderId, body.allowedZone());
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_RIDER_SERVICE_ZONE,
                "rider_profile", riderId, body.reason(), approvalRef, null,
                "allowed_zone=" + (body.allowedZone() == null || body.allowedZone().isBlank() ? "UNRESTRICTED"
                        : body.allowedZone().trim()),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(riderId.value(), "ERRAND_RIDER_SERVICE_ZONE",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", riderId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()),
                "骑手可服务区域已配置为 " + (body.allowedZone() == null || body.allowedZone().isBlank() ? "不限制"
                        : body.allowedZone().trim()), entry.occurredAt());
    }

    /**
     * 停用 / 解除停用骑手（P0-1）：{@code suspendedUntil} 为空即解除停用。
     *
     * <p>停用只能作用于已审批档案（仓储谓词与用例前置同一规则），待审档案直接 409 提示先审批。
     */
    @PostMapping("/riders/{id}/suspend")
    public AdminActionReceipt suspendErrandRider(@PathVariable String id,
                                                 @RequestBody @Valid RiderSuspensionRequest body,
                                                 HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId riderId = requireId(id);
        String approvalRef = requireApprovalRef(body.approvalId());
        // 时间由 Jackson 按 RFC3339 直解（与 ErrandSlaTaskCreateRequest.dueAt 同一口径）；
        // null / 缺席 = 解除停用，不另设"解除"端点——两个端点会各自演化出一半的语义。
        Instant until = body.suspendedUntil();
        riders.suspend(admin, riderId, until);
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_RIDER_SUSPEND,
                "rider_profile", riderId, body.reason(), approvalRef, null,
                until == null ? "action=UNSUSPEND" : "action=SUSPEND until=" + until,
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(riderId.value(), "ERRAND_RIDER_SUSPEND",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", riderId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()),
                until == null ? "已解除停用，骑手恢复可接单" : "已停用至 " + until, entry.occurredAt());
    }

    /**
     * 驳回骑手（P0-1）：驳回只能作用于待审档案（仓储谓词 {@code approved_at IS NULL AND denied_at IS NULL} 与用例前置同一规则）。
     * 已审批档案直接 409 提示先停用/撤销；已驳回档案幂等返回 DENIED（不重复落审计——{@code setDenial} 谓词已拦）。
     */
    @PostMapping("/riders/{id}/deny")
    public AdminActionReceipt denyErrandRider(@PathVariable String id,
                                              @RequestBody @Valid RiderDenialRequest body,
                                              HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId riderId = requireId(id);
        String approvalRef = requireApprovalRef(body.approvalId());
        riders.deny(admin, riderId, body.reason(), TraceIdFilter.of(request));
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_RIDER_DENY,
                "rider_profile", riderId, body.reason(), approvalRef, null,
                "denied_by=" + admin.actorId().value(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(riderId.value(), "ERRAND_RIDER_DENY",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", riderId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()),
                "已驳回，骑手可补件后重新提交审核", entry.occurredAt());
    }

    // ------------------------------------------------------------------ S1：证件照片

    /**
     * 管理端查看某骑手的全部证件照片（契约 {@code GET /api/v2/admin/errand/riders/{id}/documents}）。
     *
     * <p>S1：此前全仓库没有任何管理端接口返回 errand_rider_document 的记录，管理员审批是"盲审"。
     * 本端点返回每张证件的 doc_type + mediaId + 短时效签名 URL（走 issueAdminAuditUrl，
     * 待审/已拒/隔离的媒体在审核语境下可看，已删除仍 404/409）。每次查看写 operation_audit
     * （动作码 ERRAND_RIDER_DOCUMENTS_VIEW）——证件照含 PII，管理员看了必须留痕。
     */
    @GetMapping("/riders/{id}/documents")
    public AdminRiderDocumentsView riderDocuments(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        PublicId riderId = requireId(id);
        String traceId = TraceIdFilter.of(request);
        List<RiderDocument> docs = riders.adminDocuments(admin, riderId);
        List<AdminRiderDocumentView> items = new ArrayList<>(docs.size());
        for (RiderDocument doc : docs) {
            String url = null;
            Instant expiresAt = null;
            String mediaState = null;
            try {
                MediaApplicationService.AuditPreview preview = mediaLibrary.issueAdminAuditUrl(admin, doc.mediaId());
                url = preview.signed().url();
                expiresAt = preview.signed().expiresAt();
                mediaState = preview.moderationState();
            } catch (V2Exception ex) {
                // 媒体已删除/回收：证件行仍展示（doc_type + mediaId + state），只是没有可签发的 URL。
            }
            // docType/moderationState 不走过闸 requireEmitted：本响应是数组内层 schema，
            // 门禁的契约枚举格扫描不递归进 documents[]，但值在域层（RiderDocument.Type）
            // 与媒体上下文（issueAdminAuditUrl 返回受控态）已被约束。
            items.add(new AdminRiderDocumentView(
                    doc.type().name(),
                    doc.mediaId().value(), doc.state().name(), url, expiresAt, mediaState,
                    doc.submittedAt(), doc.updatedAt()));
        }
        adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_RIDER_DOCUMENTS_VIEW,
                "rider_profile", riderId, "查看骑手证件照片（" + items.size() + " 张）", null, null,
                "count=" + items.size(), V2AdminRequests.clientIp(request), traceId);
        return new AdminRiderDocumentsView(riderId.value(), items);
    }

    public record AdminRiderDocumentsView(String riderId, List<AdminRiderDocumentView> documents) {
    }

    public record AdminRiderDocumentView(String docType, String mediaId, String state, String url,
                                         Instant expiresAt, String moderationState,
                                         Instant uploadedAt, Instant updatedAt) {
    }

    private AdminRiderRow riderRowOf(RiderProfile profile, long tenantId) {
        String handle = authors.findAuthor(profile.riderId())
                .map(AuthorSnapshot::handle).orElse(null);
        Long walletAvailableMinor = null;
        String currency = null;
        try {
            WalletAccount wallet = wallets.walletOf(tenantId, profile.riderId());
            walletAvailableMinor = wallet.available().minor();
            currency = wallet.currency();
        } catch (V2Exception ex) {
            // 无钱包读模型 = 首笔资金事实还没发生：余额两列缺省，不是一格"暂时为空的值"。
        }
        // 出参枚举格过词表闸（H 段口径）：必发格域外 500、可选格域外省略。
        // 闸调用必须长在构造实参里——先算后传的写法门禁无法证明值真进了这一次构造。
        return new AdminRiderRow(profile.riderId().uuid(), handle,
                AdminStateVocabulary.requireEmitted("AdminRiderRow.state",
                        profile.stateAt(time.now()).name(), profile.riderId()),
                profile.qualification() == null ? null
                        : AdminStateVocabulary.emitOrOmit("AdminRiderRow.qualificationLevel",
                                profile.qualification().level() == null ? null : profile.qualification().level().name()),
                profile.qualification() != null ? profile.qualification().suspendedUntil() : null,
                walletAvailableMinor, currency,
                // P3-29 平台半区三列：写入口开了（service-window / service-zone 两个端点），
                // 这里必须让管理端**看得见当前配置**——"无法自证的故障"的另一半是运维看不到现状。
                minuteOfDayOf(profile.qualification() == null ? null : profile.qualification().activeFrom()),
                minuteOfDayOf(profile.qualification() == null ? null : profile.qualification().activeTo()),
                profile.qualification() == null ? null : profile.qualification().allowedZone());
    }

    /** 当日分钟序列化：NULL 保持缺席（契约里两列均可省）。秒/纳秒在写入侧已被 400 拦掉。 */
    private static Integer minuteOfDayOf(LocalTime at) {
        return at == null ? null : at.getHour() * 60 + at.getMinute();
    }

    /** 契约分钟 → 当日时刻；NULL = 不限制的一端。越界在参数绑定阶段就是 400（@Min/@Max）。 */
    private static LocalTime minuteOfDay(Integer minute, String field) {
        return minute == null ? null : LocalTime.ofSecondOfDay(minute * 60L);
    }

    /** 救援队列：本校被阻断自动完结的订单，按自动完结截止升序（NULL 最后），复用列表行形状。 */
    @GetMapping("/rescue-queue")
    public AdminErrandOrderPage listErrandRescueQueue(@RequestParam(required = false) String blockReason,
                                                      @RequestParam(required = false) String cursor,
                                                      @RequestParam(defaultValue = "20") int limit,
                                                      HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        requirePageSize(limit);
        CursorPage<ErrandOrder> page = errands.rescueQueue(actor.tenantId(),
                requireEnum("blockReason", blockReason, ErrandAutoCompletionBlockReason.class), cursor,
                limit);
        return new AdminErrandOrderPage(page.items().stream().map(V2AdminErrandController::rowOf).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 单单详情：行事实 + 证据全量 + 争议明细 + 定位摘要 + 手机号窗口 + 收货码计数。 */
    @GetMapping("/orders/{id}")
    public AdminErrandOrderDetail getAdminErrandOrder(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        long tenantId = admin.tenantId();
        PublicId orderId = requireId(id);
        ErrandOrder order = errands.orderForAdmin(tenantId, orderId);

        List<AdminEvidenceItem> evidenceItems = evidence.allEvidence(tenantId, orderId).stream()
                .map(V2AdminErrandController::evidenceItemOf)
                .toList();
        // 待确认期异议与售后争议是两条独立明细行（UNIQUE order_id+kind），取存在的那个；无行按镜像 NONE。
        AdminDisputeDetail detail = errands.adminDispute(tenantId, orderId).orElse(null);
        AdminDisputeView dispute = disputeOf(order, detail);
        // summary 的资格检查是"参与方或管理员"；管理员身份 + 同租户谓词由 actor 自身满足。
        ErrandLocationService.LocationSummary location = locations.summary(tenantId, orderId, admin);
        var phoneWindow = errands.phoneWindow(tenantId, orderId)
                .map(window -> new AdminPhoneWindowView(window.visibleUntil(), window.hiddenReason()))
                .orElse(null);
        // 只取计数与锁定事实：哈希/密文在应用服务投影上就不存在。
        var receipt = errands.receiptStatus(tenantId, orderId)
                .map(code -> new AdminReceiptView(code.attempts(), code.maxAttempts(), code.lockedUntil(),
                        code.resetCount()))
                .orElse(null);
        return new AdminErrandOrderDetail(order.orderId().uuid(), order.orderNo(),
                order.orderState().name(), completionMethodOf(order), order.blockReason().name(),
                order.riskLevel().name(), order.dispute().status().name(), order.autoCompleteDeadlineAt(),
                order.deliveredAt(), order.completedAt(), order.publisherId().uuid(),
                order.riderId() == null ? null : order.riderId().uuid(), order.fee().minor(),
                order.fee().currency(), order.closeKind() == null ? null : order.closeKind().name(),
                order.createdAt(), order.version(),
                evidenceItems, dispute, new AdminLocationView(location.status(), location.anomalyReason(),
                location.displayLatitude(), location.displayLongitude(), location.lastReportAt(),
                location.firstCapturedAt(), location.retentionExpiresAt(), location.consented()),
                phoneWindow, receipt,
                order.pickUpPoint(), order.deliverToPoint(),
                // 值域登记在 Row 格坐标（Detail allOf 复用 AdminErrandOrderRow 的字段集）
                AdminStateVocabulary.emitOrOmit("AdminErrandOrderRow.itemType",
                        order.itemType() == null ? null : order.itemType()),
                order.itemDescription(), order.itemValueMinor(), order.serviceWindowEnd());
    }

    // ------------------------------------------------------------------ 敏感动作

    /** 管理员敏感查看联系方式：理由必填，一行 {@code operation_audit}，回执带 auditLogId。 */
    @PostMapping("/orders/{id}/contact")
    public AdminContactView viewAdminErrandContact(@PathVariable String id,
                                                   @RequestBody @Valid AdminContactRequest body,
                                                   HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        long tenantId = admin.tenantId();
        PublicId orderId = requireId(id);
        // 敏感读取在前、审计紧随其后；手机号只存在于 view 与响应体，不进审计摘要。
        ErrandContactService.ContactView view = contacts.adminContactView(tenantId, orderId, body.userId(),
                admin);
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_CONTACT_VIEW,
                "errand_order", orderId, body.reason(),
                body.approvalId() == null ? null : body.approvalId().value(), null,
                "contactView targetUser=" + body.userId().value(), V2AdminRequests.clientIp(request),
                TraceIdFilter.of(request));
        return new AdminContactView(view.phone(), view.masked(), view.hidden(), entry.id().value(),
                entry.occurredAt());
    }

    /** 管理员重置收货码：旧码作废、新明文只经发布者端点可见；审批引用与审计强制。 */
    @PostMapping("/orders/{id}/receipt-code/reset")
    public ResetReceipt resetErrandReceiptCode(@PathVariable String id,
                                               @RequestBody @Valid ReceiptResetRequest body,
                                               HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotencyKey(request);
        long tenantId = admin.tenantId();
        PublicId orderId = requireId(id);
        String approvalRef = requireApprovalRef(body.approvalId());
        receiptCodes.adminReset(tenantId, orderId);
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.RECEIPT_CODE_RESET,
                "errand_order", orderId, body.reason(), approvalRef, null, "receiptCode=RESET",
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new ResetReceipt(orderId.value(), "RECEIPT_CODE_RESET",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", orderId),
                entry.id().value(),
                V2Wire.tenant(tenantId), "收货码已重置，新码仅下单用户可见", entry.occurredAt());
    }

    // ------------------------------------------------------------------ 契约形状（请求）

    /** 契约 {@code AdminErrandContactRequest}。理由下限与 {@code AdminAuditService.REASON_MINIMUM} 同源。 */
    public record AdminContactRequest(@NotNull PublicId userId,
                                      @NotBlank @Size(min = 2, max = 200) String reason,
                                      PublicId approvalId) {
    }

    /** 契约 {@code AdminErrandReceiptResetRequest}。 */
    public record ReceiptResetRequest(@NotBlank @Size(min = 2, max = 500) String reason,
                                      PublicId approvalId) {
    }

    // ------------------------------------------------------------------ 契约形状（响应）

    /** 契约 {@code AdminErrandOrderPage}。 */
    public record AdminErrandOrderPage(List<AdminErrandOrderRow> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code AdminRiderPage}：骑手列表分页（keyset 游标，{@code account_id} 稳定序）。 */
    public record AdminRiderPage(List<AdminRiderRow> items, String nextCursor, boolean hasMore) {
    }

    /**
     * 契约 {@code AdminRiderRow}：骑手列表行。金额一律 *Minor 整数 + currency；
     * 余额两列在无钱包读模型时缺省（首笔资金事实才建档）。suspendedUntil 仅 SUSPENDED
     * 且有期限时携带。handle 缺席 = 无作者快照。
     *
     * <p>serviceWindowFromMinute/To 与 allowedZone 是 P3-29 补上的平台半区可见性：
     * 两个写端点（service-window / service-zone）配下去的值必须能在这里读回来，
     * 否则"骑手接不了单"在管理端没有任何可核对的现状。
     */
    public record AdminRiderRow(UUID userId, String handle, String state, String qualificationLevel,
                                java.time.Instant suspendedUntil, Long walletAvailableMinor, String currency,
                                Integer serviceWindowFromMinute, Integer serviceWindowToMinute,
                                String allowedZone) {
    }

    /** 契约 {@code AdminErrandOrderRow}（列表/救援队列共用）。标识与金额均为原始标量。 */
    public record AdminErrandOrderRow(UUID id, String orderNo, String state, String completionMethod,
                                      String blockReason, String riskLevel, String disputeStatus,
                                      Instant autoCompleteDeadlineAt, Instant deliveredAt, Instant completedAt,
                                      UUID publisherId, UUID riderId, Long rewardAmountMinor, String currency,
                                      String closeKind, Instant createdAt, long version,
                                      String pickupPoint, String deliverToPoint, String itemType) {
    }

    /** 契约 {@code AdminErrandOrderDetail}：行全字段 + 五段事实 + V74 物品事实（详情全量）。 */
    public record AdminErrandOrderDetail(UUID id, String orderNo, String state, String completionMethod,
                                         String blockReason, String riskLevel, String disputeStatus,
                                         Instant autoCompleteDeadlineAt, Instant deliveredAt, Instant completedAt,
                                         UUID publisherId, UUID riderId, Long rewardAmountMinor, String currency,
                                         String closeKind, Instant createdAt, long version,
                                         List<AdminEvidenceItem> evidence, AdminDisputeView dispute,
                                         AdminLocationView location, AdminPhoneWindowView phoneWindow,
                                         AdminReceiptView receipt,
                                         String pickupPoint, String deliverToPoint, String itemType,
                                         String itemDescription, Long itemValueMinor, Instant serviceWindowEnd) {
    }

    /** 契约 {@code AdminErrandEvidenceItem}：管理员可见全量（含拒绝原因与上传人）。 */
    public record AdminEvidenceItem(UUID evidenceId, String stage, UUID mediaId, String status,
                                    String rejectReason, UUID uploadedBy, Instant capturedAt,
                                    Instant createdAt) {
    }

    /** 契约 {@code AdminErrandDispute}：{@code kind/status} 恒在，其余随事实存在。 */
    public record AdminDisputeView(String kind, String status, String category, String description,
                                   String resolution, Instant openedAt, Instant resolvedAt, UUID resolvedBy) {
    }

    /** 契约 {@code AdminErrandLocationSummary}：展示精度坐标，精确坐标不出服务端。 */
    public record AdminLocationView(String status, String anomalyReason, Double displayLatitude,
                                    Double displayLongitude, Instant lastReportAt, Instant firstCapturedAt,
                                    Instant retentionExpiresAt, boolean consented) {
    }

    /** 契约 {@code AdminErrandPhoneWindow}。 */
    public record AdminPhoneWindowView(Instant visibleUntil, String hiddenReason) {
    }

    /** 契约 {@code AdminErrandReceiptStatus}：只有计数/锁定事实，永不携带哈希或密文。 */
    public record AdminReceiptView(int attempts, int maxAttempts, Instant lockedUntil, int resetCount) {
    }

    /** 契约 {@code AdminContactView}：手机号只在此响应体出现一次。 */
    public record AdminContactView(String phone, boolean masked, boolean hidden, String auditLogId,
                                   Instant occurredAt) {
    }

    /** 契约 {@code AdminErrandReceiptResetReceipt}（沿用管理端强操作回执形状）。 */
    public record ResetReceipt(String receiptId, String action, String state, String auditLogId, String tenantId,
                               String message, Instant occurredAt) {
    }

    // ------------------------------------------------------------------ 映射

    /** 行投影（列表/救援队列/用户档案投影共用）；包内可见供档案控制器复用同一套出参闸。 */
    static AdminErrandOrderRow rowOf(ErrandOrder order) {
        // 出参枚举格全部过词表闸：必发格域外 500、可选格域外省略（AdminStateVocabulary H 段口径）。
        // 闸调用必须长在构造实参里——先算后传的写法门禁无法证明值真进了这一次构造（探针 w1-probe-75c 口径）。
        return new AdminErrandOrderRow(order.orderId().uuid(), order.orderNo(),
                AdminStateVocabulary.requireEmitted("AdminErrandOrderRow.state",
                        order.orderState().name(), order.orderId()),
                AdminStateVocabulary.emitOrOmit("AdminErrandOrderRow.completionMethod",
                        completionMethodOf(order)),
                AdminStateVocabulary.requireEmitted("AdminErrandOrderRow.blockReason",
                        order.blockReason().name(), order.orderId()),
                AdminStateVocabulary.requireEmitted("AdminErrandOrderRow.riskLevel",
                        order.riskLevel().name(), order.orderId()),
                AdminStateVocabulary.requireEmitted("AdminErrandOrderRow.disputeStatus",
                        order.dispute().status().name(), order.orderId()),
                order.autoCompleteDeadlineAt(), order.deliveredAt(),
                order.completedAt(), order.publisherId().uuid(),
                order.riderId() == null ? null : order.riderId().uuid(), order.fee().minor(),
                order.fee().currency(),
                AdminStateVocabulary.emitOrOmit("AdminErrandOrderRow.closeKind",
                        order.closeKind() == null ? null : order.closeKind().name()),
                order.createdAt(), order.version(),
                order.pickUpPoint(), order.deliverToPoint(),
                AdminStateVocabulary.emitOrOmit("AdminErrandOrderRow.itemType",
                        order.itemType() == null ? null : order.itemType()));
    }

    /** 完成方式取权威完成事实；未完成整格省略（镜像列只用于 SQL 筛选）。 */
    private static String completionMethodOf(ErrandOrder order) {
        return order.completion() == null ? null : order.completion().method().name();
    }

    private static AdminEvidenceItem evidenceItemOf(ErrandEvidence item) {
        return new AdminEvidenceItem(item.id().uuid(), item.stage().name(), item.mediaId().uuid(),
                item.status().name(), item.rejectReason(), item.uploadedBy().uuid(), item.capturedAt(),
                item.createdAt());
    }

    /** 无争议明细行时按订单镜像下发 {@code NONE} 空事实，保持 {@code status} 恒在。 */
    private static AdminDisputeView disputeOf(ErrandOrder order, AdminDisputeDetail detail) {
        if (detail == null) {
            return new AdminDisputeView(null, order.dispute().status().name(), null, null, null, null, null,
                    null);
        }
        ErrandOrder.Dispute dispute = detail.dispute();
        return new AdminDisputeView(detail.kind(), dispute.status().name(), dispute.category(),
                dispute.description(), dispute.resolution(), dispute.openedAt(), dispute.resolvedAt(),
                detail.resolvedBy() == null ? null : detail.resolvedBy().uuid());
    }

    // ------------------------------------------------------------------ 私有

    /** 词表参数收口：给值就必须是领域词表内的 {@code name()}，空白按"未筛选"处理。 */
    private static <T extends Enum<T>> String requireEnum(String name, String raw, Class<T> type) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(type, raw.trim()).name();
        } catch (IllegalArgumentException unknown) {
            throw ErrorCode.VALIDATION_FAILED.of(name + " 取值非法: " + raw);
        }
    }

    private static void requirePageSize(int limit) {
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须落在 1~" + MAX_PAGE_SIZE + "，收到 " + limit);
        }
    }

    private static String requireCursor(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的游标");
        }
        return raw;
    }

    private static void requireIdempotencyKey(HttpServletRequest request) {
        if (V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of("管理端跑腿写操作必须携带 Idempotency-Key 头");
        }
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    private static String requireApprovalRef(PublicId approvalId) {
        if (approvalId == null) {
            throw ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of(
                    "重置收货码必须携带审批单 approvalId，二次确认缺位不得执行");
        }
        return approvalId.value();
    }
    // ------------------------------------------------------------------ 配置中心（E08）

    /** 契约 {@code ErrandFulfillmentConfigView}（payload 十二格平铺自 {@code ConfigPayload}）。 */
    public record ErrandFulfillmentConfigView(java.util.UUID id, int version, String status, ErrandFulfillmentConfigPayload payload,
                                   String changeReason, java.util.UUID createdBy, java.util.UUID approvedBy,
                                   String checksum, Instant createdAt, Instant publishedAt) {
    }

    /** 契约 {@code ErrandFulfillmentConfigPayload}。 */
    public record ErrandFulfillmentConfigPayload(String pickupEvidenceReq, int pickupEvidenceMin, int pickupEvidenceMax,
                                    String deliveryEvidenceReq, int deliveryEvidenceMin, int deliveryEvidenceMax,
                                    int phoneVisibleMinutes, int autoCompleteHours, int receiptCodeMaxAttempts,
                                    int evidenceRetentionDays, int postSaleWindowDays, boolean riskExempt) {
    }

    /** 契约 {@code ErrandConfigBoard}：有界集合（当前发布 + 草稿 + 历史），不是游标分页。 */
    public record ErrandConfigBoard(ErrandFulfillmentConfigView published, List<ErrandFulfillmentConfigView> drafts,
                                    List<ErrandFulfillmentConfigView> history) {
    }

    /** 配置看板：当前发布 + 草稿 + 版本历史（最近 50）。 */
    @GetMapping("/config")
    public ErrandConfigBoard getErrandConfig(HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        long tenantId = admin.tenantId();
        return new ErrandConfigBoard(configs.published(tenantId).map(V2AdminErrandController::configViewOf)
                .orElse(null),
                configs.drafts(tenantId).stream().map(V2AdminErrandController::configViewOf).toList(),
                configs.history(tenantId).stream().map(V2AdminErrandController::configViewOf).toList());
    }

    /** 新建配置草稿：payload 依赖规则由服务层经 ErrandFulfillmentPolicy 构造校验兜底（422）。 */
    @PostMapping("/config/drafts")
    @ResponseStatus(HttpStatus.CREATED)
    public ErrandFulfillmentConfigView createErrandConfigDraft(@RequestBody @Valid ErrandConfigDraftRequest body,
                                                    HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        var view = configs.draft(admin.tenantId(), payloadOf(body), body.changeReason().trim(), admin.actorId(),
                TraceIdFilter.of(request));
        return configViewOf(view);
    }

    /** 发布草稿：分配新版本号；旧发布行退位 SUPERSEDED；CONFIG_PUBLISH 审计。 */
    @PostMapping("/config/drafts/{id}/publish")
    @ResponseStatus(HttpStatus.CREATED)
    public ErrandFulfillmentConfigView publishErrandConfig(@PathVariable String id,
                                                @RequestBody @Valid ErrandConfigPublishRequest body,
                                                HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId draftId = requireId(id);
        var view = configs.publish(admin.tenantId(), draftId, admin.actorId(), TraceIdFilter.of(request));
        adminAudit.record(admin, AdminAuditService.SensitiveAction.CONFIG_PUBLISH, "errand_fulfillment_config",
                draftId, "发布履约配置 v" + view.version(), body.approvalId().value(), null,
                "checksum=" + view.checksum(), V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return configViewOf(view);
    }

    /** 回滚 = 以历史 payload 发布新版本（不改写旧行）；CONFIG_ROLLBACK 审计。 */
    @PostMapping("/config/rollback")
    @ResponseStatus(HttpStatus.CREATED)
    public ErrandFulfillmentConfigView rollbackErrandConfig(@RequestBody @Valid ErrandConfigRollbackRequest body,
                                                 HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        var view = configs.rollback(admin.tenantId(), body.toVersion(), body.changeReason().trim(),
                admin.actorId(), TraceIdFilter.of(request));
        adminAudit.record(admin, AdminAuditService.SensitiveAction.CONFIG_ROLLBACK,
                "errand_fulfillment_config", view.id(),
                "回滚到 v" + body.toVersion() + "，发布为 v" + view.version(), body.approvalId().value(), null,
                "checksum=" + view.checksum(), V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return configViewOf(view);
    }

    /** 契约 {@code ErrandConfigDraftRequest}（payload + changeReason 同层）。 */
    public record ErrandConfigDraftRequest(
            @NotBlank @Pattern(regexp = "REQUIRED|OPTIONAL|DISABLED") String pickupEvidenceReq,
            @NotNull @Min(0) @Max(9) Integer pickupEvidenceMin,
            @NotNull @Min(0) @Max(9) Integer pickupEvidenceMax,
            @NotBlank @Pattern(regexp = "REQUIRED|OPTIONAL|DISABLED") String deliveryEvidenceReq,
            @NotNull @Min(0) @Max(9) Integer deliveryEvidenceMin,
            @NotNull @Min(0) @Max(9) Integer deliveryEvidenceMax,
            @NotNull @Min(0) @Max(1440) Integer phoneVisibleMinutes,
            @NotNull @Min(1) @Max(720) Integer autoCompleteHours,
            @NotNull @Min(3) @Max(10) Integer receiptCodeMaxAttempts,
            @NotNull @Min(1) @Max(3650) Integer evidenceRetentionDays,
            @NotNull @Min(0) @Max(30) Integer postSaleWindowDays,
            @NotNull Boolean riskExempt,
            @NotBlank @Size(min = 2, max = 500) String changeReason) {
    }

    /** 契约 {@code ErrandConfigPublishRequest}。 */
    public record ErrandConfigPublishRequest(@NotNull PublicId approvalId) {
    }

    /** 契约 {@code ErrandConfigRollbackRequest}。 */
    public record ErrandConfigRollbackRequest(@NotNull @Min(1) Integer toVersion,
                                              @NotBlank @Size(min = 2, max = 500) String changeReason,
                                              @NotNull PublicId approvalId) {
    }

    private static com.feige.v2.commerce.application.ErrandFulfillmentConfigService.ConfigPayload payloadOf(
            ErrandConfigDraftRequest body) {
        return new com.feige.v2.commerce.application.ErrandFulfillmentConfigService.ConfigPayload(
                body.pickupEvidenceReq(), body.pickupEvidenceMin(), body.pickupEvidenceMax(),
                body.deliveryEvidenceReq(), body.deliveryEvidenceMin(), body.deliveryEvidenceMax(),
                body.phoneVisibleMinutes(), body.autoCompleteHours(), body.receiptCodeMaxAttempts(),
                body.evidenceRetentionDays(), body.postSaleWindowDays(), body.riskExempt());
    }

    private static ErrandFulfillmentConfigView configViewOf(
            com.feige.v2.commerce.application.ErrandFulfillmentConfigService.ConfigView view) {
        var payload = view.payload();
        // 出参枚举格过词表闸（必发格域外 500）；闸长在构造实参里（H 段探针口径）。
        return new ErrandFulfillmentConfigView(view.id().uuid(), view.version(),
                AdminStateVocabulary.requireEmitted("ErrandFulfillmentConfigView.status", view.status().name(),
                        view.id()),
                new ErrandFulfillmentConfigPayload(
                        AdminStateVocabulary.requireEmitted("ErrandFulfillmentConfigPayload.pickupEvidenceReq",
                                payload.pickupEvidenceReq(), view.id()),
                        payload.pickupEvidenceMin(), payload.pickupEvidenceMax(),
                        AdminStateVocabulary.requireEmitted("ErrandFulfillmentConfigPayload.deliveryEvidenceReq",
                                payload.deliveryEvidenceReq(), view.id()),
                        payload.deliveryEvidenceMin(), payload.deliveryEvidenceMax(),
                        payload.phoneVisibleMinutes(), payload.autoCompleteHours(),
                        payload.receiptCodeMaxAttempts(), payload.evidenceRetentionDays(),
                        payload.postSaleWindowDays(), payload.riskExempt()),
                view.changeReason(), view.createdBy().uuid(),
                view.approvedBy() == null ? null : view.approvedBy().uuid(), view.checksum(), view.createdAt(),
                view.publishedAt());
    }

    private static void requireIdempotency(HttpServletRequest request) {
        if (V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of("配置写操作必须携带 Idempotency-Key 头");
        }
    }

    // ------------------------------------------------------------------ 分层 SLA 救援任务（6.2）

    /**
     * 建救援任务：同单同类型幂等——重复告警原样返回既有 OPEN 任务（deduped=true），
     * 不覆盖别人刚升上去的层级/截止/处理人。
     */
    @PostMapping("/orders/{id}/sla-tasks")
    @ResponseStatus(HttpStatus.CREATED)
    public AdminErrandSlaTaskRow createErrandSlaTask(@PathVariable String id,
                                                     @RequestBody @Valid ErrandSlaTaskCreateRequest body,
                                                     jakarta.servlet.http.HttpServletResponse response,
                                                     HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        var opened = slaTasks.openTask(admin.tenantId(), requireId(id),
                requireEnumValue("kind", body.kind(), com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind.class),
                requireEnumValue("layer", body.layer(), com.feige.v2.commerce.domain.errand.ErrandSlaLayer.class),
                body.dueAt(), body.owner(), admin.actorId());
        // 幂等判定走响应头：响应体与列表行逐字同形（无派生形状 → 无歧义/漂移面）。
        response.setHeader("X-Errand-Task-Deduped", String.valueOf(opened.deduped()));
        var task = opened.task();
        return new AdminErrandSlaTaskRow(task.id().uuid(), task.orderId().uuid(),
                AdminStateVocabulary.requireEmitted("AdminErrandSlaTaskRow.kind", task.kind().name(), task.id()),
                AdminStateVocabulary.requireEmitted("AdminErrandSlaTaskRow.layer", task.layer().name(), task.id()),
                task.owner() == null ? null : task.owner().uuid(), task.dueAt(),
                AdminStateVocabulary.requireEmitted("AdminErrandSlaTaskRow.status", task.status().name(),
                        task.id()),
                task.result(), task.createdBy().uuid(), task.createdAt(), task.updatedAt(), task.rowVersion());
    }

    /** 救援队列翻页：status?/layer?/kind? 三把词表锁，按 due_at 升序 NULL 最后。 */
    @GetMapping("/sla-tasks")
    public ErrandSlaTaskPage listErrandSlaTasks(@RequestParam(required = false) String status,
                                                     @RequestParam(required = false) String layer,
                                                     @RequestParam(required = false) String kind,
                                                     @RequestParam(required = false) String cursor,
                                                     @RequestParam(defaultValue = "20") int limit,
                                                     HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        requirePageSize(limit);
        CursorPage<com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskRow> page =
                slaTasks.list(actor.tenantId(),
                        optionalEnum("status", status,
                                com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskStatus.class),
                        optionalEnum("layer", layer,
                                com.feige.v2.commerce.domain.errand.ErrandSlaLayer.class),
                        optionalEnum("kind", kind,
                                com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind.class),
                        requireSlaCursor(cursor), limit);
        return new ErrandSlaTaskPage(page.items().stream().map(V2AdminErrandController::slaRowOf).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 关单：OPEN→DONE + 处置结论；结论即审计理由，SLA_TASK_CLOSE 一行审计。 */
    @PostMapping("/sla-tasks/{id}/close")
    public AdminActionReceipt closeErrandSlaTask(@PathVariable String id,
                                                       @RequestBody @Valid ErrandSlaTaskCloseRequest body,
                                                       HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId taskId = requireId(id);
        var closed = slaTasks.close(admin.tenantId(), taskId, body.result(), admin.actorId());
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.SLA_TASK_CLOSE,
                "errand_sla_task", taskId, body.result(), null,
                "order=" + closed.orderId().value() + " kind=" + closed.kind() + " layer=" + closed.layer(),
                "status=DONE", V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(taskId.value(), "SLA_TASK_CLOSE",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", taskId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()), "SLA 任务已关闭，处置结论已入审计",
                entry.occurredAt());
    }

    // ------------------------------------------------------------------ 风险误判申诉（6.4）

    /** 提交申诉：一单一申诉；同单已有申诉行（含已裁决）→ 409。 */
    @PostMapping("/orders/{id}/risk-appeals")
    @ResponseStatus(HttpStatus.CREATED)
    public AdminErrandRiskAppealRow fileErrandRiskAppeal(@PathVariable String id,
                                                     @RequestBody @Valid ErrandRiskAppealFileRequest body,
                                                     HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        return appealRowOf(slaTasks.fileAppeal(admin.tenantId(), requireId(id), admin.actorId(),
                body.reason()));
    }

    /** 申诉台账：status? 词表收窄（缺省全部），提交时间升序。 */
    @GetMapping("/risk-appeals")
    public ErrandRiskAppealListResponse listErrandRiskAppeals(
            @RequestParam(required = false) String status, HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        return new ErrandRiskAppealListResponse(slaTasks.listAppeals(actor.tenantId(),
                optionalEnum("status", status,
                        com.feige.v2.commerce.port.ErrandRiskAppealRepository.AppealStatus.class))
                .stream().map(V2AdminErrandController::appealRowOf).toList());
    }

    /** 裁决：UPHELD=维持高风险 / OVERTURNED=误判翻案；结论即审计理由，并发裁决单胜。 */
    @PostMapping("/risk-appeals/{id}/resolve")
    public AdminActionReceipt resolveErrandRiskAppeal(@PathVariable String id,
                                                        @RequestBody @Valid ErrandRiskAppealResolveRequest body,
                                                        HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId appealId = requireId(id);
        var resolved = slaTasks.resolveAppeal(admin.tenantId(), appealId, body.uphold(), body.resolution(),
                admin.actorId());
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.RISK_APPEAL_RESOLVE,
                "errand_risk_appeal", appealId, body.resolution(), null,
                "order=" + resolved.orderId().value(),
                "status=" + resolved.status(), V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(appealId.value(), "RISK_APPEAL_RESOLVE",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", appealId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()),
                body.uphold() ? "维持高风险判定" : "误判翻案，结论已记录", entry.occurredAt());
    }

    // ------------------------------------------------------------------ 争议裁决 / 风险标记 / 违约回退（P0-2）

    /**
     * 裁决**待确认期异议**：{@code upholdUser=true} 支持用户（订单终止为已取消并派生全额退款），
     * {@code false} 维持原判（继续自动完结）。并发裁决由服务端 CAS 单胜，败方 409。
     * 理由 + 审批引用 + 审计强制。
     *
     * <p>这是争议资金死结的裁决侧入口：此前只有 C 端 {@code openErrandDispute} 的发起侧，
     * 应用层 {@code resolveDispute} 实现完整却零 HTTP 入口（见审查报告 P0-2）；
     * 支持用户不退款（钱流向骑手）的 ER-1 缺口已在此收口。
     */
    @PostMapping("/orders/{id}/dispute/resolve")
    public AdminActionReceipt resolveErrandDispute(@PathVariable String id,
                                                   @RequestBody @Valid ErrandDisputeResolveRequest body,
                                                   HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId orderId = requireId(id);
        String approvalRef = requireApprovalRef(body.approvalId());
        errands.resolveDispute(new ErrandApplicationService.ResolveDispute(admin.tenantId(), orderId,
                body.upholdUser(), body.resolutionNote(), approvalRef, body.reason(),
                TraceIdFilter.of(request)), admin);
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_DISPUTE_RESOLVE,
                "errand_order", orderId, body.reason(), approvalRef, null,
                "kind=AWAITING_CONFIRMATION upholdUser=" + body.upholdUser(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(orderId.value(), "ERRAND_DISPUTE_RESOLVE",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", orderId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()),
                body.upholdUser() ? "已支持用户，订单终止并派生全额退款" : "已维持原判，订单继续自动完结",
                entry.occurredAt());
    }

    /**
     * 裁决**售后期争议**：还原到原完成态，完成方式不可改写。与待确认期裁决同一形状，
     * 只是落在另一条明细行（{@code kind=POST_SALE}）。
     */
    @PostMapping("/orders/{id}/post-completion-dispute/resolve")
    public AdminActionReceipt resolveErrandPostCompletionDispute(
            @PathVariable String id, @RequestBody @Valid ErrandDisputeResolveRequest body,
            HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId orderId = requireId(id);
        String approvalRef = requireApprovalRef(body.approvalId());
        errands.resolvePostCompletionDispute(new ErrandApplicationService.ResolveDispute(admin.tenantId(),
                orderId, body.upholdUser(), body.resolutionNote(), approvalRef, body.reason(),
                TraceIdFilter.of(request)), admin);
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_DISPUTE_RESOLVE,
                "errand_order", orderId, body.reason(), approvalRef, null,
                "kind=POST_SALE upholdUser=" + body.upholdUser(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(orderId.value(), "ERRAND_DISPUTE_RESOLVE",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", orderId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()),
                body.upholdUser() ? "已支持用户，派生全额退款" : "已维持原判", entry.occurredAt());
    }

    /**
     * 登记风险等级：中高风险直接阻断自动完结（{@code blocksAutoCompletion} 单一真源）。
     * 这也是申诉"翻案后解除风险"的唯一通道——翻案本身不改写风险等级（见报告 §886）。
     */
    @PostMapping("/orders/{id}/risk")
    public AdminActionReceipt markErrandRisk(@PathVariable String id,
                                             @RequestBody @Valid ErrandRiskMarkRequest body,
                                             HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId orderId = requireId(id);
        String approvalRef = requireApprovalRef(body.approvalId());
        ErrandRiskLevel risk = requireEnumValue("risk", body.risk(), ErrandRiskLevel.class);
        errands.markRisk(new ErrandApplicationService.MarkRisk(admin.tenantId(), orderId, risk, approvalRef,
                body.reason(), TraceIdFilter.of(request)), admin);
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_RISK_MARK,
                "errand_order", orderId, body.reason(), approvalRef, null, "risk=" + risk,
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(orderId.value(), "ERRAND_RISK_MARK",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", orderId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()),
                risk.blocksAutoCompletion() ? "风险等级已登记（中高风险将阻断自动完结）" : "风险等级已登记",
                entry.occurredAt());
    }

    /**
     * 骑手违约回退：订单过期、用户全额退款、对骑手投递 {@code RIDER_DEBIT} 扣款命令。
     * 罚金由履约策略派生（不信任调用方传数）。资金动作最重，审批引用 + 审计强制。
     */
    @PostMapping("/orders/{id}/rider-default")
    public AdminActionReceipt declareErrandRiderDefault(
            @PathVariable String id, @RequestBody @Valid ErrandRiderDefaultRequest body,
            HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId orderId = requireId(id);
        String approvalRef = requireApprovalRef(body.approvalId());
        errands.declareRiderDefault(new ErrandApplicationService.DeclareRiderDefault(admin.tenantId(), orderId,
                approvalRef, body.reason(), TraceIdFilter.of(request)), admin);
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_RIDER_DEFAULT,
                "errand_order", orderId, body.reason(), approvalRef, null, "action=RIDER_DEFAULT",
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(orderId.value(), "ERRAND_RIDER_DEFAULT",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", orderId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()),
                "骑手违约已判定，退款与扣款命令已投递", entry.occurredAt());
    }

    // ------------------------------------------------------------------ 6.2/6.4 契约形状（请求）
    /** 契约 {@code ErrandSlaTaskCreateRequest}。 */
    public record ErrandSlaTaskCreateRequest(@NotBlank @Size(max = 32) String kind,
                                             @NotBlank @Size(max = 16) String layer,
                                             Instant dueAt, PublicId owner) {
    }

    /** 契约 {@code ErrandRiderApproveRequest}（P0-1）。 */
    public record RiderApprovalRequest(PublicId approvalId,
                                       @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /**
     * 契约 {@code ErrandRiderSuspendRequest}（P0-1）：{@code suspendedUntil} 缺席即解除停用。
     * 交由 Jackson 按 RFC3339 解析，非法串在参数绑定阶段就是 400（不进用例、不落审计）。
     */
    public record RiderSuspensionRequest(Instant suspendedUntil, PublicId approvalId,
                                         @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /**
     * 契约 {@code ErrandRiderDenyRequest}（P0-1）：驳回必须带审批引用（与 approve/suspend 同源的强制审计约束），
     * {@code reason} 必填且 ≥2 字（驳回是敏感动作，理由不可省）。
     */
    public record RiderDenialRequest(PublicId approvalId,
                                     @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /**
     * 契约 {@code ErrandRiderQualificationRequest}（P1-13）：等级 + 审批引用 + 理由。
     * 等级是契约枚举（BASIC/VERIFIED/PRO），由 Jackson 绑定——契约外的值在参数绑定阶段就是 400，
     * 不进用例、不落审计。
     */
    public record RiderQualificationRequest(RiderQualification.Level level, PublicId approvalId,
                                            @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /**
     * 契约 {@code ErrandRiderServiceWindowRequest}（P3-29）：当日分钟窗口 + 审批引用 + 理由。
     *
     * <p>两端皆可省：同时缺席 = 不限制（取消限制的唯一入口）。只配一端 = 半开窗口
     * （{@code [from, 24:00)} 或 {@code [00:00, to)}）。单位是分钟而不是"HH:mm"串，
     * 与 {@code ErrandZoneUpsertRequest} 同一把尺子的同一种序列化。
     */
    public record RiderServiceWindowRequest(@Min(0) @Max(1439) Integer activeFromMinute,
                                            @Min(0) @Max(1439) Integer activeToMinute,
                                            PublicId approvalId,
                                            @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /**
     * 契约 {@code ErrandRiderServiceZoneRequest}（P3-29）：可服务校园区域名 + 审批引用 + 理由。
     *
     * <p>区域名可省（缺席/空 = 取消限制）；非空时长度 1~64，且必须在**本租户**已存在
     * （用例按 {@code existsByName} 校验，写错名字 400——见 setAllowedZone 的"无法自证的故障"注释）。
     */
    public record RiderServiceZoneRequest(@Size(min = 1, max = 64) String allowedZone,
                                          PublicId approvalId,
                                          @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /** 契约 {@code ErrandSlaTaskCloseRequest}。 */
    public record ErrandSlaTaskCloseRequest(@NotBlank @Size(min = 2, max = 500) String result) {
    }

    /** 契约 {@code ErrandRiskAppealFileRequest}。 */
    public record ErrandRiskAppealFileRequest(@NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /** 契约 {@code ErrandRiskAppealResolveRequest}。 */
    public record ErrandRiskAppealResolveRequest(@NotNull Boolean uphold,
                                                 @NotBlank @Size(min = 2, max = 500) String resolution) {
    }

    /** 契约 {@code ErrandDisputeResolveRequest}：待确认期 / 售后期裁决共用一形。 */
    public record ErrandDisputeResolveRequest(@NotNull Boolean upholdUser,
                                              @NotBlank @Size(min = 2, max = 500) String resolutionNote,
                                              PublicId approvalId,
                                              @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /** 契约 {@code ErrandRiskMarkRequest}：risk 取 {@code ErrandRiskLevel} 词表（域外 400）。 */
    public record ErrandRiskMarkRequest(@NotBlank String risk, PublicId approvalId,
                                        @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /** 契约 {@code ErrandRiderDefaultRequest}：罚金由服务端策略派生，不接受调用方传数。 */
    public record ErrandRiderDefaultRequest(PublicId approvalId,
                                            @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    // ------------------------------------------------------------------ 6.2/6.4 契约形状（响应）

    /** 契约 {@code AdminErrandSlaTaskRow}（列表行）。 */
    public record AdminErrandSlaTaskRow(java.util.UUID id, java.util.UUID orderId, String kind, String layer,
                                        java.util.UUID owner, Instant dueAt, String status, String result,
                                        java.util.UUID createdBy, Instant createdAt, Instant updatedAt,
                                        long version) {
    }

    /** 建任务回执 = 列表行全字段 + deduped（幂等判定格）。 */

    /** 契约 {@code AdminErrandSlaTaskPage}（与订单列表同一信封形状）。 */
    public record ErrandSlaTaskPage(List<AdminErrandSlaTaskRow> items, String nextCursor,
                                         boolean hasMore) {
    }

    /** 契约 {@code AdminErrandRiskAppealRow}。 */
    /** 契约 {@code ErrandRiskAppealListResponse}：有界清单信封（≤200，非游标）。 */
    public record ErrandRiskAppealListResponse(java.util.List<AdminErrandRiskAppealRow> items) {
    }

    public record AdminErrandRiskAppealRow(java.util.UUID id, java.util.UUID orderId,
                                       java.util.UUID appealedBy, String reason, String status,
                                       String resolution, java.util.UUID resolvedBy, Instant resolvedAt,
                                       Instant createdAt, Instant updatedAt, long version) {
    }

    /** 契约 {@code AdminErrandActionReceipt}（沿用管理端强操作回执形状）。 */
    public record AdminActionReceipt(String receiptId, String action, String state, String auditLogId,
                                           String tenantId, String message, Instant occurredAt) {
    }

    // ------------------------------------------------------------------ 6.2/6.4 映射

    private static AdminErrandSlaTaskRow slaRowOf(
            com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskRow row) {
        // 出参枚举格过词表闸（必发格域外 500）；闸长在构造实参里（H 段探针口径）。
        return new AdminErrandSlaTaskRow(row.id().uuid(), row.orderId().uuid(),
                AdminStateVocabulary.requireEmitted("AdminErrandSlaTaskRow.kind", row.kind().name(), row.id()),
                AdminStateVocabulary.requireEmitted("AdminErrandSlaTaskRow.layer", row.layer().name(), row.id()),
                row.owner() == null ? null : row.owner().uuid(), row.dueAt(),
                AdminStateVocabulary.requireEmitted("AdminErrandSlaTaskRow.status", row.status().name(),
                        row.id()),
                row.result(), row.createdBy().uuid(), row.createdAt(), row.updatedAt(), row.rowVersion());
    }



    private static AdminErrandRiskAppealRow appealRowOf(
            com.feige.v2.commerce.port.ErrandRiskAppealRepository.AppealRow row) {
        return new AdminErrandRiskAppealRow(row.id().uuid(), row.orderId().uuid(), row.appealedBy().uuid(),
                row.reason(),
                AdminStateVocabulary.requireEmitted("AdminErrandRiskAppealRow.status", row.status().name(),
                        row.id()),
                row.resolution(), row.resolvedBy() == null ? null : row.resolvedBy().uuid(),
                row.resolvedAt(), row.createdAt(), row.updatedAt(), row.rowVersion());
    }

    // ------------------------------------------------------------------ 6.2/6.4 私有

    /** 必填词表参数：空白与域外都是 400（建任务的两个枚举格没有缺省语义）。 */
    private static <T extends Enum<T>> T requireEnumValue(String name, String raw, Class<T> type) {
        if (raw == null || raw.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of(name + " 必填");
        }
        try {
            return Enum.valueOf(type, raw.trim());
        } catch (IllegalArgumentException unknown) {
            throw ErrorCode.VALIDATION_FAILED.of(name + " 取值非法: " + raw);
        }
    }

    /** 可选词表参数：空白按"未筛选"处理，域外 400（与 requireEnum 同口径，返回解析后的枚举）。 */
    private static <T extends Enum<T>> T optionalEnum(String name, String raw, Class<T> type) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(type, raw.trim());
        } catch (IllegalArgumentException unknown) {
            throw ErrorCode.VALIDATION_FAILED.of(name + " 取值非法: " + raw);
        }
    }

    /** SLA 队列游标形状闸：{@code <dueEpochMillis>|<id>} 或 {@code n|<id>}；数值合法性在仓储 keyset 还原处兜。 */
    private static String requireSlaCursor(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        int separator = raw.indexOf('|');
        if (separator <= 0 || !PublicId.isValid(raw.substring(separator + 1))) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的 SLA 队列游标");
        }
        return raw;
    }
}
