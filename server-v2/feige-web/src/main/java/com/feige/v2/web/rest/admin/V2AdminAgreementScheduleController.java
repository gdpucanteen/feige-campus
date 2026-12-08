package com.feige.v2.web.rest.admin;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.AgreementPublicationSchedule;
import com.feige.v2.platform.operation.AgreementPublicationScheduleService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Objects;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 协议规则预约发布管理入口；写操作与管理员审计同事务。 */
@RestController
@RequestMapping("/api/v2/admin/agreements/{docKey}/schedule")
public final class V2AdminAgreementScheduleController {
    private final AgreementPublicationScheduleService schedules;
    private final AdminAuditService audit;
    private final UnitOfWork unitOfWork;

    public V2AdminAgreementScheduleController(AgreementPublicationScheduleService schedules,
            AdminAuditService audit, UnitOfWork unitOfWork) {
        this.schedules = Objects.requireNonNull(schedules, "schedules");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    @GetMapping
    public AgreementScheduleResponse latest(@PathVariable String docKey, HttpServletRequest request) {
        V2AdminRequests.administrator(request);
        return new AgreementScheduleResponse(schedules.latest(docKey).map(V2AdminAgreementScheduleController::view)
                .orElse(null));
    }

    @PostMapping
    public AgreementScheduleResponse schedule(@PathVariable String docKey,
            @RequestBody @Valid ScheduleRequest body, HttpServletRequest request) {
        ActiveTenant admin = requirePlatformAdmin(request);
        requireIdempotencyKey(request);
        return unitOfWork.inTransaction(() -> {
            AgreementPublicationSchedule row = schedules.schedule(docKey, body.editRevision(),
                    body.effectiveAt(), admin.actorId().value(), body.reason());
            audit.record(admin, AdminAuditService.SensitiveAction.AGREEMENT_SCHEDULE,
                    "agreement_document", null, body.reason(), null, null,
                    "docKey=" + docKey + " scheduleId=" + row.id() + " editRevision="
                            + row.draftEditRevision() + " effectiveAt=" + row.effectiveAt(),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return new AgreementScheduleResponse(view(row));
        });
    }

    @PostMapping("/{scheduleId}/cancel")
    public AgreementScheduleResponse cancel(@PathVariable String docKey, @PathVariable String scheduleId,
            @RequestBody @Valid CancelRequest body, HttpServletRequest request) {
        ActiveTenant admin = requirePlatformAdmin(request);
        requireIdempotencyKey(request);
        return unitOfWork.inTransaction(() -> {
            AgreementPublicationSchedule row = schedules.cancel(docKey, scheduleId, admin.actorId().value());
            audit.record(admin, AdminAuditService.SensitiveAction.AGREEMENT_SCHEDULE_CANCEL,
                    "agreement_document", null, body.reason(), null, null,
                    "docKey=" + docKey + " scheduleId=" + row.id() + " status=" + row.status(),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return new AgreementScheduleResponse(view(row));
        });
    }

    private static ActiveTenant requirePlatformAdmin(HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        if (!admin.isPlatformAdmin()) throw ErrorCode.ACCESS_DENIED.of("全平台协议排期仅限平台管理员");
        return admin;
    }

    private static void requireIdempotencyKey(HttpServletRequest request) {
        if (V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of("协议排期写操作必须携带 Idempotency-Key 头");
        }
    }

    private static AgreementScheduleView view(AgreementPublicationSchedule row) {
        return new AgreementScheduleView(row.id(), row.docKey(), row.draftEditRevision(),
                row.effectiveAt(), AdminStateVocabulary.requireEmitted(
                        "AgreementPublicationSchedule.status", row.status().name()), row.scheduledBy(), row.reason(),
                row.createdAt(), row.processedAt(), row.failureReason(), row.resolvedBy());
    }

    public record ScheduleRequest(@NotNull @Min(0) Long editRevision, @NotNull Instant effectiveAt,
                                  @NotBlank @Size(min = 2, max = 200) String reason) {}

    public record CancelRequest(@NotBlank @Size(min = 2, max = 200) String reason) {}

    public record AgreementScheduleResponse(AgreementScheduleView schedule) {}

    public record AgreementScheduleView(String id, String docKey, long draftEditRevision,
                                        Instant effectiveAt, String status, String scheduledBy,
                                        String reason, Instant createdAt, Instant processedAt,
                                        String failureReason, String resolvedBy) {}
}
