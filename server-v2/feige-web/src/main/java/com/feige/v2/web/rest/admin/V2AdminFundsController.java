package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.money.application.ReconciliationApplicationService;
import com.feige.v2.money.application.RefundApplicationService;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.ledger.LedgerDirection;
import com.feige.v2.money.domain.ledger.LedgerEntry;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import com.feige.v2.money.domain.reconciliation.CompensationCase;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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
 * 管理端资金流水（契约 {@code GET /api/v2/admin/funds/ledger}）。
 *
 * <p>入款出款一本账：充值（TOP_UP）、支付入账（PAYMENT_CAPTURE）、退款（REFUND）、
 * 提现出款与结算（SETTLEMENT/WITHDRAWAL）、冻结解冻（FREEZE/UNFREEZE）与红冲
 * （REVERSAL）都是同一张追加式分录表上的事实，方向与来源在落账时固化。
 * 本端点按<b>管理员令牌里的租户</b>读当前校区的全部分录——校级管理员天然只见本校区，
 * 平台管理员切到哪个校区就看哪个校区的账；租户不是查询参数，跨校读取结构性不可达。
 *
 * <p>只读端点：资金事实只能由领域写路径产生，这里不提供任何写动作
 * （提现裁决走 {@code V2AdminWithdrawalController}，退款裁决走订单管理）。
 */
@RestController
@RequestMapping("/api/v2/admin/funds")
public class V2AdminFundsController {

    private static final int MAX_PAGE_SIZE =
            com.feige.v2.platform.operation.AdminQueryService.MAX_PAGE_SIZE;

    private final WalletApplicationService wallets;
    private final ReconciliationApplicationService reconciliation;
    private final RefundApplicationService refunds;

    public V2AdminFundsController(WalletApplicationService wallets,
                                  ReconciliationApplicationService reconciliation,
                                  RefundApplicationService refunds) {
        this.wallets = Objects.requireNonNull(wallets, "wallets");
        this.reconciliation = Objects.requireNonNull(reconciliation, "reconciliation");
        this.refunds = Objects.requireNonNull(refunds, "refunds");
    }

    @GetMapping("/ledger")
    public FundsLedgerPage ledger(@RequestParam(required = false) String cursor,
                                  @RequestParam(defaultValue = "20") int limit,
                                  @RequestParam(required = false) LedgerSourceType sourceType,
                                  @RequestParam(required = false) LedgerDirection direction,
                                  HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.moneyOperator(request);
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页大小必须在 1~" + MAX_PAGE_SIZE);
        }
        Set<LedgerSourceType> sourceTypes = sourceType == null ? Set.of() : Set.of(sourceType);
        CursorPage<LedgerEntry> page = wallets.tenantLedgerOf(actor.tenantId(), sourceTypes, direction,
                blankToNull(cursor), limit);
        return new FundsLedgerPage(page.items().stream().map(V2AdminFundsController::viewOf).toList(),
                page.nextCursor(), page.hasMore());
    }

    // ------------------------------------------------------------------ 补偿/差异工单

    /** 工单分页：只读本校；状态可选；ID 倒序游标。 */
    @GetMapping("/compensation-cases")
    public CompensationCasePage compensationCases(@RequestParam(required = false) String cursor,
                                                 @RequestParam(defaultValue = "20") int limit,
                                                 @RequestParam(required = false) CompensationCase.State state,
                                                 HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.moneyOperator(request);
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页大小必须在 1~" + MAX_PAGE_SIZE);
        }
        String trimmed = blankToNull(cursor);
        if (trimmed != null && !PublicId.isValid(trimmed)) {
            throw ErrorCode.VALIDATION_FAILED.of("游标必须是合法的资源 ID");
        }
        Set<CompensationCase.State> states = state == null ? Set.of() : Set.of(state);
        CursorPage<CompensationCase> page = reconciliation.listCasesInTenant(actor.tenantId(), states, trimmed,
                limit);
        return new CompensationCasePage(page.items().stream().map(V2AdminFundsController::caseViewOf).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 单张工单（含解密差异快照）：跨校与不存在同答 404。 */
    @GetMapping("/compensation-cases/{id}")
    public CompensationCaseView compensationCase(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.moneyOperator(request);
        return caseViewOf(reconciliation.requireCaseInTenant(actor.tenantId(), parseId(id)));
    }

    /**
     * 红冲候选原始事件（P0-05）：工单差异主体在本校账本里真实落过的业务事件。
     * 管理端只能从这些候选中选择原事件，不允许自由输入；服务端另有租户 + 归属双校验。
     */
    @GetMapping("/compensation-cases/{id}/original-events")
    public CompensationOriginalEvents compensationOriginalEvents(@PathVariable String id,
                                                                 HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.moneyOperator(request);
        PublicId caseId = parseId(id);
        List<LedgerEntry> entries = reconciliation.originalEventsOfCase(actor.tenantId(), caseId);
        Map<String, CompensationOriginalEvent> byEvent = new LinkedHashMap<>();
        for (LedgerEntry entry : entries) {
            byEvent.putIfAbsent(entry.businessEventId(), new CompensationOriginalEvent(entry.businessEventId(),
                    AdminStateVocabulary.requireEmitted("AdminFundsLedgerEntry.sourceType",
                            entry.sourceType().name(), entry.entryId()),
                    entry.amount().minor(), entry.amount().currency(), entry.occurredAt()));
        }
        return new CompensationOriginalEvents(List.copyOf(byEvent.values()));
    }

    /** 裁决：只改工单状态；需要资金修正时再调 reverse。 */
    @PostMapping("/compensation-cases/{id}/resolve")
    public CompensationCaseView resolveCompensationCase(@PathVariable String id,
                                                        @RequestBody @Valid ResolveRequest body,
                                                        HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.moneyOperator(request);
        PublicId caseId = parseId(id);
        reconciliation.requireCaseInTenant(actor.tenantId(), caseId);
        CompensationCase resolved = reconciliation.resolveCase(caseId, actor.actorId(), body.approved(),
                body.note(), body.expectedVersion());
        return caseViewOf(resolved);
    }

    /** 人工红冲：唯一资金修正出口，必须携带已存在的工单；幂等键由请求体给定。 */
    @PostMapping("/compensation-cases/{id}/reverse")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reverseCompensationCase(@PathVariable String id,
                                        @RequestBody @Valid ReverseRequest body,
                                        HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.moneyOperator(request);
        PublicId caseId = parseId(id);
        reconciliation.requireCaseInTenant(actor.tenantId(), caseId);
        reconciliation.reverseAsCompensation(body.originalBusinessEventId(), body.reversalBusinessEventId(),
                caseId, actor.actorId(), body.reason());
    }

    // ------------------------------------------------------------------ 退款人工出口

    /** 人工重试：工单接管/已成功的退款按领域错误如实拒绝。 */
    @PostMapping("/refunds/{id}/retry")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void retryRefund(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.moneyOperator(request);
        PublicId refundId = parseId(id);
        refunds.findForTenant(actor.tenantId(), refundId);
        refunds.retryRefund(refundId, actor.actorId());
    }

    /** 工单裁决“不再退”：把待退科目冻结资金红冲回来源账户。 */
    @PostMapping("/refunds/{id}/release-reservation")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void releaseRefundReservation(@PathVariable String id,
                                        @RequestBody @Valid ReleaseRequest body,
                                        HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.moneyOperator(request);
        PublicId refundId = parseId(id);
        refunds.findForTenant(actor.tenantId(), refundId);
        refunds.releaseReservation(refundId, actor.actorId(), body.reason());
    }

    private static PublicId parseId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("资源 ID 必须是合法 UUID");
        }
        return PublicId.parse(raw);
    }

    private static CompensationCaseView caseViewOf(CompensationCase item) {
        return new CompensationCaseView(item.caseId().value(),
                AdminStateVocabulary.requireEmitted("AdminCompensationCase.kind", item.kind().name(),
                        item.caseId()),
                item.subjectType(), item.subjectId().value(), item.discrepancyAmount() == null ? null
                        : item.discrepancyAmount().minor(), item.discrepancyAmount() == null ? null
                        : item.discrepancyAmount().currency(), item.detail(),
                AdminStateVocabulary.requireEmitted("AdminCompensationCase.state", item.state().name(),
                        item.caseId()),
                item.assignee() == null ? null : item.assignee().value(), item.resolutionNote(),
                item.openedAt(), item.updatedAt(), item.version());
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }

    /**
     * 契约 {@code AdminFundsLedgerEntry}：分录事实原样下发——金额恒正、方向由
     * {@code direction} 表达；{@code balanceAfter} 是该分录落账后的账户槽位余额。
     * 账户/操作者是内部标识，只给可读的短后缀用于人工核对，不下发全量 UUID。
     */
    private static FundsLedgerEntryView viewOf(LedgerEntry entry) {
        return new FundsLedgerEntryView(
                entry.entryId().value(),
                entry.occurredAt(),
                AdminStateVocabulary.requireEmitted("AdminFundsLedgerEntry.direction", entry.direction().name(),
                        entry.entryId()),
                AdminStateVocabulary.requireEmitted("AdminFundsLedgerEntry.slot", entry.slot().name(),
                        entry.entryId()),
                AdminStateVocabulary.requireEmitted("AdminFundsLedgerEntry.sourceType", entry.sourceType().name(),
                        entry.entryId()),
                entry.businessEventId(),
                entry.amount().minor(),
                entry.amount().currency(),
                entry.balanceAfter().minor(),
                tail(entry.accountId().value()),
                entry.operatorId() == null ? null : tail(entry.operatorId().value()),
                entry.reversalOf() == null ? null : tail(entry.reversalOf().value()));
    }

    private static String tail(String id) {
        return id.length() <= 8 ? id : id.substring(id.length() - 8);
    }

    /** 契约 {@code AdminCompensationCase}；detail 是解密后的差异快照（仅管理端可见）。 */
    public record CompensationCaseView(String id, String kind, String subjectType, String subjectId,
                                       Long amountMinor, String currency, String detail, String state,
                                       String assigneeId, String resolutionNote, Instant openedAt,
                                       Instant updatedAt, long version) {
    }

    /** 契约 {@code AdminCompensationCaseListResponse}。 */
    public record CompensationCasePage(java.util.List<CompensationCaseView> items, String nextCursor,
                                       boolean hasMore) {
    }

    /** 契约 {@code AdminCompensationOriginalEvent}：工单差异主体在账本里真实落过的业务事件。 */
    public record CompensationOriginalEvent(String businessEventId, String sourceType, Long amountMinor,
                                            String currency, Instant occurredAt) {
    }

    /** 契约 {@code AdminCompensationOriginalEventListResponse}。 */
    public record CompensationOriginalEvents(List<CompensationOriginalEvent> items) {
    }

    /** 契约 {@code AdminCompensationCaseResolveRequest}。 */
    public record ResolveRequest(boolean approved,
                                 @NotBlank @Size(min = 2, max = 1024) String note,
                                 long expectedVersion) {
    }

    /** 契约 {@code AdminCompensationReverseRequest}。 */
    public record ReverseRequest(@NotBlank String originalBusinessEventId,
                                 @NotBlank String reversalBusinessEventId,
                                 @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /** 契约 {@code AdminRefundReleaseRequest}。 */
    public record ReleaseRequest(@NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /** 契约 {@code FundsLedgerPage}。 */
    public record FundsLedgerPage(java.util.List<FundsLedgerEntryView> items, String nextCursor,
                                  boolean hasMore) {
    }

    /** 契约 {@code AdminFundsLedgerEntry}。 */
    public record FundsLedgerEntryView(String entryId,
                                       java.time.Instant occurredAt,
                                       String direction,
                                       String slot,
                                       String sourceType,
                                       String businessEventId,
                                       long amountMinor,
                                       String currency,
                                       long balanceAfterMinor,
                                       String accountTail,
                                       String operatorTail,
                                       String reversalOfTail) {
    }
}
