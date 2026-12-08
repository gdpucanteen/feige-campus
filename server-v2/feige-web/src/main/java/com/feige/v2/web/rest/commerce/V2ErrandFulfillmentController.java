package com.feige.v2.web.rest.commerce;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandContactService;
import com.feige.v2.commerce.application.ErrandEvidenceService;
import com.feige.v2.commerce.application.ErrandHandoffService;
import com.feige.v2.commerce.application.ErrandReceiptCodeService;
import com.feige.v2.commerce.domain.errand.ErrandEvidence;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.port.AuditTrailPort;
import com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffRow;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.port.BlobStorageGateway;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 跑腿履约的参与方联系/证据/收货码/中转交接端点（V4 工作台补齐）。
 *
 * <p>与 {@link V2ErrandOrderController} 同一根路径（{@code /api/v2/errand/orders}）但路由不重叠：
 * 这里只放"读联系窗口、登记联系事件、看证据、重生成收货码、中转交接"几个子资源。谁能看什么全部留在
 * 应用服务里（{@code participantContact}/{@code visibleEvidence}/{@code regenerateForPublisher}
 * 各自强制参与方/发布者身份，交接的发起/承接/撤回资格在 {@code ErrandHandoffService}），交付层只做：
 * 已验签身份 → 契约字段绑定 → 调用 → 视图映射。
 *
 * <p>联系口径：{@code party} 缺省取"对方"（发布者看骑手、骑手看发布者）；管理员在这里没有
 * "对方"概念，必须显式给 {@code party}，且真实号码的敏感查看走
 * {@code POST /api/v2/admin/errand/orders/{id}/contact}（原因 + 审计），本端点对管理员返回 403。
 * {@code GET /contact} 只读、不落审计；显式的复制/拨打动作由 {@code POST /contact-events}
 * 由客户端上报并写入 {@code trade_order_move} 监督轴（当事人动作，不需要审批引用）。
 *
 * <p>中转交接口径（6.1）：发起人必须是订单当前骑手本人、承接确认必须是被指定骑手本人——
 * 身份全部来自已验签 token，请求体里不存在"我是谁"。交接状态行的枚举格过词表闸下发。
 */
@RestController
@RequestMapping("/api/v2/errand/orders")
public class V2ErrandFulfillmentController {

    private final ErrandApplicationService errands;
    private final ErrandContactService contacts;
    private final ErrandEvidenceService evidence;
    private final ErrandReceiptCodeService receiptCodes;
    private final ErrandHandoffService handoffs;
    private final AuditTrailPort audit;
    private final MediaApplicationService media;

    public V2ErrandFulfillmentController(ErrandApplicationService errands,
                                         ErrandContactService contacts,
                                         ErrandEvidenceService evidence,
                                         ErrandReceiptCodeService receiptCodes,
                                         ErrandHandoffService handoffs,
                                         AuditTrailPort audit,
                                         MediaApplicationService media) {
        this.errands = Objects.requireNonNull(errands, "errands");
        this.contacts = Objects.requireNonNull(contacts, "contacts");
        this.evidence = Objects.requireNonNull(evidence, "evidence");
        this.receiptCodes = Objects.requireNonNull(receiptCodes, "receiptCodes");
        this.handoffs = Objects.requireNonNull(handoffs, "handoffs");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.media = Objects.requireNonNull(media, "media");
    }

    // ------------------------------------------------------------------ 联系窗口

    /** 参与方查看对方（或指定方）联系方式：窗口内给真实号码，窗口外给脱敏号，无绑定给 hidden。 */
    @GetMapping("/{id}/contact")
    public ErrandContactView getErrandOrderContact(@PathVariable String id,
                                                   @RequestParam(required = false) String party,
                                                   HttpServletRequest request) {
        ActiveTenant viewer = V2Requests.tenant(request);
        PublicId orderId = requireId(id);
        ErrandOrder order = errands.findForParticipant(viewer.tenantId(), orderId, viewer);
        ErrandParty target = resolveParty(viewer, party, order);
        PublicId targetAccountId = targetAccountIdOf(order, target);
        if (targetAccountId == null) {
            // 还没人接单：对方不存在是事实而不是错误——按"不可见"下发，前端渲染"暂无骑手"。
            requireParticipant(order, viewer);
            return new ErrandContactView(order.orderId(), target.name(), null, false, true, null, false,
                    Instant.now());
        }
        ErrandContactService.ContactView view = contacts.participantContact(viewer.tenantId(), orderId,
                targetAccountId, viewer);
        return new ErrandContactView(order.orderId(), target.name(), view.phone(), view.masked(), view.hidden(),
                view.visibleUntil(), view.hasPhone(), Instant.now());
    }

    /** 参与方上报一次联系方式使用（复制/拨打）：当事人监督动作，审计与幂等键同请求。 */
    @PostMapping("/{id}/contact-events")
    public ErrandContactEventReceipt recordErrandContactEvent(@PathVariable String id,
                                                              @RequestBody @Valid ContactEventRequest body,
                                                              HttpServletRequest request) {
        ActiveTenant viewer = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        ErrandOrder order = errands.findForParticipant(viewer.tenantId(), requireId(id), viewer);
        requireParticipant(order, viewer);
        Instant now = Instant.now();
        Supervision party = Supervision.byParty(viewer.actorId(), viewer.role(),
                "联系方式" + body.action().name(), now);
        audit.record(StateMove.of("errand.contact." + body.action().name().toLowerCase(java.util.Locale.ROOT),
                order, order, party, TraceIdFilter.of(request)));
        return new ErrandContactEventReceipt(order.orderId(), body.action().name(), now);
    }

    // ------------------------------------------------------------------ 证据

    /** 参与方只看合格（ACCEPTED）证据；管理员看全量（含 PENDING/REJECTED 与拒绝原因）。 */
    @GetMapping("/{id}/evidence")
    public ErrandEvidenceView getErrandOrderEvidence(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant viewer = V2Requests.tenant(request);
        long tenantId = viewer.tenantId();
        PublicId orderId = requireId(id);
        // 参与方/管理员资格在这里一次判掉（非参与方 403、不存在的订单 404），再按角色取不同集合。
        ErrandOrder order = errands.findForParticipant(tenantId, orderId, viewer);
        // 证据属于 PII/争议事实：参与方每次读取留一行监督轴审计，事后能回答"谁在什么时候看过证据"。
        // 管理员由管理端自身的审计/权限边界承担，不在这里伪装成订单参与方动作。
        if (!viewer.role().administrative()) {
            Supervision party = Supervision.byParty(viewer.actorId(), viewer.role(), "查看履约证据", Instant.now());
            audit.record(StateMove.of("errand.evidence.view", order, order, party, TraceIdFilter.of(request)));
        }
        List<ErrandEvidence> records = viewer.role().administrative()
                ? evidence.allEvidence(tenantId, orderId)
                : evidence.visibleEvidence(tenantId, orderId, viewer);
        return new ErrandEvidenceView(records.stream()
                .map(item -> {
                    BlobStorageGateway.SignedUrl signed = null;
                    try {
                        signed = media.issueEvidenceReadUrl(tenantId, item.mediaId());
                    } catch (V2Exception ignored) {
                        // 单张媒体已删除/被隔离：省略 URL，保留 mediaId 与状态，不让整页失败。
                    }
                    return new ErrandEvidenceItem(item.id().uuid(), item.stage().name(), item.mediaId().uuid(),
                            item.status().name(), item.rejectReason(), item.capturedAt(), item.createdAt(),
                            signed == null ? null : signed.url(),
                            signed == null ? null : signed.expiresAt());
                })
                .toList(), Instant.now());
    }

    // ------------------------------------------------------------------ 收货码

    /** 发布者查看当前收货码（只读无副作用）：待确认/完成/争议态可读，明文只在本响应出现一次。 */
    @GetMapping("/{id}/receipt-code")
    public ErrandReceiptCodeIssued getErrandReceiptCode(@PathVariable String id,
                                                        HttpServletRequest request) {
        ActiveTenant viewer = V2Requests.tenant(request);
        String code = receiptCodes.viewForPublisher(viewer.tenantId(), requireId(id), viewer)
                .orElseThrow(() -> ErrorCode.ERRAND_RECEIPT_CODE_NOT_CONFIGURED.of("该订单没有可核验的收货码"));
        return new ErrandReceiptCodeIssued(code, Instant.now());
    }

    /** 发布者重生成收货码（冷却期内一次）：新明文只出现在本响应，绝不写日志/审计。 */
    @PostMapping("/{id}/receipt-code/regenerate")
    public ErrandReceiptCodeIssued regenerateErrandReceiptCode(@PathVariable String id,
                                                               HttpServletRequest request) {
        ActiveTenant viewer = V2Requests.tenant(request);
        IdempotencyKey key = requireIdempotencyKey(request);
        String code = receiptCodes.regenerateForPublisher(viewer.tenantId(), requireId(id), viewer, key);
        return new ErrandReceiptCodeIssued(code, Instant.now());
    }

    // ------------------------------------------------------------------ 中转交接（6.1）

    /** 原骑手发起交接：发起人身份取自 token；对同一目标重复发起幂等返回既有行。 */
    @PostMapping("/{id}/handoff")
    @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public ErrandHandoffView offerErrandHandoff(@PathVariable String id,
                                                @RequestBody @Valid ErrandHandoffOfferRequest body,
                                                HttpServletRequest request) {
        ActiveTenant viewer = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        HandoffRow row = handoffs.offer(viewer, requireId(id), body.toRider(), body.evidenceMediaId(), TraceIdFilter.of(request));
        return handoffViewOf(row);
    }

    /** 承接骑手确认：token 身份与独立定位同意/首点一并原子落库。 */
    @PostMapping("/{id}/handoff/confirm")
    public ErrandHandoffView confirmErrandHandoff(@PathVariable String id,
                                                   @RequestBody @Valid HandoffLocationConsentRequest body,
                                                   HttpServletRequest request) {
        ActiveTenant viewer = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        PublicId orderId = requireId(id);
        ErrandOrder.LocationConsent consent = handoffs.buildLocationConsent(viewer.tenantId(), orderId,
                body.consentVersion(), body.consentTextVersion(), body.latitude(), body.longitude(),
                body.accuracyMeters(), body.capturedAt());
        var confirmation = handoffs.confirm(viewer, orderId, consent,
                TraceIdFilter.of(request));
        return handoffViewOf(confirmation.handoff());
    }

    /** 原骑手撤回：撤回人身份取自 token；与承接确认并发时单胜。 */
    @PostMapping("/{id}/handoff/cancel")
    public ErrandHandoffView cancelErrandHandoff(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant viewer = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        return handoffViewOf(handoffs.cancel(viewer.tenantId(), requireId(id), viewer.actorId(),
                TraceIdFilter.of(request)));
    }

    /**
     * 参与方查看当前进行中的交接：发布者/当前骑手/被指定承接人（含管理员）；资格在应用服务
     * 一次判掉，没有 OPEN 行按 404 下发（不是"空对象"）。
     */
    @GetMapping("/{id}/handoff")
    public ErrandHandoffView getErrandHandoff(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant viewer = V2Requests.tenant(request);
        return handoffViewOf(handoffs.openForParticipant(viewer.tenantId(), requireId(id), viewer));
    }

    // ------------------------------------------------------------------ 契约形状（请求）

    /** 契约 {@code ErrandContactEventRequest}。 */
    public record ContactEventRequest(@NotNull ContactAction action, @NotNull ErrandParty party) {
    }

    /** 契约 {@code ErrandContactAction}。 */
    public enum ContactAction {
        COPY, CALL
    }

    /** 契约 {@code ErrandParty}。 */
    public enum ErrandParty {
        RIDER, PUBLISHER
    }

    /** 契约 {@code ErrandHandoffOfferRequest}：evidenceMediaId 是交接现场照片的可选引用。 */
    public record ErrandHandoffOfferRequest(@NotNull PublicId toRider, PublicId evidenceMediaId) {
    }

    /** 套用接单定位授权词表，承接骑手必须独立同意并提交首个有效定位点。 */
    public record HandoffLocationConsentRequest(
            @NotNull Integer consentVersion,
            @NotBlank @jakarta.validation.constraints.Size(max = 32) String consentTextVersion,
            @NotNull @jakarta.validation.constraints.DecimalMin("-90.0")
            @jakarta.validation.constraints.DecimalMax("90.0") Double latitude,
            @NotNull @jakarta.validation.constraints.DecimalMin("-180.0")
            @jakarta.validation.constraints.DecimalMax("180.0") Double longitude,
            @NotNull @jakarta.validation.constraints.Min(0) Integer accuracyMeters,
            @NotNull Instant capturedAt) {
    }

    // ------------------------------------------------------------------ 契约形状（响应）

    /** 契约 {@code ErrandContactView}。{@code party} 是按请求解析出的实际查看对象。 */
    public record ErrandContactView(PublicId orderId, String party, String phone, boolean masked, boolean hidden,
                                    Instant visibleUntil, boolean hasPhone, Instant serverNow) {
    }

    /** 契约 {@code ErrandContactEventReceipt}。 */
    public record ErrandContactEventReceipt(PublicId orderId, String action, Instant occurredAt) {
    }

    /** 契约 {@code ErrandEvidenceItem}。标识用 UUID 字符串（{@code format: uuid}）。 */
    public record ErrandEvidenceItem(UUID evidenceId, String stage, UUID mediaId, String status,
                                     String rejectReason, Instant capturedAt, Instant createdAt,
                                     String url, Instant urlExpiresAt) {
    }

    /** 契约 {@code ErrandEvidenceView}。 */
    public record ErrandEvidenceView(List<ErrandEvidenceItem> items, Instant serverNow) {
    }

    /** 契约 {@code ErrandReceiptCodeIssued}。明文只在本响应体出现一次。 */
    public record ErrandReceiptCodeIssued(String code, Instant serverNow) {
    }

    /** 契约 {@code ErrandHandoffView}：交接状态行；status/stage 过词表闸下发。 */
    public record ErrandHandoffView(UUID id, UUID orderId, UUID fromRider, UUID toRider, String stage,
                                    UUID evidenceMediaId, Instant fromConfirmedAt, Instant toConfirmedAt,
                                    String status, Instant createdAt) {
    }

    // ------------------------------------------------------------------ 私有

    /** 交接状态行出参：status/stage 值域由服务层在写入时收敛，这里只做字段映射。 */
    static ErrandHandoffView handoffViewOf(HandoffRow row) {
        return new ErrandHandoffView(row.id().uuid(), row.orderId().uuid(), row.fromRider().uuid(),
                row.toRider().uuid(), row.stage(),
                row.evidenceMediaId() == null ? null : row.evidenceMediaId().uuid(),
                row.fromConfirmedAt(), row.toConfirmedAt(),
                row.status().name(), row.createdAt());
    }

    /**
     * {@code party} 解析：缺省取"对方"（发布者→RIDER，骑手→PUBLISHER）；两者都不是（管理员）
     * 就没有"对方"可推，必须显式给，否则 400。非法取值一律 400，不静默当缺省。
     */
    private static ErrandParty resolveParty(ActiveTenant viewer, String raw, ErrandOrder order) {
        if (raw != null && !raw.isBlank()) {
            try {
                return ErrandParty.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException unknown) {
                throw ErrorCode.VALIDATION_FAILED.of("party 只支持 RIDER/PUBLISHER，收到 " + raw);
            }
        }
        if (order.publisherId().equals(viewer.actorId())) {
            return ErrandParty.RIDER;
        }
        if (order.riderId() != null && order.riderId().equals(viewer.actorId())) {
            return ErrandParty.PUBLISHER;
        }
        throw ErrorCode.VALIDATION_FAILED.of("必须显式指定 party（RIDER/PUBLISHER）");
    }

    private static PublicId targetAccountIdOf(ErrandOrder order, ErrandParty party) {
        return party == ErrandParty.RIDER ? order.riderId() : order.publisherId();
    }

    /** 交付层与 {@code ErrandContactService#participantContact} 同一条参与方定义（发布者或骑手）。 */
    private static void requireParticipant(ErrandOrder order, ActiveTenant viewer) {
        boolean participant = order.publisherId().equals(viewer.actorId())
                || (order.riderId() != null && order.riderId().equals(viewer.actorId()));
        if (!participant) {
            throw ErrorCode.ACCESS_DENIED.of("只有订单参与方可以执行该动作");
        }
    }

    private static IdempotencyKey requireIdempotencyKey(HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("跑腿订单写操作必须携带 Idempotency-Key 头");
        }
        return key;
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
