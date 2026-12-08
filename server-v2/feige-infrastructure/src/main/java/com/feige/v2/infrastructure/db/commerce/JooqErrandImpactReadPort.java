package com.feige.v2.infrastructure.db.commerce;

import com.feige.v2.commerce.port.ErrandImpactReadPort;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.jooq.DSLContext;
import org.jooq.Record;

public final class JooqErrandImpactReadPort implements ErrandImpactReadPort {
    private final DSLContext sql;
    private final boolean locking;
    public JooqErrandImpactReadPort(DSLContext sql) { this(sql, false); }
    private JooqErrandImpactReadPort(DSLContext sql, boolean locking) { this.sql = sql; this.locking = locking; }
    private String lock() { return locking ? " for update" : ""; }
    @Override public ErrandImpactReadPort forExecution() { return new JooqErrandImpactReadPort(sql, true); }
    @Override public void lockRider(long tenant,PublicId rider) {
        if(rider!=null) sql.fetch("select account_id from errand_rider_profile where tenant_id=? and account_id=uuid_to_bin(?) for update",tenant,rider.value());
    }
    @Override public void lockSource(long tenant, PublicId sourceId) {
        if (sourceId != null) {
            sql.fetch("select id from secondhand_order where tenant_id=? and id=uuid_to_bin(?) for update",tenant,sourceId.value());
            sql.fetch("select order_id from secondhand_fee_snapshot where tenant_id=? and order_id=uuid_to_bin(?) for update",tenant,sourceId.value());
        }
    }

    @Override
    public AccessRoot accessRoot(long tenant, PublicId order) {
        var row = sql.fetchOne("""
                select payment_state,order_state,(rider_id is not null) assigned,
                       (covered_by_source_order or seller_payout_advance) funded_elsewhere,fee_minor,currency
                from errand_order where tenant_id=? and id=uuid_to_bin(?)
                """, tenant,order.value());
        if (row == null) return null;
        var state = com.feige.v2.commerce.domain.errand.ErrandOrderState.valueOf(str(row,"order_state"));
        return new AccessRoot(com.feige.v2.commerce.domain.support.PaymentState.valueOf(str(row,"payment_state")).fundsArrived(),
                com.feige.v2.commerce.domain.errand.ErrandOrder.compensatesRiderOnCancel(state,
                        row.get("assigned",Boolean.class),row.get("funded_elsewhere",Boolean.class),amount(row,"fee_minor")));
    }

    @Override
    public Dispute dispute(long tenant, PublicId order, String kind) {
        var row = sql.fetchOne("""
                select bin_to_uuid(id) id, status, version from errand_dispute
                where tenant_id=? and order_id=uuid_to_bin(?) and kind=?
                """ + lock(), tenant, order.value(), kind);
        return row == null ? null : new Dispute(str(row,"id"), str(row,"status"), row.get("version", Long.class));
    }

    @Override
    public Source source(long tenant, PublicId order, boolean sourceTicket, boolean advance) {
        var root = sql.fetchOne(ErrandFinanceFactQueries.ROOT + lock(), tenant, order.value());
        if (root == null) return null;
        String sourceId = sourceTicket || advance ? str(root,"source_id") : order.value();
        if (sourceId == null) return null;
        if (advance) {
            var move = sql.fetchOne("""
                    select 1 from trade_order_move where tenant_id=? and aggregate_type='errand_order'
                        and aggregate_id=uuid_to_bin(?) and action='errand.payment-advanced-by-platform'
                        and approval_ref=? limit 1
                    """ + lock(),tenant,order.value(),"ADVANCED-BY-PLATFORM:" + sourceId);
            Money registered = move != null && root.get("source_pricing_revision", Integer.class) != null
                    ? amount(root,"fee_minor") : null;
            return new Source(sourceId,registered,null,null,null);
        }
        var rows = sql.fetch("""
                select bin_to_uuid(p.id) id,bin_to_uuid(p.payer_id) payer_id,p.amount_minor,p.currency
                  from payment_order p join errand_order e on e.tenant_id=p.tenant_id and e.id=uuid_to_bin(?)
                  join ledger_account w on w.id=e.payer_account_id and w.tenant_id=e.tenant_id
                      and w.owner_id=p.payer_id and w.currency=p.currency and w.kind='USER_WALLET'
                  join ledger_account h on h.id=e.holding_account_id and h.tenant_id=e.tenant_id
                      and h.kind='PLATFORM_ESCROW' and h.currency=p.currency
                  where p.tenant_id=? and p.biz_type=? and p.biz_id=uuid_to_bin(?)
                  and p.paid_at is not null and p.state in ('PAID','REFUNDED_PARTIAL','REFUNDED_FULL')
                  order by p.id limit 2
                """ + lock(),order.value(),tenant,sourceTicket ? "SECONDHAND" : "ERRAND",sourceId);
        var pay = rows.size() == 1 ? rows.getFirst() : null;
        return new Source(sourceId, sourceTicket ? amount(root,"share_minor") : null,
                pay == null ? null : str(pay,"id"),pay == null ? null : amount(pay,"amount_minor"),
                pay == null ? null : str(pay,"payer_id"));
    }

    @Override
    public String riderAccount(long tenant, PublicId rider, String currency) {
        var row = sql.fetchOne("""
                select bin_to_uuid(id) from ledger_account where tenant_id=? and owner_id=uuid_to_bin(?)
                and kind='RIDER_EARNING' and currency=?
                """ + lock(),tenant,rider.value(),currency);
        return row == null ? null : row.get(0,String.class);
    }

    @Override
    public Command command(long tenant, PublicId order, String eventId) {
        var row = sql.fetchOne("""
                select kind,amount_minor,currency,bin_to_uuid(payer_account_id) payer,
                       bin_to_uuid(payee_account_id) payee,state from commerce_settlement_command
                where tenant_id=? and aggregate_type='ERRAND_ORDER' and aggregate_id=uuid_to_bin(?)
                    and business_event_id=?
                """ + lock(),tenant,order.value(),eventId);
        return row == null ? null : new Command(str(row,"kind"),amount(row,"amount_minor"),str(row,"payer"),
                str(row,"payee"),str(row,"state"));
    }

    @Override
    public Observed observed(long tenant, PublicId order, String eventId, String currency) {
        // 展示性历史不参与执行承诺，不与资金 worker 的结算记录/账户锁形成反序。
        if(locking) return new Observed(null,null,false);
        var settlement = sql.fetchOne("""
                select state from settlement_record where tenant_id=? and aggregate_type='ERRAND_ORDER'
                    and aggregate_id=uuid_to_bin(?) and business_event_id=?
                """ + lock(),tenant,order.value(),eventId);
        var posted = sql.fetchOne(ErrandFinanceFactQueries.postedForEvent(), tenant, order.value(), currency, eventId);
        boolean receipt = sql.fetchOne("""
                select 1 from trade_order_move where tenant_id=? and aggregate_type='errand_order'
                and aggregate_id=uuid_to_bin(?) and approval_ref=?
                and action in ('errand.refund-receipt','errand.settlement-receipt')
                limit 1
                """,tenant,order.value(),eventId) != null;
        return new Observed(settlement == null ? null : str(settlement,"state"),
                posted == null ? null : Money.ofMinor(posted.get("total",java.math.BigDecimal.class).longValueExact(),currency),
                receipt);
    }

    private static String str(Record row,String field) { return row.get(field,String.class); }
    private static Money amount(Record row,String field) {
        Long minor = row.get(field,Long.class);
        return minor == null ? null : Money.ofMinor(minor,str(row,"currency"));
    }
}
