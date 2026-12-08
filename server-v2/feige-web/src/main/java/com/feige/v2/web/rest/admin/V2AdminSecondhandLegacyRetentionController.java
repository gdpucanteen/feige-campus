package com.feige.v2.web.rest.admin;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.LegacyContentOverdueAuditService;
import com.feige.v2.commerce.application.SecondhandLegacyPolicyApprovalService;
import com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository.ActionAudit;
import com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository.AuditRow;
import com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository.ContentFamily;
import com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository;
import com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.Approval;
import com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.Decision;
import com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.State;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 历史匿名内容软删除策略四眼审批与逐条处置元数据审计。 */
@RestController
@RequestMapping("/api/v2/admin/secondhand")
public final class V2AdminSecondhandLegacyRetentionController {

    private static final int MAX_LIMIT = 100;
    private static final Duration MAX_AUDIT_WINDOW = Duration.ofDays(366);

    private final SecondhandLegacyPolicyApprovalService approvals;
    private final LegacyContentOverdueAuditService audits;
    private final AdminAuditService adminAudit;
    private final com.feige.v2.kernel.tx.UnitOfWork transactions;

    public V2AdminSecondhandLegacyRetentionController(SecondhandLegacyPolicyApprovalService approvals,
                                                      LegacyContentOverdueAuditService audits,
                                                      AdminAuditService adminAudit,
                                                      com.feige.v2.kernel.tx.UnitOfWork transactions) {
        this.approvals = Objects.requireNonNull(approvals, "approvals");
        this.audits = Objects.requireNonNull(audits, "audits");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
    }

    @GetMapping("/legacy-anonymous-policy-approvals")
    public ApprovalPageView approvals(@RequestParam(required = false) String state,
                                      @RequestParam(required = false) String cursor,
                                      @RequestParam(defaultValue = "20") int limit,
                                      HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        CursorPage<Approval> page = approvals.page(operator.tenantId(), parseState(state), parseId(cursor, "游标"), limit);
        return new ApprovalPageView(page.items().stream().map(ApprovalView::of).toList(),
                page.nextCursor(), page.hasMore());
    }

    @PostMapping("/legacy-anonymous-policy-approvals")
    @ResponseStatus(HttpStatus.CREATED)
    public ApprovalView requestApproval(@RequestBody @Valid ApprovalRequest body, HttpServletRequest request) {
        requireIdempotencyKey(request);
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        return transactions.inTransaction(() -> {
            Approval created = approvals.request(operator, body.expectedPolicyRevision(), body.reason(),
                    com.feige.v2.web.security.V2Requests.idempotencyKey(request).value());
            adminAudit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_LEGACY_RETENTION_APPROVAL,
                    "secondhand_legacy_policy_approval", created.id(), body.reason(), null, null,
                    "request;policyRevision=" + created.policyRevision() + ";expiresAt=" + created.expiresAt(),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return ApprovalView.of(created);
        });
    }

    @PostMapping("/legacy-anonymous-policy-approvals/{id}/decision")
    public ApprovalView decide(@PathVariable String id, @RequestBody @Valid DecisionRequest body,
                               HttpServletRequest request) {
        String idempotencyKey = requireIdempotencyKey(request);
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        return transactions.inTransaction(() -> {
            Approval decided = approvals.decide(operator, parseId(id, "审批 ID"),
                    body.decision() == DecisionKind.APPROVE ? Decision.APPROVE : Decision.REJECT, body.reason(),
                    idempotencyKey);
            adminAudit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_LEGACY_RETENTION_APPROVAL,
                    "secondhand_legacy_policy_approval", decided.id(), body.reason(), null, null,
                    "decision=" + decided.state() + ";policyRevision=" + decided.policyRevision()
                            + ";validUntil=" + decided.validUntil(),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return ApprovalView.of(decided);
        });
    }

    @GetMapping("/legacy-anonymous-overdue-audits")
    public OverdueAuditPageView overdueAudits(@RequestParam(required = false) String contentFamily,
                                              @RequestParam(required = false) Instant from,
                                              @RequestParam(required = false) Instant to,
                                              @RequestParam(required = false) String cursor,
                                              @RequestParam(defaultValue = "20") int limit,
                                              @RequestParam String reason,
                                              HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.schoolAdministrator(request);
        requirePageSize(limit);
        String safeReason = requireReason(reason);
        validateWindow(from, to);
        ContentFamily family = parseFamily(contentFamily);
        PublicId cursorId = parseId(cursor, "游标");
        return transactions.inTransaction(() -> {
            CursorPage<AuditRow> page = audits.page(operator.tenantId(), family, from, to, cursorId, limit);
            adminAudit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_LEGACY_OVERDUE_AUDIT_VIEW,
                    "legacy_content_overdue_audit", null, safeReason, null, null,
                    "family=" + (family == null ? "*" : family.name()) + ";from=" + from + ";to=" + to
                            + ";rows=" + page.size() + ";cursor=" + (cursorId == null ? "first" : cursorId.value()),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return new OverdueAuditPageView(page.items().stream().map(OverdueAuditView::of).toList(),
                    page.nextCursor(), page.hasMore());
        });
    }

    private static void validateWindow(Instant from, Instant to) {
        if ((from == null) != (to == null)) {
            throw ErrorCode.VALIDATION_FAILED.of("from 与 to 必须同时提供");
        }
        if (from != null && (!to.isAfter(from) || Duration.between(from, to).compareTo(MAX_AUDIT_WINDOW) > 0)) {
            throw ErrorCode.VALIDATION_FAILED.of("审计时间范围必须为正且不超过 366 天");
        }
    }

    private static void requirePageSize(int limit) {
        if (limit < 1 || limit > MAX_LIMIT) throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须落在 1~100 之间");
    }

    private static String requireReason(String reason) {
        String value = reason == null ? "" : reason.strip();
        if (value.length() < 4 || value.length() > 200) {
            throw ErrorCode.VALIDATION_FAILED.of("查看理由必填（4~200 字），并随访问审计落库");
        }
        return value;
    }

    private static ContentFamily parseFamily(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return ContentFamily.valueOf(raw.trim());
        } catch (IllegalArgumentException invalid) {
            throw ErrorCode.VALIDATION_FAILED.of("contentFamily 取值无效");
        }
    }

    private static State parseState(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return State.valueOf(raw.trim());
        } catch (IllegalArgumentException invalid) {
            throw ErrorCode.VALIDATION_FAILED.of("state 取值无效");
        }
    }

    private static PublicId parseId(String raw, String label) {
        if (raw == null || raw.isBlank()) return null;
        if (!PublicId.isValid(raw)) throw ErrorCode.VALIDATION_FAILED.of(label + "不是合法的资源 ID");
        return PublicId.parse(raw);
    }

    private static String requireIdempotencyKey(HttpServletRequest request) {
        var key = com.feige.v2.web.security.V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("审批写操作必须携带 Idempotency-Key 头");
        }
        return key.value();
    }

    public record ApprovalRequest(@NotNull @Min(1) Long expectedPolicyRevision,
                                  @NotBlank @Size(min = 4, max = 200) String reason) { }

    public record DecisionRequest(@NotNull DecisionKind decision,
                                  @NotBlank @Size(min = 4, max = 500) String reason) { }

    public enum DecisionKind { APPROVE, REJECT }

    public record ApprovalPageView(List<ApprovalView> items, String nextCursor, boolean hasMore) { }

    public record ApprovalView(String id, long policyRevision, String requestedBy, String requestReason,
                               Instant requestedAt, Instant expiresAt, String state, String decidedBy,
                               String decisionReason, Instant decidedAt, Instant validUntil, long version) {
        static ApprovalView of(Approval row) {
            return new ApprovalView(row.id().value(), row.policyRevision(), row.requestedBy().value(),
                    row.requestReason(), row.requestedAt(), row.expiresAt(),
                    AdminStateVocabulary.requireEmitted("SecondhandLegacyPolicyApproval.state",
                            row.state().name(), row.id()),
                    row.decidedBy() == null ? null : row.decidedBy().value(), row.decisionReason(), row.decidedAt(),
                    row.validUntil(), row.version());
        }
    }

    public record OverdueAuditPageView(List<OverdueAuditView> items, String nextCursor, boolean hasMore) { }

    /** 匿名处置清单只读返回内容类型与 ID、策略和时间事实。 */
    public record OverdueAuditView(String id, String contentFamily, String contentId, String action,
                                   String sourceState, Instant firstNoticeAt, Instant responseDeadline,
                                   Instant actedAt, String operatorId, long policyRevision) {
        static OverdueAuditView of(AuditRow row) {
            ActionAudit audit = row.audit();
            return new OverdueAuditView(row.id().value(), AdminStateVocabulary.requireEmitted(
                    "SecondhandLegacyOverdueAudit.contentFamily", audit.contentFamily().name(), row.id()),
                    audit.contentId().value(), AdminStateVocabulary.requireEmitted(
                            "SecondhandLegacyOverdueAudit.action", audit.action().name(), row.id()),
                    audit.sourceState(), audit.firstNoticeAt(), audit.responseDeadline(),
                    audit.actedAt(), audit.operatorId().value(), audit.policyRevision());
        }
    }
}
