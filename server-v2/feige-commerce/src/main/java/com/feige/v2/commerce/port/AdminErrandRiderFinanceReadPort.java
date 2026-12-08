package com.feige.v2.commerce.port;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/** Rider scoped financial totals for the admin PC view. Ledger values are net of linked reversals. */
public interface AdminErrandRiderFinanceReadPort {
    record Summary(Money pendingEarning, Money settledEarning, Money compensation, Money deduction) {}

    Summary summary(long tenantId, PublicId riderId);
}
