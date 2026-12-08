package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.feige.v2.commerce.application.ErrandRiderInviteService;
import com.feige.v2.commerce.application.ErrandRiderInviteService.AdminInviteView;
import com.feige.v2.commerce.domain.errand.ErrandRiderInvite;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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
 * 后台跑腿 · 定向邀约（V175）。
 *
 * <p>为什么不是"指派"：订单的 {@code riderId} 只能由骑手本人的接单动作写入（他要在场、要同意定位、
 * 要过资质与当日配额，并发抢单还有 CAS 裁决）。后台单方面把单塞给某个骑手，一旦他不去/没看手机，
 * 这单就压在一个人身上，发布者还在等——比"没人接"更难解释。所以这里只写"我请了他"，
 * 骑手在自己的待办里点"去接单"，接单流程完全复用原有那条路。
 *
 * <p>权限：路径落在 {@code /api/v2/admin/errand/**}，由 {@code AdminPermissionInterceptor}
 * 统一要求 {@code errand.orders}；每次发起写一条 {@code operation_audit}（ERRAND_RIDER_INVITE）。
 */
@RestController
@RequestMapping("/api/v2/admin/errand")
public class V2AdminErrandInviteController {

    /** 邀约理由缺省：这是系统动作，不是处置动作，没有"处罚理由"可写。 */
    private static final String DEFAULT_REASON = "后台定向邀约骑手接单";

    private final ErrandRiderInviteService inviteService;
    private final AdminAuditService adminAudit;

    public V2AdminErrandInviteController(ErrandRiderInviteService inviteService, AdminAuditService adminAudit) {
        this.inviteService = inviteService;
        this.adminAudit = adminAudit;
    }

    /**
     * 发起（或重新发起）邀约。
     *
     * <p>同键重试回放已有邀约；用新键明确重邀才刷新有效期。
     * 订单已有骑手或还没付款一律 409（见 {@code ERRAND_INVITE_NOT_ALLOWED}）——发一条他点了也接不了的
     * 邀约，比不发更伤骑手体验。
     */
    @PostMapping("/orders/{id}/rider-invites")
    public AdminErrandRiderInviteRow inviteRider(@PathVariable String id,
                                                  @RequestBody @Valid AdminRiderInviteRequest body,
                                                  HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        var key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("邀约写操作必须携带 Idempotency-Key 头");
        }
        PublicId orderId = requireId(id);
        String reason = body.reason() == null || body.reason().isBlank() ? DEFAULT_REASON : body.reason().trim();
        ErrandRiderInvite invite = inviteService.invite(new ErrandRiderInviteService.InviteCommand(
                admin.tenantId(), orderId, PublicId.of(body.riderId()), admin.actorId(), body.ttlMinutes(), key, reason));
        adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_RIDER_INVITE,
                "errand_order", requireId(id), reason, null, null,
                "rider_id=" + invite.riderId().value() + "; expires_at=" + invite.expiresAt(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return inviteService.adminListByOrder(admin.tenantId(), orderId).stream()
                .filter(view -> view.invite().inviteId().equals(invite.inviteId()))
                .findFirst().map(this::rowOf)
                .orElseThrow(() -> com.feige.v2.kernel.error.ErrorCode.RESOURCE_NOT_FOUND
                        .of("邀约写入后读不到: " + invite.inviteId()));
    }

    /** 这一单已经请过谁：含已拒绝、已过期（便于判断要不要换人再请）。 */
    @GetMapping("/orders/{id}/rider-invites")
    public AdminErrandRiderInvites listInvites(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        List<AdminErrandRiderInviteRow> rows = inviteService.adminListByOrder(admin.tenantId(), requireId(id)).stream()
                .map(this::rowOf)
                .toList();
        return new AdminErrandRiderInvites(rows);
    }

    @GetMapping("/orders/{id}/rider-candidates")
    public AdminErrandRiderCandidates candidates(@PathVariable String id,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        var page = inviteService.candidates(admin.tenantId(), requireId(id), q, cursor == null ? null : requireId(cursor), limit);
        var items = page.items().stream().map(row -> new AdminErrandRiderCandidate(row.riderId(), row.displayName(),
                AdminStateVocabulary.requireEmitted("AdminErrandRiderCandidate.qualification", row.qualification()),
                row.invitable(), AdminStateVocabulary.requireEmitted("AdminErrandRiderCandidate.eligibilityReason",
                        row.invitable() ? "ELIGIBLE" : row.reason()))).toList();
        return new AdminErrandRiderCandidates(items, page.nextCursor(), page.nextCursor() != null);
    }

    public record AdminErrandRiderCandidate(String riderId, String displayName, String qualification,
                                            boolean invitable, String eligibilityReason) {}
    public record AdminErrandRiderCandidates(List<AdminErrandRiderCandidate> items,
                                             @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS) String nextCursor,
                                             boolean hasMore) {}

    private AdminErrandRiderInviteRow rowOf(AdminInviteView view) {
        ErrandRiderInvite invite = view.invite();
        List<AdminErrandRiderInviteEventRow> events = AdminStateVocabulary.requirePresent(
                "AdminErrandRiderInviteRow.events", view.events().stream()
                .map(event -> new AdminErrandRiderInviteEventRow(event.eventId().value(), event.attemptId().value(),
                        event.type().name(), event.actorId() == null ? null : event.actorId().value(), event.occurredAt(),
                        event.expiresAt()))
                .toList(), invite.inviteId());
        return new AdminErrandRiderInviteRow(invite.inviteId().value(), invite.riderId().value(),
                AdminStateVocabulary.requireEmitted("AdminErrandRiderInviteRow.state", view.state().name(),
                        invite.inviteId()), view.expired(), invite.expiresAt(), invite.updatedAt(), events);
    }

    private static PublicId requireId(String raw) {
        try {
            return PublicId.parse(raw);
        } catch (RuntimeException cause) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("ID 格式非法: " + raw);
        }
    }

    public record AdminRiderInviteRequest(@NotNull UUID riderId, @Min(5) @Max(1440) Integer ttlMinutes,
                                          @Size(max = 200) String reason) {
    }

    public record AdminErrandRiderInviteRow(String inviteId, String riderId, String state, boolean expired,
                                            Instant expiresAt, Instant updatedAt,
                                            List<AdminErrandRiderInviteEventRow> events) {
    }

    public record AdminErrandRiderInviteEventRow(String eventId, String attemptId, String type, String actorId,
                                                 Instant occurredAt, Instant expiresAt) {
    }

    public record AdminErrandRiderInvites(List<AdminErrandRiderInviteRow> items) {
    }
}
