package com.feige.v2.commerce.port;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import java.time.Instant;
import java.util.List;

/** 财务岗位的订单级投影，金额各自保留所属事实及币种。 */
public interface AdminErrandFinanceReadPort {
    enum Kind { PAYMENTS, REFUNDS, SETTLEMENTS, LEDGER, RIDERS, AUDIT }

    record Summary(String orderId, String orderNo, long version, Instant serverNow,
                   String orderState, String paymentState, String settlementState,
                   String fundingPath, String sourceKind, String sourceOrderId, Integer pricingRevision,
                   Money fee, Money paid, Money refunded, Money sourceFeeShare, String currentRiderId,
                   Money riderIncomeDue, Money riderDebitAssessed, Money walletRefundPosted,
                   Money riderIncomePosted, Money compensationPosted, Money riderDebitPosted) {}

    record Fact(String factType, String factId, String scope, String state, Instant occurredAt, Money amount,
                String referenceId, String businessEventId, String category, String relatedRiderId,
                String channelReceiptId, Instant confirmedAt, Money paymentRefunded, String balanceSlot,
                String compensationCaseId, String compensationCaseState, String domainReceipt) {}
    record Page(List<Fact> items, String nextCursor) {
        public Page {
            items = List.copyOf(items);
        }
    }
    record Action(String auditLogId, String action, Instant occurredAt, String outcome) {}

    Summary summary(long tenant, PublicId order);
    Page facts(long tenant, PublicId order, Kind kind, String cursor, int limit);
    Action action(long tenant, PublicId order, PublicId auditId);
}
