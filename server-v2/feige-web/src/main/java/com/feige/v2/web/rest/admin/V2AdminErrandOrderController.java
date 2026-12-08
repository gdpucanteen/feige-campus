package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.feige.v2.commerce.port.ErrandOrderRepository.AdminOrderSummary;
import java.util.LinkedHashSet;
import com.feige.v2.identity.application.AdminPermissionCatalog;
import com.feige.v2.web.security.AdminPermissionInterceptor;
import com.feige.v2.commerce.application.ErrandAdminRiskRead;
import com.feige.v2.commerce.port.ErrandRiskSignalRepository.Candidate;
import com.feige.v2.commerce.port.ErrandRiskSignalRepository.Signal;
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
import com.feige.v2.commerce.domain.errand.ErrandCloseKind;
import com.feige.v2.commerce.domain.errand.ErrandEvidence;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.ErrandRiskLevel;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.port.BlobStorageGateway;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台跑腿工作台 · 订单子域（R-14 从 {@code V2AdminErrandController} 按子域拆出，行为不变）。
 *
 * <p>本类只承载订单工作台端点：筛选列表、救援队列、单单详情与两个敏感动作（联系方式查看、
 * 收货码重置）。URL、HTTP method、权限路由、审计动作码、请求/响应契约与异常码全部与拆分前一致；
 * 租户口径与此前相同——{@code actor.tenantId()}，请求体/查询串没有 schoolId 形参。
 *
 * <p>两个敏感动作的共同约束随方法原样迁移：能力（管理角色）+ 理由 + 审批引用（重置必带）+
 * {@code operation_audit} 一行；手机号只进响应体，收货码相关端点永不返回哈希/密文/明文。
 */
@RestController
@RequestMapping("/api/v2/admin/errand")
public class V2AdminErrandOrderController {

    private static final int MAX_PAGE_SIZE = 100;
    private static final Map<String, String> DETAIL_SECTIONS = Map.of(
            "contact", AdminPermissionCatalog.ERRAND_CONTACT,
            "fulfillment", AdminPermissionCatalog.ERRAND_FULFILLMENT,
            "evidence", AdminPermissionCatalog.ERRAND_EVIDENCE,
            "location", AdminPermissionCatalog.ERRAND_LOCATION,
            "receipt-status", AdminPermissionCatalog.ERRAND_RECEIPT_STATUS);

    private final ErrandApplicationService errands;
    private final ErrandEvidenceService evidence;
    private final ErrandLocationService locations;
    private final ErrandContactService contacts;
    private final ErrandReceiptCodeService receiptCodes;
    private final AdminAuditService adminAudit;
    private final TimeProvider time;
    private final MediaApplicationService media;
    private final ErrandAdminRiskRead risks;

    private final com.feige.v2.commerce.application.ErrandSlaTaskService slaTasks;

    public V2AdminErrandOrderController(ErrandApplicationService errands,
                                        ErrandEvidenceService evidence,
                                        ErrandLocationService locations,
                                        ErrandContactService contacts,
                                        ErrandReceiptCodeService receiptCodes,
                                        AdminAuditService adminAudit,
                                        TimeProvider time,
                                        MediaApplicationService media, com.feige.v2.commerce.application.ErrandSlaTaskService slaTasks,
                                        ErrandAdminRiskRead risks) {
        this.risks = Objects.requireNonNull(risks, "risks");
        this.slaTasks = slaTasks;
        this.errands = Objects.requireNonNull(errands, "errands");
        this.evidence = Objects.requireNonNull(evidence, "evidence");
        this.locations = Objects.requireNonNull(locations, "locations");
        this.contacts = Objects.requireNonNull(contacts, "contacts");
        this.receiptCodes = Objects.requireNonNull(receiptCodes, "receiptCodes");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
        this.time = Objects.requireNonNull(time, "time");
        this.media = Objects.requireNonNull(media, "media");
    }

    // ------------------------------------------------------------------ 列表与详情

    /** 后台跑腿订单筛选列表：租户谓词必进 SQL，词表外的筛选值当场 400。 */
    @GetMapping("/orders")
    public AdminErrandOrderPage listAdminErrandOrders(@RequestParam(required = false) String state,
                                                      @RequestParam(required = false) String blockReason,
                                                      @RequestParam(required = false) String riskLevel,
                                                      @RequestParam(required = false) Boolean disputeOpen,
                                                      @RequestParam(required = false) Boolean pendingConfirmation,
                                                      @RequestParam(required = false) String sourceKind,
                                                      @RequestParam(required = false) String sourceOrderId,
                                                      @RequestParam(required = false) String closeKind,
                                                      @RequestParam(required = false) String orderNo,
                                                      @RequestParam(required = false) String sourceOrderNo,
                                                      @RequestParam(required = false) String riderId,
                                                      @RequestParam(required = false) String campusId,
                                                      @RequestParam(required = false) String createdFrom,
                                                      @RequestParam(required = false) String createdTo,
                                                      @RequestParam(required = false) String cursor,
                                                      @RequestParam(defaultValue = "20") int limit,
                                                      HttpServletRequest request) {
        Instant serverNow = time.now();
        ActiveTenant actor = V2AdminRequests.administrator(request);
        requirePageSize(limit);
        Instant createdFromAt = optionalInstant(createdFrom, "createdFrom");
        Instant createdToAt = optionalInstant(createdTo, "createdTo");
        if (createdFromAt != null && createdToAt != null && !createdFromAt.isBefore(createdToAt)) {
            throw ErrorCode.VALIDATION_FAILED.of("createdFrom 必须早于 createdTo");
        }
        // 本轮口径：平台管理员也不跨校——租户谓词只取当前安全租户，viewScope 不参与（见类注释）。
        CursorPage<AdminOrderSummary> page = errands.adminSummaryPage(actor.tenantId(),
                new AdminListFilter(requireEnum("state", state, ErrandOrderState.class),
                        requireEnum("blockReason", blockReason, ErrandAutoCompletionBlockReason.class),
                        requireEnum("riskLevel", riskLevel, ErrandRiskLevel.class),
                        disputeOpen, pendingConfirmation, serverNow,
                        // V154 来源筛选：闭集校验在进 SQL 之前（域外取值不是空页，是 400）
                        AdminStateVocabulary.requireSourceKind(sourceKind), optionalId(sourceOrderId),
                        // V155 关单方式筛选：同样先过词表（只收 ErrandCloseKind 六值，域外 400）
                        requireEnum("closeKind", closeKind, ErrandCloseKind.class),
                        optionalText(orderNo), optionalText(sourceOrderNo), optionalId(riderId), optionalId(campusId),
                        createdFromAt, createdToAt),
                requireCursor(cursor), limit);
        return pageOf(actor.tenantId(), page, serverNow, false);
    }

    /** 救援队列：本校被阻断自动完结的订单，按自动完结截止升序（NULL 最后），复用列表行形状。 */
    @GetMapping("/rescue-queue")
    public AdminErrandOrderPage listErrandRescueQueue(@RequestParam(required = false) String blockReason,
                                                      @RequestParam(required = false) String cursor,
                                                      @RequestParam(defaultValue = "20") int limit,
                                                      HttpServletRequest request) {
        Instant serverNow = time.now();
        ActiveTenant actor = V2AdminRequests.administrator(request);
        requirePageSize(limit);
        CursorPage<AdminOrderSummary> page = errands.rescueSummaryPage(actor.tenantId(),
                requireEnum("blockReason", blockReason, ErrandAutoCompletionBlockReason.class), cursor,
                limit, serverNow);
        return pageOf(actor.tenantId(), page, serverNow, true);
    }

    private AdminErrandOrderPage pageOf(long tenantId, CursorPage<AdminOrderSummary> page, Instant now, boolean includeTasks) {
        var ids = page.items().stream().map(AdminOrderSummary::id).toList();
        var candidates = ids.stream().map(id -> new Candidate(tenantId, id)).toList();
        var signals = risks.signalsFor(candidates, now);
        var open = includeTasks ? slaTasks.openForOrders(tenantId, ids) : Map.<PublicId,List<com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskRow>>of();
        return new AdminErrandOrderPage(page.items().stream().map(order -> rowOf(order,
                includeTasks ? open.getOrDefault(order.id(), List.of()).stream()
                        .map(V2AdminErrandRiskController::slaRowOf).toList() : null,
                signals.getOrDefault(new Candidate(tenantId, order.id()), List.of()).stream()
                        .map(AdminErrandRiskSignal::of).toList())).toList(), page.nextCursor(), page.hasMore(), now);
    }

    /** 单单详情：行事实 + 证据全量 + 争议明细 + 定位摘要 + 手机号窗口 + 收货码计数。 */
    @GetMapping("/orders/{id}")
    public AdminErrandOrderDetail getAdminErrandOrder(@PathVariable String id,
                                                      @RequestParam(name = "include", required = false) String[] requested,
                                                      HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        long tenantId = admin.tenantId();
        PublicId orderId = requireId(id);
        Set<String> sections = new LinkedHashSet<>();
        if (requested != null) {
            for (String value : requested) {
                for (String section : value.split(",", -1)) {
                    String key = DETAIL_SECTIONS.get(section);
                    if (key == null) throw ErrorCode.VALIDATION_FAILED.of("未知详情分区");
                    if (!AdminPermissionInterceptor.hasPermission(request, key)) {
                        throw ErrorCode.ACCESS_DENIED.of("缺少详情分区权限");
                    }
                    sections.add(section);
                }
            }
        }
        AdminOrderSummary order = errands.adminSummary(tenantId, orderId);

        List<AdminEvidenceItem> evidenceItems = sections.contains("evidence") ? evidence.allEvidence(tenantId, orderId).stream()
                .filter(item -> !item.expiredAt(time.now()))
                .map(item -> evidenceItemOf(item, admin))
                .toList() : null;
        // 待确认期异议与售后争议是两条独立明细行（UNIQUE order_id+kind），取存在的那个；无行按镜像 NONE。
        boolean fulfillment = sections.contains("fulfillment");
        var text = fulfillment ? errands.adminFulfillmentText(tenantId, orderId) : null;
        AdminDisputeDetail detail = fulfillment ? errands.adminDispute(tenantId, orderId).orElse(null) : null;
        AdminDisputeView dispute = disputeOf(order.disputeStatus(), detail);
        // summary 的资格检查是"参与方或管理员"；管理员身份 + 同租户谓词由 actor 自身满足。
        ErrandLocationService.LocationSummary location = sections.contains("location") ? locations.authorizedSummary(tenantId, orderId) : null;
        var phoneWindow = sections.contains("contact") ? errands.phoneWindow(tenantId, orderId)
                .map(window -> new AdminPhoneWindowView(window.visibleUntil(), window.hiddenReason()))
                .orElse(null) : null;
        // 只取计数与锁定事实：哈希/密文在应用服务投影上就不存在。
        var receipt = sections.contains("receipt-status") ? errands.receiptStatus(tenantId, orderId)
                .map(code -> new AdminReceiptView(code.attempts(), code.maxAttempts(), code.lockedUntil(),
                        code.resetCount()))
                .orElse(null) : null;
        if (!sections.isEmpty()) {
            adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_SENSITIVE_ORDER_VIEW,
                    "errand_order", orderId, "查看跑腿订单敏感分区", null, null,
                    String.join(",", sections), V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        }
        return new AdminErrandOrderDetail(order.id().uuid(), order.orderNo(),
                order.state(), order.completionMethod(), order.blockReason(),
                order.riskLevel(), order.disputeStatus(), order.autoCompleteDeadlineAt(),
                order.deliveredAt(), order.completedAt(), order.publisherId().uuid(),
                order.riderId() == null ? null : order.riderId().uuid(), order.feeMinor(),
                order.currency(), order.closeKind(),
                order.createdAt(), order.version(),
                evidenceItems, dispute, location == null ? null : new AdminLocationView(location.status(), location.anomalyReason(),
                location.displayLatitude(), location.displayLongitude(), location.lastReportAt(),
                location.firstCapturedAt(), location.retentionExpiresAt(), location.consented()),
                phoneWindow, receipt,
                text == null ? null : text.pickupPoint(), text == null ? null : text.deliverToPoint(),
                // 值域登记在 Row 格坐标（Detail allOf 复用 AdminErrandOrderRow 的字段集）
                AdminStateVocabulary.emitOrOmit("AdminErrandOrderRow.itemType",
                        order.itemType() == null ? null : order.itemType()),
                text == null ? null : text.itemDescription(), order.itemValueMinor(), order.serviceWindowEnd(),
                // 详情与行同源：来源两格走同一枚出参闸，避免"列表说这是二手单、点开却说不是"
                AdminStateVocabulary.requireEmitted("AdminErrandOrderRow.sourceKind",
                        order.sourceKind(), order.id()),
                order.sourceOrderId() == null ? null : order.sourceOrderId().uuid(),
                order.sourcePricingRevision(),
                DETAIL_SECTIONS.values().stream().filter(key -> AdminPermissionInterceptor.hasPermission(request, key)).sorted().toList());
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
        ErrandContactService.ContactView view = contacts.authorizedContact(tenantId, orderId, body.userId(),
                admin, !Boolean.TRUE.equals(request.getAttribute(AdminPermissionInterceptor.ATTR_CUSTOM_ROLE)));
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_CONTACT_VIEW,
                "errand_order", orderId, "履约联系核验",
                body.approvalId() == null ? null : body.approvalId().value(), null,
                "contactView targetUser=" + body.userId().value(), V2AdminRequests.clientIp(request),
                TraceIdFilter.of(request));
        return new AdminContactView(view.phone(), view.masked(), view.hidden(), entry.id().value(),
                entry.occurredAt());
    }

    /** 管理员重置收货码：旧码作废、新明文只经发布者端点可见；D2 后审批引用为可选备注，理由+审计强制。 */
    @PostMapping("/orders/{id}/receipt-code/reset")
    public ResetReceipt resetErrandReceiptCode(@PathVariable String id,
                                               @RequestBody @Valid ReceiptResetRequest body,
                                               HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotencyKey(request);
        long tenantId = admin.tenantId();
        PublicId orderId = requireId(id);
        String approvalRef = body.approvalId() == null ? null : body.approvalId().value();
        var auditId = receiptCodes.resetAndAudit(admin, orderId, V2Requests.idempotencyKey(request),
                body.reason(), approvalRef, () -> adminAudit.record(admin,
                        AdminAuditService.SensitiveAction.RECEIPT_CODE_RESET, "errand_order", orderId,
                        body.reason(), approvalRef, null, "receiptCode=RESET",
                        V2AdminRequests.clientIp(request), TraceIdFilter.of(request)).id());
        var entry = adminAudit.entryOf(auditId)
                .filter(row -> Objects.equals(row.tenantId(), tenantId) && row.actorId().equals(admin.actorId())
                        && row.targetType().equals("errand_order") && row.targetId().equals(orderId)
                        && row.action().equals(AdminAuditService.SensitiveAction.RECEIPT_CODE_RESET.actionCode()))
                .orElseThrow(() -> ErrorCode.CONFLICT.of("收货码重置审计回执不可用"));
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
    public record AdminErrandOrderPage(List<AdminErrandOrderRow> items, String nextCursor, boolean hasMore,
                                       Instant serverNow) {
    }

    /** 契约 {@code AdminErrandOrderRow}（列表/救援队列共用）。标识与金额均为原始标量。 */
    public record AdminErrandOrderRow(UUID id, String orderNo, String state, String completionMethod,
                                      String blockReason, String riskLevel, String disputeStatus,
                                      Instant autoCompleteDeadlineAt, Instant deliveredAt, Instant completedAt,
                                      UUID publisherId, UUID riderId, Long rewardAmountMinor, String currency,
                                      String closeKind, Instant createdAt, long version,
                                      String pickupPoint, String deliverToPoint, String itemType,
                                      String sourceKind, UUID sourceOrderId, Integer sourcePricingRevision,
                                      String nextStepReason, List<V2AdminErrandRiskController.AdminErrandSlaTaskRow> openSlaTasks, List<AdminErrandRiskSignal> riskSignals) {
    }

    /** 救援下一步的只读建议，由已持久化的阻断原因映射，不表示动作已经执行。 */
    public enum AdminErrandNextStepReason {
        REVIEW_RISK,
        REVIEW_EVIDENCE,
        VERIFY_LOCATION,
        RESOLVE_DISPUTE,
        VERIFY_REFUND,
        REVIEW_ARBITRATION,
        VERIFY_LOSS_OR_DAMAGE,
        ASSESS_RESPONSIBILITY,
        RESTORE_CONTACT,
        REVIEW_MANUAL_HOLD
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
                                         String itemDescription, Long itemValueMinor, Instant serviceWindowEnd,
                                         String sourceKind, UUID sourceOrderId, Integer sourcePricingRevision, List<String> capabilities) {
    }

    /** 契约 {@code AdminErrandEvidenceItem}：管理员可见全量（含拒绝原因与上传人）。 */
    public record AdminEvidenceItem(UUID evidenceId, String stage, UUID mediaId, String status,
                                    String rejectReason, UUID uploadedBy, Instant capturedAt,
                                    Instant createdAt, String url, Instant urlExpiresAt) {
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
        var source = order.source();
        return rowOf(new AdminOrderSummary(order.orderId(), order.orderNo(), order.orderState().name(),
                completionMethodOf(order), order.blockReason().name(), order.riskLevel().name(), order.dispute().status().name(),
                order.autoCompleteDeadlineAt(), order.deliveredAt(), order.completedAt(), order.publisherId(),
                order.riderId(), order.fee().minor(), order.fee().currency(), order.closeKind() == null ? null : order.closeKind().name(),
                order.createdAt(), order.version(), order.itemType(), order.itemValueMinor(), order.serviceWindowEnd(),
                source == null ? "NONE" : source.kind(), source == null ? null : source.sourceOrderId(),
                source == null ? null : source.pricingRevision()), null, null);
    }

    public record AdminErrandRiskSignal(String kind, String layer, Instant machineDeadline, String factState, Instant factUpdatedAt) {
        static AdminErrandRiskSignal of(Signal signal) {
            String state = switch (signal.factState()) {
                case null -> null;
                case "COMMAND_MISSING", "PENDING", "APPLIED", "REJECTED", "SOURCE_FACTS_UNCONFIRMED",
                     "SOURCE_DISPUTE_OPEN" -> signal.factState();
                default -> "UNCONFIRMED";
            };
            return new AdminErrandRiskSignal(signal.type().name(), signal.layer().name(), signal.machineDeadline(), state, signal.factUpdatedAt());
        }
    }

    private static AdminErrandOrderRow rowOf(AdminOrderSummary order, List<V2AdminErrandRiskController.AdminErrandSlaTaskRow> openSlaTasks, List<AdminErrandRiskSignal> riskSignals) {
        // 出参枚举格全部过词表闸：必发格域外 500、可选格域外省略（AdminStateVocabulary H 段口径）。
        // 闸调用必须长在构造实参里——先算后传的写法门禁无法证明值真进了这一次构造（探针 w1-probe-75c 口径）。
        return new AdminErrandOrderRow(order.id().uuid(), order.orderNo(),
                AdminStateVocabulary.requireEmitted("AdminErrandOrderRow.state",
                        order.state(), order.id()),
                AdminStateVocabulary.emitOrOmit("AdminErrandOrderRow.completionMethod",
                        order.completionMethod()),
                AdminStateVocabulary.requireEmitted("AdminErrandOrderRow.blockReason",
                        order.blockReason(), order.id()),
                AdminStateVocabulary.requireEmitted("AdminErrandOrderRow.riskLevel",
                        order.riskLevel(), order.id()),
                AdminStateVocabulary.requireEmitted("AdminErrandOrderRow.disputeStatus",
                        order.disputeStatus(), order.id()),
                order.autoCompleteDeadlineAt(), order.deliveredAt(),
                order.completedAt(), order.publisherId().uuid(),
                order.riderId() == null ? null : order.riderId().uuid(), order.feeMinor(),
                order.currency(),
                // V155：关单方式改成必发格——NONE = 这单没被关。能按它筛的格必须每行都说清楚，
                // 否则"按 SOURCE_INVALIDATED 筛得出来、行上却读不回来"就是自相矛盾的页面。
                AdminStateVocabulary.requireEmitted("AdminErrandOrderRow.closeKind",
                        order.closeKind() == null ? "NONE" : order.closeKind(), order.id()),
                order.createdAt(), order.version(),
                null, null,
                AdminStateVocabulary.emitOrOmit("AdminErrandOrderRow.itemType",
                        order.itemType() == null ? null : order.itemType()),
                // V154 来源：恒下发（契约 required）。直接发单（含历史单）发 NONE——
                // 可筛的格必须每行都说清楚，源单号则随事实省略。
                AdminStateVocabulary.requireEmitted("AdminErrandOrderRow.sourceKind",
                        order.sourceKind(), order.id()),
                order.sourceOrderId() == null ? null : order.sourceOrderId().uuid(),
                order.sourcePricingRevision(),
                AdminStateVocabulary.emitOrOmit("AdminErrandOrderRow.nextStepReason",
                        nextStepReasonOf(ErrandAutoCompletionBlockReason.valueOf(order.blockReason()))), openSlaTasks, riskSignals);
    }

    private static String nextStepReasonOf(ErrandAutoCompletionBlockReason reason) {
        return switch (reason) {
            case NONE -> null;
            case HIGH_RISK -> AdminErrandNextStepReason.REVIEW_RISK.name();
            case EVIDENCE_INCOMPLETE -> AdminErrandNextStepReason.REVIEW_EVIDENCE.name();
            case LOCATION_ANOMALY -> AdminErrandNextStepReason.VERIFY_LOCATION.name();
            case USER_DISPUTE -> AdminErrandNextStepReason.RESOLVE_DISPUTE.name();
            case REFUND_PENDING -> AdminErrandNextStepReason.VERIFY_REFUND.name();
            case ARBITRATION_PENDING -> AdminErrandNextStepReason.REVIEW_ARBITRATION.name();
            case LOST_OR_DAMAGED -> AdminErrandNextStepReason.VERIFY_LOSS_OR_DAMAGE.name();
            case RESPONSIBILITY_UNRESOLVED -> AdminErrandNextStepReason.ASSESS_RESPONSIBILITY.name();
            case CONTACT_FAILURE -> AdminErrandNextStepReason.RESTORE_CONTACT.name();
            case MANUAL_HOLD -> AdminErrandNextStepReason.REVIEW_MANUAL_HOLD.name();
        };
    }

    /** 完成方式取权威完成事实；未完成整格省略（镜像列只用于 SQL 筛选）。 */
    private static String completionMethodOf(ErrandOrder order) {
        return order.completion() == null ? null : order.completion().method().name();
    }

    private AdminEvidenceItem evidenceItemOf(ErrandEvidence item, ActiveTenant admin) {
        BlobStorageGateway.SignedUrl signed = null;
        try {
            // 管理员可看全量证据（含待审/拒绝）：用审计预览语义签发，已删除仍拒绝。
            MediaApplicationService.AuditPreview preview = media.issueAdminAuditUrl(admin, item.mediaId(), item.expiresAt());
            signed = preview == null ? null : preview.signed();
        } catch (V2Exception ignored) {
            // 单张媒体不可用：省略 URL，保留状态与拒绝原因，不拖垮整单详情。
        }
        return new AdminEvidenceItem(item.id().uuid(), item.stage().name(), item.mediaId().uuid(),
                item.status().name(), item.rejectReason(), item.uploadedBy().uuid(), item.capturedAt(),
                item.createdAt(), signed == null ? null : signed.url(),
                signed == null ? null : signed.expiresAt());
    }

    /** 无争议明细行时按订单镜像下发 {@code NONE} 空事实，保持 {@code status} 恒在。 */
    private static AdminDisputeView disputeOf(String status, AdminDisputeDetail detail) {
        if (detail == null) {
            return new AdminDisputeView(null, status, null, null, null, null, null,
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

    private static String optionalText(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return raw.trim();
    }

    private static Instant optionalInstant(String raw, String parameter) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return Instant.parse(raw);
        } catch (java.time.format.DateTimeParseException invalid) {
            throw ErrorCode.VALIDATION_FAILED.of(parameter + " 必须是 RFC3339 时刻");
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

    /** 可选来源单号：不传即不按来源反查；传了就必须是合法标识（空串当没传，非法值 400）。 */
    private static PublicId optionalId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return requireId(raw.trim());
    }

}
