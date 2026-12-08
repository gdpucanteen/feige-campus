package com.feige.v2.web.rest.admin;

import com.feige.v2.commerce.port.AdminErrandFinanceReadPort;
import com.feige.v2.commerce.port.AdminErrandFinanceReadPort.*;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v2/admin/errand/orders/{id}/finance")
public final class V2AdminErrandFinanceController {
    private final AdminErrandFinanceReadPort finance;

    public V2AdminErrandFinanceController(AdminErrandFinanceReadPort finance) {
        this.finance = finance;
    }

    @GetMapping
    public SummaryResponse summary(@PathVariable String id, HttpServletRequest request) {
        var row = finance.summary(V2AdminRequests.moneyOperator(request).tenantId(), parseId(id));
        return new SummaryResponse(row.orderId(), row.orderNo(), row.version(), row.serverNow(), row.orderState(),
                row.paymentState(), row.settlementState(), row.fee().currency(), row.fee().minor(), row.paid().minor(),
                row.refunded().minor(), AdminStateVocabulary.requireEmitted("AdminErrandFinanceSummary.fundingPath", row.fundingPath()),
                row.sourceKind(), row.sourceOrderId(), row.pricingRevision(),
                Amount.of(row.sourceFeeShare()), row.currentRiderId(), Amount.of(row.riderIncomeDue()), Amount.of(row.riderDebitAssessed()),
                Amount.required(row.walletRefundPosted()), Amount.required(row.riderIncomePosted()),
                Amount.required(row.compensationPosted()), Amount.required(row.riderDebitPosted()),
                AdminStateVocabulary.requireEmitted("AdminErrandFinanceSummary.sellerRecoveryStatus",
                        "SELLER_ADVANCE".equals(row.fundingPath()) ? "UNVERIFIED" : "NOT_APPLICABLE"),
                AdminStateVocabulary.requireEmitted("AdminErrandFinanceSummary.withdrawalAttribution", "NO_ORDER_ALLOCATION"),
                AdminStateVocabulary.requireEmitted("AdminErrandFinanceSummary.riderHistoryCoverage", "CURRENT_CONFIRMED_HANDOFF_AND_RECORDED_MOVES"));
    }

    @GetMapping("/facts")
    public FactPage facts(@PathVariable String id, @RequestParam Kind kind,
                      @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "30") int limit,
                      HttpServletRequest request) {
        var page = finance.facts(V2AdminRequests.moneyOperator(request).tenantId(), parseId(id), kind, cursor, limit);
        return new FactPage(page.items().stream().map(FactResponse::of).toList(), page.nextCursor(), page.nextCursor() != null);
    }

    @GetMapping("/actions/{auditLogId}")
    public Action action(@PathVariable String id, @PathVariable String auditLogId, HttpServletRequest request) {
        return finance.action(V2AdminRequests.moneyOperator(request).tenantId(), parseId(id), parseId(auditLogId));
    }

    private static PublicId parseId(String text) {
        try {
            return PublicId.parse(text);
        } catch (IllegalArgumentException invalid) {
            throw ErrorCode.VALIDATION_FAILED.of("无效的事实标识");
        }
    }

    public record Amount(long minor, String currency) {
        static Amount of(Money value) {
            return value == null ? null : required(value);
        }
        static Amount required(Money value) {
            return new Amount(value.minor(), value.currency());
        }
    }

    public record FactPage(java.util.List<FactResponse> items, String nextCursor, boolean hasMore) {}
    public record FactResponse(String factType, String factId, String scope, String state, Instant occurredAt,
            Long amountMinor, String currency, String referenceId, String businessEventId, String category, String relatedRiderId,
            String channelReceiptId, Instant confirmedAt, Amount paymentRefunded, String balanceSlot,
            String compensationCaseId, String compensationCaseState, String domainReceipt) {
        static FactResponse of(Fact fact) {
            return new FactResponse(AdminStateVocabulary.requireEmitted("AdminErrandFinanceFact.factType", fact.factType()),
                    fact.factId(), AdminStateVocabulary.requireEmitted("AdminErrandFinanceFact.scope", fact.scope()),
                    fact.state(), fact.occurredAt(), fact.amount() == null ? null : fact.amount().minor(),
                    fact.amount() == null ? null : fact.amount().currency(), fact.referenceId(), fact.businessEventId(), fact.category(),
                    fact.relatedRiderId(), fact.channelReceiptId(), fact.confirmedAt(), Amount.of(fact.paymentRefunded()),
                    fact.balanceSlot(), fact.compensationCaseId(), fact.compensationCaseState(), fact.domainReceipt());
        }
    }

    public record SummaryResponse(String orderId, String orderNo, long version, Instant serverNow,
            String orderState, String paymentState, String settlementState, String currency, long feeMinor,
            long paidMinor, long refundedMinor, String fundingPath, String sourceKind, String sourceOrderId,
            Integer pricingRevision, Amount sourceFeeShare, String currentRiderId, Amount riderIncomeDue,
            Amount riderDebitAssessed, Amount walletRefundPosted, Amount riderIncomePosted, Amount compensationPosted,
            Amount riderDebitPosted, String sellerRecoveryStatus, String withdrawalAttribution, String riderHistoryCoverage) {}
}
