package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.port.SecondhandLegacyRepublishPort;
import com.feige.v2.commerce.port.SecondhandLegacyRepublishPort.ConsentRecord;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 历史匿名商品实名重发同意事实的校级只读审计入口。 */
@RestController
@RequestMapping("/api/v2/admin/secondhand/legacy-republish-consents")
public final class V2AdminLegacyRepublishController {

    private static final int MAX_PAGE_SIZE = 100;

    private final SecondhandLegacyRepublishPort consents;
    private final AdminAuditService adminAudit;

    public V2AdminLegacyRepublishController(SecondhandLegacyRepublishPort consents,
                                            AdminAuditService adminAudit) {
        this.consents = Objects.requireNonNull(consents, "consents");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
    }

    @GetMapping
    public ConsentPageView page(@RequestParam(required = false) String cursor,
                                @RequestParam(required = false) String sellerId,
                                @RequestParam(defaultValue = "20") int limit,
                                @RequestParam String reason,
                                HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.schoolAdministrator(request);
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须落在 1~" + MAX_PAGE_SIZE + " 之间");
        }
        if (reason == null || reason.strip().length() < 4 || reason.strip().length() > 200) {
            throw ErrorCode.VALIDATION_FAILED.of("查看理由必填（4~200 字），并随访问审计落库");
        }
        PublicId cursorId = parseOptionalId(cursor, "游标");
        PublicId seller = parseOptionalId(sellerId, "卖家 ID");
        CursorPage<ConsentRecord> page = consents.page(admin.tenantId(), seller, cursorId, limit);
        adminAudit.record(admin, AdminAuditService.SensitiveAction.SECONDHAND_LEGACY_REPUBLISH_VIEW,
                "secondhand_legacy_republish_consent", null, reason.strip(), null, null,
                "sellerId=" + (seller == null ? "*" : seller.value()) + ";rows=" + page.size()
                        + ";cursor=" + (cursorId == null ? "first" : cursorId.value()),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new ConsentPageView(page.items().stream().map(ConsentView::of).toList(),
                page.nextCursor(), page.hasMore());
    }

    private static PublicId parseOptionalId(String value, String label) {
        if (value == null || value.isBlank()) return null;
        if (!PublicId.isValid(value)) throw ErrorCode.VALIDATION_FAILED.of(label + " 必须是合法的资源 ID");
        return PublicId.parse(value);
    }

    public record ConsentPageView(List<ConsentView> items, String nextCursor, boolean hasMore) {
    }

    public record ConsentView(String sourceListingId, String republishedListingId, String sellerId,
                              long sourceVersion, String consentVersion, Instant consentedAt) {
        static ConsentView of(ConsentRecord record) {
            return new ConsentView(record.sourceListingId().value(), record.republishedListingId().value(),
                    record.sellerId().value(), record.sourceVersion(), record.consentVersion(), record.consentedAt());
        }
    }
}
