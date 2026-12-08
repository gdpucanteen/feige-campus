package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandCampusZoneService;
import com.feige.v2.commerce.application.ErrandCampusZoneService.CampusPolicyChange;
import com.feige.v2.commerce.application.ErrandCampusZoneService.CampusPolicyView;
import com.feige.v2.commerce.application.ErrandCampusZoneService.TimeZoneMigrationPreview;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 校级跑腿新业务开关与区域时区；学校范围只从可信管理员租户上下文读取。 */
@RestController
@RequestMapping("/api/v2/admin/errand/policy")
public class V2AdminErrandSchoolPolicyController {

    private final ErrandCampusZoneService policies;
    private final ErrandApplicationService orders;

    public V2AdminErrandSchoolPolicyController(ErrandCampusZoneService policies, ErrandApplicationService orders) {
        this.policies = Objects.requireNonNull(policies, "policies");
        this.orders = Objects.requireNonNull(orders, "orders");
    }

    /** 当前策略与暂停影响量；统计是读取时快照，不锁定后续状态变化。 */
    @GetMapping
    public ErrandSchoolPolicyView getSchoolPolicy(HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        return view(admin.tenantId(), policies.schoolPolicy(admin.tenantId()));
    }

    /** 时区变更预览：包括本校全部区域的旧/新墙上时间解释与过期校验 checksum。 */
    @GetMapping("/timezone-preview")
    public TimeZoneMigrationPreview previewTimeZone(@RequestParam String targetTimeZoneId,
                                                     HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        return policies.previewTimeZoneChange(admin.tenantId(), targetTimeZoneId);
    }

    @PutMapping
    public ErrandSchoolPolicyView updateSchoolPolicy(@RequestBody @Valid ErrandSchoolPolicyUpdateRequest body,
                                                      HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        if (V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of("本校跑腿策略写操作必须携带 Idempotency-Key 头");
        }
        CampusPolicyView updated = policies.updateSchoolPolicy(admin.tenantId(),
                new CampusPolicyChange(Boolean.TRUE.equals(body.publishEnabled()),
                        Boolean.TRUE.equals(body.acceptEnabled()), body.timeZoneId(), body.expectedVersion(),
                        body.reason(), body.timeZonePreviewChecksum()), admin.actorId());
        return view(admin.tenantId(), updated);
    }

    private ErrandSchoolPolicyView view(long tenantId, CampusPolicyView policy) {
        Map<ErrandOrderState, Integer> counts = orders.countsByStates(tenantId,
                Set.of(ErrandOrderState.UNPAID, ErrandOrderState.PAID, ErrandOrderState.ACCEPTED,
                        ErrandOrderState.PICKED_UP, ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION,
                        ErrandOrderState.DISPUTED, ErrandOrderState.POST_COMPLETION_DISPUTE));
        int inProgress = counts.getOrDefault(ErrandOrderState.ACCEPTED, 0)
                + counts.getOrDefault(ErrandOrderState.PICKED_UP, 0)
                + counts.getOrDefault(ErrandOrderState.DELIVERED_AWAITING_CONFIRMATION, 0)
                + counts.getOrDefault(ErrandOrderState.DISPUTED, 0)
                + counts.getOrDefault(ErrandOrderState.POST_COMPLETION_DISPUTE, 0);
        return new ErrandSchoolPolicyView(policy.publishEnabled(), policy.acceptEnabled(), policy.timeZoneId(),
                policy.version(), policy.updatedAt(), policy.changeReason(),
                counts.getOrDefault(ErrandOrderState.UNPAID, 0),
                counts.getOrDefault(ErrandOrderState.PAID, 0), inProgress);
    }

    public record ErrandSchoolPolicyUpdateRequest(@NotNull Boolean publishEnabled,
                                                   @NotNull Boolean acceptEnabled,
                                                   @NotBlank @Size(max = 64) String timeZoneId,
                                                   @NotNull @Min(0) Long expectedVersion,
                                                   @NotBlank @Size(min = 2, max = 500) String reason,
                                                   @Size(max = 64) String timeZonePreviewChecksum) {
    }

    public record ErrandSchoolPolicyView(boolean publishEnabled, boolean acceptEnabled, String timeZoneId,
                                         long version, Instant updatedAt, String changeReason,
                                         int unpaidPendingCount, int awaitingAcceptanceCount,
                                         int inProgressCount) {
    }
}
