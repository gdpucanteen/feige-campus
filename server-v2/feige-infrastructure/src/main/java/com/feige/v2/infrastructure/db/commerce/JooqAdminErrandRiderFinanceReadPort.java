package com.feige.v2.infrastructure.db.commerce;

import com.feige.v2.commerce.port.AdminErrandRiderFinanceReadPort;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import java.math.BigDecimal;
import java.util.Objects;
import org.jooq.DSLContext;
import org.jooq.Record;

/** Bounded rider finance projection: one ledger scan and one pending-order aggregate, independent of order count. */
public final class JooqAdminErrandRiderFinanceReadPort implements AdminErrandRiderFinanceReadPort {
    private static final String SUMMARY = """
            with recursive posted as (
                select l.id,l.tenant_id,l.account_id,l.slot,l.currency,l.amount_minor,l.direction initial_direction,
                       l.direction,case s.kind when 'RIDER_EARNING' then 'EARNING'
                           when 'RIDER_COMPENSATION' then 'COMPENSATION' when 'RIDER_DEBIT' then 'DEDUCTION' end bucket
                from settlement_record s
                join ledger_account a on a.tenant_id=s.tenant_id and a.kind='RIDER_EARNING'
                    and a.owner_id=uuid_to_bin(?) and a.currency=s.currency
                    and a.id=case when s.kind='RIDER_DEBIT' then s.payer_account_id else s.payee_account_id end
                join money_ledger_entry l on l.tenant_id=s.tenant_id and l.source_type='SETTLEMENT'
                    and l.source_id=s.id and l.business_event_id=s.business_event_id
                where s.tenant_id=? and s.aggregate_type='ERRAND_ORDER'
                    and s.state in ('SETTLED','REVERSED') and s.kind in ('RIDER_EARNING','RIDER_COMPENSATION','RIDER_DEBIT')
                    and l.slot='AVAILABLE' and l.reversal_of is null and l.amount_minor=s.amount_minor
                    and l.currency=s.currency and l.direction=case when s.kind='RIDER_DEBIT' then 'DEBIT' else 'CREDIT' end
                union all
                select r.id,r.tenant_id,r.account_id,r.slot,r.currency,r.amount_minor,p.initial_direction,r.direction,p.bucket
                from posted p join money_ledger_entry r on r.source_type='REVERSAL' and r.source_id=p.id
                    and r.reversal_of=p.id and r.tenant_id=p.tenant_id and r.account_id=p.account_id
                    and r.slot=p.slot and r.currency=p.currency
            )
            select coalesce((select sum(e.rider_income_minor) from errand_order e
                    where e.tenant_id=? and e.rider_id=uuid_to_bin(?)
                    and (e.order_state like 'COMPLETED%' or e.order_state='POST_COMPLETION_DISPUTE')
                    and e.settlement_state<>'SETTLED' and e.rider_income_minor is not null),0) pending_earning,
                coalesce(sum(case when bucket='EARNING' then
                    case when direction=initial_direction then amount_minor else -amount_minor end else 0 end),0) settled_earning,
                coalesce(sum(case when bucket='COMPENSATION' then
                    case when direction=initial_direction then amount_minor else -amount_minor end else 0 end),0) compensation,
                coalesce(sum(case when bucket='DEDUCTION' then
                    case when direction=initial_direction then amount_minor else -amount_minor end else 0 end),0) deduction,
                coalesce((select min(currency) from ledger_account where tenant_id=? and kind='RIDER_EARNING'
                    and owner_id=uuid_to_bin(?)), 'CNY') currency
            from posted
            """;

    private final DSLContext dsl;

    public JooqAdminErrandRiderFinanceReadPort(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl);
    }

    @Override
    public Summary summary(long tenantId, PublicId riderId) {
        Objects.requireNonNull(riderId, "riderId");
        Record row = dsl.fetchSingle(SUMMARY, riderId.value(), tenantId, tenantId, riderId.value(), tenantId,
                riderId.value());
        String currency = row.get("currency", String.class);
        return new Summary(money(row, "pending_earning", currency), money(row, "settled_earning", currency),
                money(row, "compensation", currency), money(row, "deduction", currency));
    }

    private static Money money(Record row, String field, String currency) {
        Number value = row.get(field, Number.class);
        long minor = value instanceof BigDecimal decimal ? decimal.longValueExact() : value.longValue();
        return Money.ofMinor(minor, currency);
    }
}
