package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.feige.v2.commerce.application.ErrandApplicationService;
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
    private final AdminAuditService adminAudit;
    private final TimeProvider time;

    public V2AdminErrandController(ErrandApplicationService errands,
                                   ErrandEvidenceService evidence,
                                   ErrandLocationService locations,
                                   ErrandContactService contacts,
                                   ErrandReceiptCodeService receiptCodes,
                                   com.feige.v2.commerce.application.ErrandFulfillmentConfigService configs,
                                   AdminAuditService adminAudit,
                                   TimeProvider time) {
        this.errands = Objects.requireNonNull(errands, "errands");
        this.evidence = Objects.requireNonNull(evidence, "evidence");
        this.locations = Objects.requireNonNull(locations, "locations");
        this.contacts = Objects.requireNonNull(contacts, "contacts");
        this.receiptCodes = Objects.requireNonNull(receiptCodes, "receiptCodes");
        this.configs = Objects.requireNonNull(configs, "configs");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
        this.time = Objects.requireNonNull(time, "time");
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
                phoneWindow, receipt);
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

    /** 契约 {@code AdminErrandOrderRow}（列表/救援队列共用）。标识与金额均为原始标量。 */
    public record AdminErrandOrderRow(UUID id, String orderNo, String state, String completionMethod,
                                      String blockReason, String riskLevel, String disputeStatus,
                                      Instant autoCompleteDeadlineAt, Instant deliveredAt, Instant completedAt,
                                      UUID publisherId, UUID riderId, Long rewardAmountMinor, String currency,
                                      String closeKind, Instant createdAt, long version) {
    }

    /** 契约 {@code AdminErrandOrderDetail}：行全字段 + 五段事实。 */
    public record AdminErrandOrderDetail(UUID id, String orderNo, String state, String completionMethod,
                                         String blockReason, String riskLevel, String disputeStatus,
                                         Instant autoCompleteDeadlineAt, Instant deliveredAt, Instant completedAt,
                                         UUID publisherId, UUID riderId, Long rewardAmountMinor, String currency,
                                         String closeKind, Instant createdAt, long version,
                                         List<AdminEvidenceItem> evidence, AdminDisputeView dispute,
                                         AdminLocationView location, AdminPhoneWindowView phoneWindow,
                                         AdminReceiptView receipt) {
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
                order.createdAt(), order.version());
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
}
