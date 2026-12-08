package com.feige.v2.web.rest.admin;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandOrderImageRetentionService;
import com.feige.v2.commerce.port.SecondhandOrderImageRetentionPort.HoldAudit;
import com.feige.v2.commerce.port.SecondhandOrderImageRetentionPort.HoldType;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.security.V2Requests;
import com.feige.v2.web.error.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** School-admin controls for immutable secondhand order image preservation. */
@RestController
@RequestMapping("/api/v2/admin/secondhand/order-image-retention")
public final class V2AdminSecondhandOrderImageRetentionController {

    private final SecondhandOrderImageRetentionService retention;
    private final AdminAuditService adminAudit;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;

    public V2AdminSecondhandOrderImageRetentionController(SecondhandOrderImageRetentionService retention,
            AdminAuditService adminAudit, TimeProvider time, UnitOfWork unitOfWork) {
        this.retention = Objects.requireNonNull(retention, "retention");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    @GetMapping("/settings")
    public SettingsView settings(HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        var current = retention.settings(operator.tenantId());
        return new SettingsView(current.settings().retentionDays(), current.configured(), current.revision());
    }

    @PutMapping("/settings")
    public SettingsView updateSettings(@RequestBody @Valid SettingsUpdate body, HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        requireIdempotencyKey(request);
        return unitOfWork.inTransaction(() -> {
            var before = retention.settings(operator.tenantId());
            var saved = retention.saveSettings(operator.tenantId(), body.retentionDays(), operator.actorId(),
                    time.now(), body.expectedRevision());
            adminAudit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_SETTINGS_UPDATE,
                    "secondhand_order_image_settings", null, body.reason(), null,
                    "revision=" + before.revision() + ",retentionDays=" + before.settings().retentionDays(),
                    "revision=" + saved.revision() + ",retentionDays=" + saved.settings().retentionDays(),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return new SettingsView(saved.settings().retentionDays(), true, saved.revision());
        });
    }

    @GetMapping("/orders/{orderId}")
    public OrderView order(@PathVariable String orderId, HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        PublicId id = requireId(orderId);
        var state = retention.order(operator.tenantId(), id);
        return new OrderView(id.value(), state.releaseAfter(), state.imagesReleasedAt(), state.holds().stream()
                .map(hold -> new HoldView(hold.type(), hold.reason(), hold.placedBy().value(), hold.placedAt()))
                .toList(), retention.holdAudit(operator.tenantId(), id).stream().map(this::view).toList());
    }

    @PostMapping("/orders/{orderId}/holds")
    public OrderView hold(@PathVariable String orderId, @RequestBody @Valid HoldRequest body,
                          HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        PublicId id = requireId(orderId);
        String key = requireIdempotencyKey(request);
        return unitOfWork.inTransaction(() -> {
            var result = retention.applyHold(operator.tenantId(), id, body.type(), body.reason(), operator.actorId(),
                    key, fingerprint(id, body.type(), "HOLD", body.reason()), time.now());
            adminAudit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_SETTINGS_UPDATE,
                    "secondhand_order_image_hold", id, body.reason(), null, "hold=" + body.type(),
                    "action=HOLD,changed=" + result.changed(), V2AdminRequests.clientIp(request),
                    TraceIdFilter.of(request));
            return order(id.value(), request);
        });
    }

    @PostMapping("/orders/{orderId}/holds/release")
    public OrderView releaseHold(@PathVariable String orderId, @RequestBody @Valid HoldRequest body,
                                 HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        PublicId id = requireId(orderId);
        String key = requireIdempotencyKey(request);
        return unitOfWork.inTransaction(() -> {
            var result = retention.releaseHold(operator.tenantId(), id, body.type(), body.reason(), operator.actorId(),
                    key, fingerprint(id, body.type(), "RELEASE", body.reason()), time.now());
            adminAudit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_SETTINGS_UPDATE,
                    "secondhand_order_image_hold", id, body.reason(), null, "hold=" + body.type(),
                    "action=RELEASE,changed=" + result.changed(), V2AdminRequests.clientIp(request),
                    TraceIdFilter.of(request));
            return order(id.value(), request);
        });
    }

    private HoldAuditView view(HoldAudit audit) {
        return new HoldAuditView(audit.type(), audit.action(), audit.reason(),
                audit.actorId() == null ? null : audit.actorId().value(), audit.createdAt());
    }

    private static PublicId requireId(String value) {
        if (!PublicId.isValid(value)) throw ErrorCode.VALIDATION_FAILED.of("orderId 必须是合法 UUIDv7");
        return PublicId.parse(value);
    }

    private static String requireIdempotencyKey(HttpServletRequest request) {
        var key = V2Requests.idempotencyKey(request);
        if (key == null) throw ErrorCode.VALIDATION_FAILED.of("订单图片保全写操作必须携带 Idempotency-Key");
        return key.value();
    }

    private static String fingerprint(PublicId orderId, HoldType type, String action, String reason) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(
                    (orderId.value() + "\n" + type.name() + "\n" + action + "\n" + reason.strip())
                            .getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by the JDK", impossible);
        }
    }

    public record SettingsUpdate(@NotNull @Min(0) @jakarta.validation.constraints.Max(3650) Integer retentionDays,
                                 @NotNull @Min(0) Long expectedRevision,
                                 @NotBlank @Size(min = 2, max = 200) String reason) { }

    public record HoldRequest(@NotNull HoldType type, @NotBlank @Size(min = 2, max = 500) String reason) { }

    public record SettingsView(int retentionDays, boolean configured, long revision) { }

    public record HoldView(HoldType type, String reason, String placedBy, java.time.Instant placedAt) { }

    public record HoldAuditView(HoldType type, String action, String reason, String actorId,
                                java.time.Instant createdAt) { }

    public record OrderView(String orderId, java.time.Instant releaseAfter, java.time.Instant imagesReleasedAt,
                            List<HoldView> holds, List<HoldAuditView> history) { }
}
