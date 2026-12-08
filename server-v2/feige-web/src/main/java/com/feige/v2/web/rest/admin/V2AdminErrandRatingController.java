package com.feige.v2.web.rest.admin;

import java.util.List;

import com.feige.v2.commerce.application.ErrandRatingService;
import com.feige.v2.commerce.domain.errand.ErrandRating;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端跑腿评价读取（P0-1）：双方评价恒可见（互不可见策略不适用于裁决与客诉场景）。
 * 按仓库子域拆分先例单列控制器；写动作不存在——评价事实 append-only，管理端不改不删。
 */
@RestController
@RequestMapping("/api/v2/admin/errand/orders")
public class V2AdminErrandRatingController {

    /** 契约 {@code AdminErrandRatingView}（双方评价全集，raterRole 区分视角）。 */
    public record AdminErrandRatingView(String raterRole, int stars, List<String> tags, String comment,
                                        String raterAccountId, java.time.Instant createdAt) {
    }

    private final ErrandRatingService ratings;
    private final com.feige.v2.platform.operation.AdminAuditService audit;

    public V2AdminErrandRatingController(ErrandRatingService ratings, com.feige.v2.platform.operation.AdminAuditService audit) {
        this.ratings = ratings;
        this.audit = audit;
    }

    @GetMapping("/{id}/rating")
    public List<AdminErrandRatingView> orderRatings(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        PublicId orderId = requireId(id);
        boolean includeText = com.feige.v2.web.security.AdminPermissionInterceptor.hasPermission(request,
                com.feige.v2.identity.application.AdminPermissionCatalog.ERRAND_FULFILLMENT);
        var rows = ratings.adminView(admin.tenantId(), orderId, includeText);
        if (includeText && !rows.isEmpty()) {
            audit.record(admin, com.feige.v2.platform.operation.AdminAuditService.SensitiveAction.ERRAND_SENSITIVE_ORDER_VIEW,
                    "errand_order", orderId, "查看跑腿评价详情", null, null, "rating",
                    V2AdminRequests.clientIp(request), com.feige.v2.web.error.TraceIdFilter.of(request));
        }
        return rows.stream().map(row -> viewOf(row, includeText))
                .toList();
    }

    private static AdminErrandRatingView viewOf(ErrandRating rating, boolean includeText) {
        return new AdminErrandRatingView(rating.raterRole().name(), rating.stars(), rating.tags(),
                includeText ? rating.comment() : null, rating.raterAccountId().uuid().toString(), rating.createdAt());
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
