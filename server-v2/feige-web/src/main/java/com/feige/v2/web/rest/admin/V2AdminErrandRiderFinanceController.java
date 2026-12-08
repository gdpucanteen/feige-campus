package com.feige.v2.web.rest.admin;

import com.feige.v2.commerce.application.RiderApplicationService;
import com.feige.v2.commerce.port.AdminErrandRiderFinanceReadPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Objects;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Finance-only aggregate for the PC rider earnings view; never derives totals from a paged order list. */
@RestController
@RequestMapping("/api/v2/admin/errand/riders/{id}/finance")
public final class V2AdminErrandRiderFinanceController {
    private final AdminErrandRiderFinanceReadPort finance;
    private final RiderApplicationService riders;

    public V2AdminErrandRiderFinanceController(AdminErrandRiderFinanceReadPort finance,
                                                RiderApplicationService riders) {
        this.finance = Objects.requireNonNull(finance);
        this.riders = Objects.requireNonNull(riders);
    }

    @GetMapping
    public SummaryResponse summary(@PathVariable String id, HttpServletRequest request) {
        var admin = V2AdminRequests.moneyOperator(request);
        PublicId riderId;
        try {
            riderId = PublicId.parse(id);
        } catch (IllegalArgumentException invalid) {
            throw ErrorCode.VALIDATION_FAILED.of("无效的骑手标识");
        }
        // Reuse the established profile existence check and its trusted tenant scope.
        riders.adminLifetimeEarnings(admin, riderId);
        var result = finance.summary(admin.tenantId(), riderId);
        return new SummaryResponse(riderId.value(), result.pendingEarning().minor(),
                result.settledEarning().minor(), result.compensation().minor(), result.deduction().minor(),
                result.pendingEarning().currency());
    }

    public record SummaryResponse(String riderId, long pendingEarningMinor, long settledEarningMinor,
                                  long compensationMinor, long deductionMinor, String currency) {}
}
