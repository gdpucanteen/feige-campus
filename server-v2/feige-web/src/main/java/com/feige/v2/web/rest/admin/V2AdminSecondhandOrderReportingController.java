package com.feige.v2.web.rest.admin;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.SecondhandOrderReportingService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v2/admin/orders/{id}/reporting-classification")
public class V2AdminSecondhandOrderReportingController {
    private final SecondhandOrderReportingService reporting;

    public V2AdminSecondhandOrderReportingController(SecondhandOrderReportingService reporting) {
        this.reporting = reporting;
    }

    @GetMapping
    public ClassificationView classification(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.moneyOperator(request);
        var current = reporting.load(operator, orderId(id));
        return new ClassificationView(current.testOrder(), current.version(), operator.role().canReviewVerification());
    }

    @PutMapping
    public ClassificationView classify(@PathVariable String id, @Valid @RequestBody ClassificationRequest body,
                                       HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        PublicId order = orderId(id);
        var key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("订单统计分类必须携带 Idempotency-Key");
        }
        String reason = body.reason().strip();
        if (reason.length() < 4) {
            throw ErrorCode.VALIDATION_FAILED.of("订单统计分类理由至少需要 4 个字符");
        }
        var saved = reporting.classify(operator, order, body.testOrder(), body.expectedVersion(), reason, key,
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new ClassificationView(saved.testOrder(), saved.version(), true);
    }

    private static PublicId orderId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("订单 ID 格式无效");
        }
        return PublicId.parse(raw);
    }

    public record ClassificationRequest(@NotNull Boolean testOrder, @NotNull @PositiveOrZero Long expectedVersion,
                                        @NotBlank @Size(max = 200) String reason) {
    }

    public record ClassificationView(boolean testOrder, long version, boolean canChange) {
    }
}
