package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.ApprovalApplicationService;
import com.feige.v2.platform.operation.ApprovalDecision;
import com.feige.v2.platform.operation.ApprovalRequest;
import com.feige.v2.web.config.V2ApprovalJson;
import com.feige.v2.web.error.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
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

/**
 * 管理端审批中心（契约 {@code /api/v2/admin/approvals**}）：申请、复核、列表与详情。
 *
 * <p>订单强操作（{@code POST /api/v2/admin/orders}）不再接受任意 UUID 作为"审批"：
 * 执行时会到本控制器维护的审批单里按"动作码 + 目标 + 金额"三格对齐，并按版本 CAS 把
 * APPROVED 单推进到 EXECUTED。审批单因此是可查、可复核、单次使用的事实，而不是一格文本。
 *
 * <p>权限与订单治理同域（{@code trade.orders}）：能执行强操作的人才能申请/复核；
 * 申请人与复核人不能是同一账号（四眼原则在领域里强制）。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminApprovalController {

    private static final int DEFAULT_LIMIT = 20;

    private final ApprovalApplicationService approvals;

    private final V2AdminErrandPreviewController preview;
    private final V2ApprovalJson json;
    private final com.feige.v2.kernel.tx.UnitOfWork transactions;

    public V2AdminApprovalController(ApprovalApplicationService approvals, V2AdminErrandPreviewController preview,
                                     V2ApprovalJson json, com.feige.v2.kernel.tx.UnitOfWork transactions) {
        this.approvals = approvals;
        this.preview = preview;
        this.json = json;
        this.transactions = transactions;
    }

    @GetMapping("/approvals")
    public ApprovalPageView list(@RequestParam(required = false) String state,
                                 @RequestParam(required = false) String action,
                                 @RequestParam(required = false) String targetId,
                                 @RequestParam(required = false) String cursor,
                                 @RequestParam(defaultValue = "" + DEFAULT_LIMIT) int limit,
                                 HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.moneyOperator(request);
        CursorPage<ApprovalRequest> page = approvals.page(operator, parseState(state), parseAction(action),
                targetId == null || targetId.isBlank() ? null : requireId(targetId), parseCursor(cursor), limit);
        List<ApprovalView> items = page.items().stream()
                .map(item -> view(new ApprovalApplicationService.ApprovalView(item, List.of())))
                .toList();
        return new ApprovalPageView(items, page.nextCursor(), page.hasMore());
    }

    @PostMapping("/approvals")
    @ResponseStatus(HttpStatus.CREATED)
    public ApprovalView create(@RequestBody @Valid ApprovalCreateRequest body, HttpServletRequest request) {
        requireIdempotencyKey(request);
        ActiveTenant operator = V2AdminRequests.moneyOperator(request);
        if (body.targetType() == ApprovalTargetType.ERRAND_ORDER) {
            return transactions.inTransaction(() -> createErrand(operator, body, request));
        }
        ApprovalApplicationService.ApprovalView created = approvals.create(operator,
                new ApprovalApplicationService.CreateApprovalCommand(body.action().actionCode(),
                        body.targetType().wireName(), body.targetId(), body.amountMinor(), body.currency(),
                        body.reason()),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return view(created);
    }

    private ApprovalView createErrand(ActiveTenant actor, ApprovalCreateRequest body, HttpServletRequest request) {
        com.feige.v2.commerce.application.ErrandFundsPreview.Action action;
        try {
            action = com.feige.v2.commerce.application.ErrandFundsPreview.Action.valueOf(body.action().name());
        } catch (IllegalArgumentException legacy) {
            throw ErrorCode.VALIDATION_FAILED.of("请选择具体跑腿处置决定");
        }
        com.feige.v2.kernel.money.Money amount = null;
        if (action == com.feige.v2.commerce.application.ErrandFundsPreview.Action.FORCE_REFUND) {
            if (body.amountMinor() == null || body.currency() == null || !body.currency().matches("[A-Z]{3}")) {
                throw ErrorCode.VALIDATION_FAILED.of("退款审批需要明确金额和币种");
            }
            amount = com.feige.v2.kernel.money.Money.ofMinor(body.amountMinor(),body.currency());
        } else if (body.amountMinor() != null || body.currency() != null) {
            throw ErrorCode.VALIDATION_FAILED.of("派生动作金额由服务端决定");
        }
        var frozen = preview.read(actor,body.targetId(),action,amount);
        if (!frozen.feasible() || !frozen.approvalRequired()) throw ErrorCode.CONFLICT.of("本动作当前不能申请资金审批");
        var commitment = new com.feige.v2.platform.port.ApprovalRepository.ErrandCommitment(
                frozen.orderVersion(),frozen.impactRevision(),json.write(frozen));
        var created = approvals.create(actor,new ApprovalApplicationService.CreateApprovalCommand(action.name(),
                "errand_order",body.targetId(),body.amountMinor(),body.currency(),body.reason()),
                V2AdminRequests.clientIp(request),TraceIdFilter.of(request),commitment);
        return view(created,frozen);
    }

    @GetMapping("/approvals/summary")
    public ApprovalSummaryView summary(HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.moneyOperator(request);
        return new ApprovalSummaryView(approvals.pendingCount(operator));
    }

    @GetMapping("/approvals/{id}")
    public ApprovalView detail(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.moneyOperator(request);
        var approvalId = requireId(id);
        var current = approvals.detail(operator, approvalId);
        var frozen = approvals.errandCommitment(operator,approvalId)
                .map(binding -> json.read(binding.decisionJson(),V2AdminErrandPreviewController.Preview.class))
                .orElse(null);
        return view(current,frozen);
    }

    @PostMapping("/approvals/{id}/decisions")
    public ApprovalView decide(@PathVariable String id, @RequestBody @Valid ApprovalDecisionRequest body,
                               HttpServletRequest request) {
        requireIdempotencyKey(request);
        ActiveTenant operator = V2AdminRequests.moneyOperator(request);
        return view(approvals.decide(operator, requireId(id),
                body.decision() == DecisionKind.APPROVE ? ApprovalRequest.Decision.APPROVE
                        : ApprovalRequest.Decision.REJECT,
                body.comment(), V2AdminRequests.clientIp(request), TraceIdFilter.of(request)));
    }

    // ------------------------------------------------------------------ 视图与入参

    public record ApprovalCreateRequest(@NotNull ApprovalAction action, @NotNull ApprovalTargetType targetType,
                                        @NotNull PublicId targetId, @Positive Long amountMinor,
                                        @Size(max = 3) String currency,
                                        @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    public record ApprovalDecisionRequest(@NotNull DecisionKind decision, @Size(max = 500) String comment) {
    }

    public record ApprovalDecisionView(String id, String actorId, String actorRole, String decision, String comment,
                                       Instant decidedAt) {
    }

    public record ApprovalView(String id, String state, String action, String targetType, String targetId,
                               Long amountMinor, String currency, String reason, int requiredApprovals,
                               int approvedCount, String requestedBy, String requestedRole, Instant requestedAt,
                               Instant expiresAt, Instant executedAt, String executedBy,
                               List<ApprovalDecisionView> decisions,
                               V2AdminErrandPreviewController.Preview errandCommitment) {
    }

    public record ApprovalPageView(List<ApprovalView> items, String nextCursor, boolean hasMore) {
    }

    /** 侧栏角标：只含未过期的待复核存量。 */
    public record ApprovalSummaryView(long pendingCount) {
    }

    /** 可审批的订单动作码：与 {@code AdminAuditService.SensitiveAction} 中 requiresApproval=true 的动作逐字对齐。 */
    public enum ApprovalAction {
        FORCE_REFUND, ESCROW_RELEASE, ORDER_FORCE_COMPLETE, ORDER_FORCE_CANCEL, ORDER_CLOSE,
        ARBITRATION_RULE, ARBITRATION_EXECUTE,
        // P1-03/D2：两个真实出资金的跑腿动作也必须能建单（目标同为 errand_order）。
        ERRAND_DISPUTE_RESOLVE, ERRAND_RIDER_DEFAULT, ERRAND_CONFIRM_DISPUTE_UPHOLD, ERRAND_CONFIRM_DISPUTE_REJECT,
        ERRAND_POSTSALE_DISPUTE_UPHOLD, ERRAND_POSTSALE_DISPUTE_REJECT;

        public String actionCode() {
            return name();
        }
    }

    /** 目标表名：与订单审计的 target_type 同一口径（真实表名）。 */
    public enum ApprovalTargetType {
        SECONDHAND_ORDER("secondhand_order"), ERRAND_ORDER("errand_order");

        private final String wireName;

        ApprovalTargetType(String wireName) {
            this.wireName = wireName;
        }

        public String wireName() {
            return wireName;
        }
    }

    public enum DecisionKind {
        APPROVE, REJECT
    }

    // ------------------------------------------------------------------ 私有

    private static ApprovalView view(ApprovalApplicationService.ApprovalView view) {
        return view(view,null);
    }

    private static ApprovalView view(ApprovalApplicationService.ApprovalView view,
                                     V2AdminErrandPreviewController.Preview frozen) {
        ApprovalRequest request = view.request();
        List<ApprovalDecisionView> decisions = view.decisions().stream().map(V2AdminApprovalController::decision)
                .toList();
        // 出参值域闸（H 段）：state 与 targetType 都是契约必发枚举格，域外值当场 500，
        // 不让页面收到契约说不出来的词再渲染成空白。
        return new ApprovalView(request.id().value(),
                AdminStateVocabulary.requireEmitted("AdminApproval.state", request.state().name()),
                AdminStateVocabulary.requireEmitted("AdminApproval.action", request.action()),
                AdminStateVocabulary.requireEmitted("AdminApproval.targetType", request.targetType()),
                request.targetId().value(), request.amountMinor(), request.currency(),
                request.reason(), request.requiredApprovals(), request.approvedCount(),
                request.requestedBy().value(), request.requestedRole(), request.requestedAt(),
                request.expiresAt(), request.executedAt(),
                request.executedBy() == null ? null : request.executedBy().value(), decisions,frozen);
    }

    private static ApprovalDecisionView decision(ApprovalDecision decision) {
        return new ApprovalDecisionView(decision.id().value(), decision.actorId().value(), decision.actorRole(),
                decision.decision().name(), decision.comment(), decision.decidedAt());
    }

    private static ApprovalRequest.State parseState(String raw) {
        String value = AdminStateVocabulary.requireState("approval", raw);
        return value == null ? null : ApprovalRequest.State.valueOf(value);
    }

    private static String parseAction(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return ApprovalAction.valueOf(raw.trim()).actionCode();
        } catch (IllegalArgumentException unknown) {
            throw ErrorCode.VALIDATION_FAILED.of("action 只支持审批动作目录内的取值", unknown);
        }
    }

    private static PublicId parseCursor(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return requireId(raw);
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    private static void requireIdempotencyKey(HttpServletRequest request) {
        if (com.feige.v2.web.security.V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of("管理端审批写操作必须携带 Idempotency-Key 头");
        }
    }
}
