package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.feige.v2.commerce.application.ErrandHandoffService;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 后台订单权限域内的跑腿中转交接历史只读入口。 */
@RestController
@RequestMapping("/api/v2/admin/errand/orders")
public final class V2AdminErrandHandoffController {

    private final ErrandHandoffService handoffs;
    private final AdminAuditService adminAudit;

    public V2AdminErrandHandoffController(ErrandHandoffService handoffs, AdminAuditService adminAudit) {
        this.handoffs = java.util.Objects.requireNonNull(handoffs, "handoffs");
        this.adminAudit = java.util.Objects.requireNonNull(adminAudit, "adminAudit");
    }

    /** 此 URL 由 AdminPermissionInterceptor 收敛到 errand.orders；响应不含精确坐标。 */
    @GetMapping("/{id}/handoff/history")
    public AdminErrandHandoffLocationHistory history(@PathVariable String id, HttpServletRequest request) {
        var admin = V2AdminRequests.administrator(request);
        PublicId orderId = requireId(id);
        var facts = handoffs.locationHistoryForAdmin(admin.tenantId(), orderId, admin);
        adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_HANDOFF_HISTORY_VIEW,
                "errand_order", orderId, "查看跑腿中转交接定位时段", null, null,
                "handoffSegments=" + facts.size(), V2AdminRequests.clientIp(request),
                TraceIdFilter.of(request));
        List<AdminErrandHandoffLocationSegment> items = facts.stream()
                .map(fact -> new AdminErrandHandoffLocationSegment(fact.handoffId().uuid(),
                        fact.fromRider().uuid(), fact.toRider().uuid(),
                        AdminStateVocabulary.requireEmitted("AdminErrandHandoffLocationSegment.stage",
                                fact.stage(), fact.handoffId()), fact.handoffAt(),
                        fact.fromConsentVersion(), fact.fromConsentTextVersion(), fact.fromConsentedAt(),
                        fact.fromFirstPoint() == null ? null : fact.fromFirstPoint().capturedAt(),
                        fact.fromLastPoint() == null ? null : fact.fromLastPoint().capturedAt(),
                        fact.toConsentVersion(), fact.toConsentTextVersion(), fact.toConsentedAt(),
                        fact.toFirstPoint() == null ? null : fact.toFirstPoint().capturedAt(),
                        fact.coordinatesExpiresAt()))
                .toList();
        return new AdminErrandHandoffLocationHistory(items, Instant.now());
    }

    public record AdminErrandHandoffLocationSegment(UUID handoffId, UUID fromRider, UUID toRider, String stage,
                                                    Instant handoffAt, Integer fromConsentVersion,
                                                    String fromConsentTextVersion, Instant fromConsentedAt,
                                                    Instant fromFirstCapturedAt, Instant fromLastCapturedAt,
                                                    int toConsentVersion, String toConsentTextVersion,
                                                    Instant toConsentedAt, Instant toFirstCapturedAt,
                                                    Instant coordinatesExpiresAt) {
    }

    public record AdminErrandHandoffLocationHistory(List<AdminErrandHandoffLocationSegment> items,
                                                    Instant serverNow) {
    }

    private static PublicId requireId(String raw) {
        try {
            return PublicId.parse(raw);
        } catch (RuntimeException cause) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("ID 格式非法: " + raw);
        }
    }
}
