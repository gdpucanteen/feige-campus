package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.feige.v2.commerce.application.SecondhandChannelComplaintService;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.Channel;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.ChannelStatus;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.ExternalKey;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.LinkedOrder;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.LocalStatus;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.AdminPermissionService;
import com.feige.v2.identity.port.AdminRoleRepository.Candidate;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v2/admin/secondhand/channel-complaints")
public class V2AdminSecondhandChannelComplaintController {
    private final SecondhandChannelComplaintService complaints;
    private final AdminAuditService audit;
    private final UnitOfWork unitOfWork;
    private final AdminPermissionService permissions;
    private final TimeProvider time;

    public V2AdminSecondhandChannelComplaintController(SecondhandChannelComplaintService complaints,
            AdminAuditService audit, UnitOfWork unitOfWork, AdminPermissionService permissions, TimeProvider time) {
        this.complaints = Objects.requireNonNull(complaints);
        this.audit = Objects.requireNonNull(audit);
        this.unitOfWork = Objects.requireNonNull(unitOfWork);
        this.permissions = Objects.requireNonNull(permissions);
        this.time = Objects.requireNonNull(time);
    }

    @GetMapping
    public AdminSecondhandChannelComplaintPage list(@RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) LocalStatus status,
            @RequestParam(required = false) Channel channel,
            @RequestParam(defaultValue = "false") boolean overdueOnly,
            HttpServletRequest request) {
        var operator = V2AdminRequests.schoolAdministrator(request);
        var page = complaints.page(operator, status, channel, parseCursor(cursor), limit, overdueOnly);
        var now = time.now();
        return new AdminSecondhandChannelComplaintPage(page.items().stream()
                .map(entry -> AdminSecondhandChannelComplaint.of(entry, now)).toList(), page.nextCursor(), page.hasMore());
    }

    @GetMapping("/assignees")
    public AssigneePage listAssignees(@RequestParam(defaultValue = "") String q,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        var operator = V2AdminRequests.schoolAdministrator(request);
        if (limit < 1 || limit > 100 || q.length() > 80) {
            throw ErrorCode.VALIDATION_FAILED.of("搜索词不得超过 80 字，分页尺寸必须为 1～100");
        }
        var rows = permissions.eligibleMembers(operator.tenantId(), "secondhand.complaints", q.strip(),
                parseCursor(cursor), null, limit + 1);
        boolean more = rows.size() > limit;
        return new AssigneePage(more ? rows.subList(0, limit) : rows, more ? rows.get(limit - 1).id() : null, more);
    }

    @GetMapping("/policy")
    public ComplaintPolicyView getPolicy(@RequestParam(required = false) Channel channel,
            @RequestParam(required = false) String merchantRef, HttpServletRequest request) {
        var operator = V2AdminRequests.schoolAdministrator(request);
        var scope = new com.feige.v2.commerce.domain.trade.SecondhandComplaintPolicy.Scope(channel, merchantRef);
        var configured = complaints.policy(operator, scope);
        var effective = channel == null ? null : complaints.effectivePolicy(operator, channel,
                merchantRef == null || merchantRef.isBlank() ? null : merchantRef.strip());
        return new ComplaintPolicyView(channel, merchantRef, configured.enabled(), configured.responseMinutes(),
                configured.escalationAssignee(), configured.version(), effective);
    }

    @PutMapping("/policy")
    public ComplaintPolicyView updatePolicy(@RequestBody @Valid ComplaintPolicyRequest body,
            HttpServletRequest request) {
        var operator = V2AdminRequests.schoolAdministrator(request);
        requireKey(request, "更新投诉响应策略");
        if (body.expectedVersion() < 0) throw ErrorCode.VALIDATION_FAILED.of("expectedVersion 不能为负");
        return unitOfWork.inTransaction(() -> {
            var updated = complaints.updatePolicy(operator, new SecondhandChannelComplaintService.PolicyChange(
                    body.channel(), body.merchantRef(), body.enabled(), body.responseMinutes(),
                    body.escalationAssignee(), body.expectedVersion()));
            audit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_CHANNEL_COMPLAINT_POLICY_UPDATE,
                    "secondhand_complaint_policy", null, body.reason(), null,
                    "scope=" + body.channel() + "/" + body.merchantRef() + ",version=" + body.expectedVersion(),
                    "scope=" + body.channel() + "/" + body.merchantRef() + ",enabled=" + body.enabled()
                            + ",responseMinutes=" + body.responseMinutes() + ",escalationAssignee="
                            + body.escalationAssignee() + ",version=" + updated.version(),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            var effective = body.channel() == null ? null
                    : complaints.effectivePolicy(operator, body.channel(), body.merchantRef());
            return new ComplaintPolicyView(body.channel(), body.merchantRef(), updated.enabled(),
                    updated.responseMinutes(), updated.escalationAssignee(), updated.version(), effective);
        });
    }

    @GetMapping("/{id}")
    public AdminSecondhandChannelComplaint get(@PathVariable String id, HttpServletRequest request) {
        return view(complaints.get(V2AdminRequests.schoolAdministrator(request), parseId(id)));
    }

    @PostMapping
    public AdminSecondhandChannelComplaint register(@RequestBody @Valid RegisterRequest body, HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        IdempotencyKey key = requireKey(request, "登记渠道投诉");
        return unitOfWork.inTransaction(() -> {
            var receipt = complaints.register(operator,
                    new ExternalKey(body.channel(), body.merchantRef(), body.complaintRef()), body.reason(), key);
            if (receipt.applied()) {
                audit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_CHANNEL_COMPLAINT_REGISTER,
                        "secondhand_channel_complaint", receipt.entry().id(), body.reason(), null,
                        "external-key-registered", summary(receipt.entry()), V2AdminRequests.clientIp(request),
                        TraceIdFilter.of(request));
            }
            return view(receipt.entry());
        });
    }

    @PutMapping("/{id}")
    public AdminSecondhandChannelComplaint update(@PathVariable String id, @RequestBody @Valid UpdateRequest body,
                                HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        IdempotencyKey key = requireKey(request, "更新渠道投诉");
        var verification = body.channelVerification() == null ? null
                : new SecondhandChannelComplaintService.Verification(body.channelVerification().status(),
                        body.channelVerification().sourceRef());
        var handling = body.handling() == null ? null : new SecondhandChannelComplaintService.HandlingChange(
                body.handling().assigneeId(), body.handling().responseDueAt(), body.handling().escalate());
        return unitOfWork.inTransaction(() -> {
            var receipt = complaints.update(operator, parseId(id),
                    new SecondhandChannelComplaintService.Change(body.expectedVersion(), body.localStatus(),
                            body.orderNo(), verification, body.reason(), handling), key);
            if (receipt.applied() && receipt.before() != null) {
                var action = handling != null && handling.escalate()
                        ? AdminAuditService.SensitiveAction.SECONDHAND_CHANNEL_COMPLAINT_ESCALATE
                        : AdminAuditService.SensitiveAction.SECONDHAND_CHANNEL_COMPLAINT_UPDATE;
                audit.record(operator, action,
                        "secondhand_channel_complaint", receipt.entry().id(), body.reason(), null,
                        summary(receipt.before()), summary(receipt.entry()), V2AdminRequests.clientIp(request),
                        TraceIdFilter.of(request));
            }
            return view(receipt.entry());
        });
    }

    private AdminSecondhandChannelComplaint view(SecondhandChannelComplaint entry) {
        return AdminSecondhandChannelComplaint.of(entry, time.now());
    }

    private static String summary(SecondhandChannelComplaint entry) {
        var handling = entry.handling();
        return "version=" + entry.version() + ",localStatus=" + entry.localStatus()
                + ",orderId=" + (entry.linkedOrder() == null ? "unmatched" : entry.linkedOrder().id().value())
                + ",channelStatus=" + (entry.observation() == null ? "unverified" : entry.observation().status())
                + (handling == null ? ",unassigned" : ",assigneeId="
                        + (handling.assigneeId() == null ? "unassigned" : handling.assigneeId().value())
                        + ",responseDueAt=" + handling.responseDueAt() + ",escalatedAt=" + handling.escalatedAt());
    }

    private static PublicId parseCursor(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return parseId(raw);
    }

    private static PublicId parseId(String raw) {
        if (!PublicId.isValid(raw)) throw ErrorCode.VALIDATION_FAILED.of("投诉 ID 必须为合法资源 ID");
        return PublicId.parse(raw);
    }

    private static IdempotencyKey requireKey(HttpServletRequest request, String action) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) throw ErrorCode.VALIDATION_FAILED.of(action + "必须携带 Idempotency-Key");
        return key;
    }

    public record RegisterRequest(@NotNull Channel channel, @NotBlank @Size(max = 96) String merchantRef,
            @NotBlank @Size(max = 96) String complaintRef, @NotBlank @Size(min = 4, max = 200) String reason) { }

    public record UpdateRequest(@Positive long expectedVersion, @NotNull LocalStatus localStatus,
            @Size(max = 64) String orderNo, @Valid ChannelVerification channelVerification,
            @NotBlank @Size(min = 4, max = 200) String reason, @Valid HandlingRequest handling) { }

    public record HandlingRequest(PublicId assigneeId, @NotNull Instant responseDueAt, boolean escalate) { }

    public record ComplaintPolicyRequest(Channel channel, @Size(max = 96) String merchantRef,
            @NotNull Boolean enabled, @jakarta.validation.constraints.Min(1)
            @jakarta.validation.constraints.Max(43200) Integer responseMinutes, PublicId escalationAssignee,
            @jakarta.validation.constraints.PositiveOrZero long expectedVersion,
            @NotBlank @Size(min = 4, max = 200) String reason) { }

    public record ComplaintPolicyView(@JsonInclude(JsonInclude.Include.ALWAYS) Channel channel,
            @JsonInclude(JsonInclude.Include.ALWAYS) String merchantRef, Boolean enabled,
            @JsonInclude(JsonInclude.Include.ALWAYS) Integer responseMinutes,
            @JsonInclude(JsonInclude.Include.ALWAYS) PublicId escalationAssignee, long version,
            com.feige.v2.commerce.domain.trade.SecondhandComplaintPolicy.Effective effective) { }

    public record AssigneePage(List<Candidate> items, @JsonInclude(JsonInclude.Include.ALWAYS) String nextCursor,
            boolean hasMore) { }

    public record ChannelVerification(@NotNull ChannelStatus status, @NotBlank @Size(max = 96) String sourceRef) { }

    public record AdminSecondhandChannelComplaintPage(java.util.List<AdminSecondhandChannelComplaint> items,
                                                      String nextCursor, boolean hasMore) { }

    public record AdminSecondhandChannelComplaint(String id, long version, String channel, String merchantRef, String complaintRef,
            String localStatus, LinkedOrder linkedOrder,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            ChannelObservation channelObservation,
            @JsonInclude(JsonInclude.Include.NON_NULL) HandlingView handling,
            String createdBy, Instant createdAt, String updatedBy, Instant updatedAt) {
        static AdminSecondhandChannelComplaint of(SecondhandChannelComplaint entry, Instant now) {
            var observation = entry.observation();
            var handling = entry.handling();
            return new AdminSecondhandChannelComplaint(entry.id().value(), entry.version(), AdminStateVocabulary.requireEmitted(
                            "AdminSecondhandChannelComplaint.channel", entry.external().channel().name(), entry.id()),
                    entry.external().merchantRef(), entry.external().complaintRef(), AdminStateVocabulary.requireEmitted(
                            "AdminSecondhandChannelComplaint.localStatus", entry.localStatus().name(), entry.id()),
                    entry.linkedOrder(), observation == null ? null : new ChannelObservation(
                            AdminStateVocabulary.requireEmitted("AdminSecondhandChannelComplaintObservation.status",
                                    observation.status().name(), entry.id()), observation.sourceRef(),
                            observation.verifiedAt(), observation.verifiedBy().value()),
                    handling == null ? null : new HandlingView(handling.assigneeId(), handling.responseDueAt(),
                            entry.overdueAt(now), handling.escalatedAt(), handling.escalatedBy()),
                    entry.createdBy().value(), entry.createdAt(), entry.updatedBy().value(), entry.updatedAt());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record HandlingView(@com.fasterxml.jackson.annotation.JsonInclude(JsonInclude.Include.ALWAYS)
            PublicId assigneeId, Instant responseDueAt, boolean overdue,
            Instant escalatedAt, PublicId escalatedBy) { }

    public record ChannelObservation(
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            String status, String sourceRef, Instant verifiedAt, String verifiedBy) { }
}
