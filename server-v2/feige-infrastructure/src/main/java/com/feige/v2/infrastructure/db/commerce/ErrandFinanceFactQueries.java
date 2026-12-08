package com.feige.v2.infrastructure.db.commerce;

/** SQL projections list only financial facts. Each upstream CTE is scoped before joining its children. */
final class ErrandFinanceFactQueries {
    private ErrandFinanceFactQueries() {}

    static final String ROOT = """
            select bin_to_uuid(e.id) order_id, e.order_no, e.version, e.order_state, e.payment_state,
                   e.settlement_state, e.currency, e.fee_minor, e.paid_minor, e.refunded_minor,
                   e.rider_income_minor, e.rider_debit_minor, bin_to_uuid(e.rider_id) rider,
                   e.source_kind, bin_to_uuid(s.id) source_id, e.source_pricing_revision,
                   e.covered_by_source_order covered, e.seller_payout_advance advance,
                   case when e.covered_by_source_order=1 and f.currency=e.currency
                        and f.errand_fee_minor=e.fee_minor then f.errand_fee_minor end share_minor
            from errand_order e
            left join secondhand_order s on e.source_kind='SECONDHAND_ORDER' and s.id=e.source_order_id
                 and s.tenant_id=e.tenant_id
            left join secondhand_fee_snapshot f on f.tenant_id=s.tenant_id and f.order_id=s.id
            where e.tenant_id=? and e.id=uuid_to_bin(?)
            """;

    // The participant leg determines each bucket. Follow reversal links on that same account and slot.
    static final String POSTED = posted("");
    static String postedForEvent() { return posted(" and s.business_event_id=? "); }

    private static String posted(String eventFilter) { return """
            with recursive posted as (select l.id,l.tenant_id,l.account_id,l.slot,l.currency,l.amount_minor,
                l.direction initial_direction,l.direction,case
                when s.kind='ESCROW_REFUND' then 'WALLET_REFUND'
                when s.kind='RIDER_DEBIT' then 'RIDER_DEBIT'
                when s.business_event_id=concat(bin_to_uuid(s.aggregate_id),':RIDER_COMPENSATION')
                     then 'COMPENSATION'
                when s.business_event_id=concat(bin_to_uuid(s.aggregate_id),':RIDER_EARNING')
                     then 'EARNING' end bucket
            from settlement_record s join money_ledger_entry l on l.tenant_id=s.tenant_id
                and l.source_type='SETTLEMENT' and l.source_id=s.id and l.business_event_id=s.business_event_id
            join ledger_account a on a.tenant_id=l.tenant_id and a.id=l.account_id
            where s.tenant_id=? and s.aggregate_type='ERRAND_ORDER' and s.aggregate_id=uuid_to_bin(?)
              and s.state in ('SETTLED','REVERSED') and s.currency=? and s.kind in ('ESCROW_REFUND','RIDER_EARNING','RIDER_DEBIT')
                  %s and l.slot='AVAILABLE' and l.reversal_of is null and l.amount_minor=s.amount_minor
                  and l.currency=s.currency and a.kind=case when s.kind='ESCROW_REFUND' then 'USER_WALLET'
                      else 'RIDER_EARNING' end
                  and l.account_id=case when s.kind='RIDER_DEBIT' then s.payer_account_id else s.payee_account_id end
                  and l.direction=case when s.kind='RIDER_DEBIT' then 'DEBIT' else 'CREDIT' end
            union all select r.id,r.tenant_id,r.account_id,r.slot,r.currency,r.amount_minor,p.initial_direction,
                r.direction,p.bucket from posted p join money_ledger_entry r on r.source_type='REVERSAL'
                and r.source_id=p.id and r.reversal_of=p.id and r.tenant_id=p.tenant_id and r.account_id=p.account_id
                and r.slot=p.slot and r.currency=p.currency)
            select bucket,sum(case when direction=initial_direction then amount_minor else -amount_minor end) total
            from posted group by bucket
            """.replace("%s", eventFilter); }

    // Four bound values: tenant, order, payment business type and its verified business ID.
    static final String CONTEXT = """
            with ctx as (select cast(? as signed) tenant, uuid_to_bin(?) oid, ? biz, uuid_to_bin(?) bid),
            payments as (select p.id,p.tenant_id,p.state,p.amount_minor,p.currency,p.refunded_amount_minor,
                p.paid_at,p.created_at,p.channel from payment_order p where p.tenant_id=(select tenant from ctx)
                and p.biz_type=(select biz from ctx) and p.biz_id=(select bid from ctx)),
            refunds as (select r.id,r.tenant_id,r.payment_order_id,r.state,r.amount_minor,r.currency,r.created_at,
                r.channel_refund_id,r.succeeded_at,r.compensation_case_id from payments p join refund_order r
                on r.tenant_id=p.tenant_id and r.payment_order_id=p.id),
            settlements as (select s.id,s.tenant_id,s.business_event_id,s.kind,s.amount_minor,s.currency,s.state,
                s.requested_at,s.applied_at from ctx c join settlement_record s on s.tenant_id=c.tenant
                and s.aggregate_type='ERRAND_ORDER' and s.aggregate_id=c.oid
                and s.kind in ('ESCROW_REFUND','RIDER_EARNING','RIDER_DEBIT'))
            """;

    static final String PAYMENTS = """
            select 'PAYMENT' fact_type, bin_to_uuid(id) fact_id, state, created_at occurred_at,
                amount_minor,currency,channel category,refunded_amount_minor,paid_at confirmed_at
            from payments
            """;

    static final String REFUNDS = """
            select 'REFUND' fact_type,bin_to_uuid(r.id) fact_id,r.state,r.created_at occurred_at,r.amount_minor,
                r.currency,bin_to_uuid(r.payment_order_id) reference_id,
                case when r.state='SUCCEEDED' and r.succeeded_at is not null and nullif(r.channel_refund_id,'') is not null
                     then 'CHANNEL_CONFIRMED' else 'CHANNEL_UNVERIFIED' end category,
                r.channel_refund_id channel_receipt_id,r.succeeded_at confirmed_at,
                bin_to_uuid(k.id) case_id,k.state case_state
            from refunds r left join compensation_case k on k.tenant_id=r.tenant_id and k.id=r.compensation_case_id
                and k.aggregate_type='refund_order' and k.aggregate_id=r.id
            """;

    static final String SETTLEMENTS = """
            select 'COMMAND' fact_type,q.business_event_id fact_id,q.state,q.requested_at occurred_at,
                q.amount_minor,q.currency,q.business_event_id business_event_id,q.kind category,q.applied_at confirmed_at,
                case when q.kind='ESCROW_REFUND' or (q.kind='RIDER_EARNING' and q.business_event_id=
                    concat(bin_to_uuid(q.aggregate_id),':RIDER_EARNING')) then
                    case when exists(select 1 from trade_order_move m where m.tenant_id=q.tenant_id
                        and m.aggregate_type='errand_order' and m.aggregate_id=q.aggregate_id
                        and m.action=case when q.kind='ESCROW_REFUND' then 'errand.refund-receipt'
                                          else 'errand.settlement-receipt' end
                        and m.approval_ref=q.business_event_id) then 'RECORDED' else 'UNVERIFIED' end
                end domain_receipt
            from ctx c join commerce_settlement_command q on q.tenant_id=c.tenant and q.aggregate_type='ERRAND_ORDER'
                and q.aggregate_id=c.oid and q.kind in ('ESCROW_REFUND','RIDER_EARNING','RIDER_DEBIT')
            union all
            select 'SETTLEMENT',bin_to_uuid(s.id),s.state,s.requested_at,s.amount_minor,s.currency,
                s.business_event_id,s.kind,s.applied_at,null from settlements s
            union all
            select 'COMPENSATION_CASE',bin_to_uuid(k.id),k.state,k.opened_at,k.amount_minor,k.currency,
                null,k.kind,k.closed_at,null from ctx c join compensation_case k on k.tenant_id=c.tenant
                and k.aggregate_type='ERRAND_ORDER' and k.aggregate_id=c.oid
            """;

    static final String LEDGER = """
            with recursive entries as (
            select l.id,l.tenant_id,l.account_id,l.direction,l.occurred_at,l.amount_minor,l.currency,l.source_id,
                l.source_type,l.slot,sources.payment_scope
            from (select id,tenant_id,'SETTLEMENT' source_type,0 payment_scope from settlements
                  union all select id,tenant_id,'PAYMENT_CAPTURE',1 from payments
                  union all select id,tenant_id,'REFUND',1 from refunds) sources
            join money_ledger_entry l on l.tenant_id=sources.tenant_id and l.source_type=sources.source_type
                and l.source_id=sources.id
            union all select r.id,r.tenant_id,r.account_id,r.direction,r.occurred_at,r.amount_minor,r.currency,
                r.source_id,r.source_type,r.slot,e.payment_scope from entries e join money_ledger_entry r
                on r.source_type='REVERSAL' and r.source_id=e.id and r.reversal_of=e.id and r.tenant_id=e.tenant_id
                and r.account_id=e.account_id and r.slot=e.slot and r.currency=e.currency)
            select 'ENTRY' fact_type,bin_to_uuid(id) fact_id,direction state,occurred_at,amount_minor,currency,
                bin_to_uuid(source_id) reference_id,source_type category,slot balance_slot,payment_scope from entries
            """;

    static final String RIDERS = """
            select 'HANDOFF' fact_type,bin_to_uuid(h.id) fact_id,h.status state,h.to_confirmed_at occurred_at,
                bin_to_uuid(h.from_rider) reference_id,bin_to_uuid(h.to_rider) related_rider_id
            from ctx c join errand_handoff h on h.tenant_id=c.tenant and h.order_id=c.oid
                and h.status='CONFIRMED' and h.to_confirmed_at is not null
            union all
            select 'MOVE',bin_to_uuid(m.id),m.action,m.moved_at,null,bin_to_uuid(m.operator_id)
            from ctx c join trade_order_move m on m.tenant_id=c.tenant and m.aggregate_type='errand_order'
                and m.aggregate_id=c.oid and m.action in ('errand.accept','errand.released')
            """;

    static final String AUDIT = """
            select 'AUDIT' fact_type,bin_to_uuid(a.id) fact_id,a.outcome state,a.occurred_at,a.action category
            from ctx c join operation_audit a on a.tenant_id=c.tenant and a.target_type='errand_order'
                and a.target_id=bin_to_uuid(c.oid)
            """;
}
