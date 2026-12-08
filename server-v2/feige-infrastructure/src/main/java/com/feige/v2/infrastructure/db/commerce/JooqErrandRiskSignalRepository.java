package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.commerce.domain.errand.ErrandSlaLayer.*;
import static com.feige.v2.commerce.port.ErrandRiskSignalRepository.RiskType.*;
import static org.jooq.impl.DSL.*;

import com.feige.v2.commerce.domain.errand.ErrandSlaLayer;
import com.feige.v2.commerce.port.ErrandRiskSignalRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import java.time.*;
import java.util.*;
import org.jooq.*;

/** MySQL DATETIME(6) values represent UTC. Each projection runs in one statement. */
public final class JooqErrandRiskSignalRepository implements ErrandRiskSignalRepository {
    private static final Table<?> ORDERS = table(name("errand_order"));
    private static final Field<byte[]> ID = field(name("errand_order", "id"), byte[].class);
    private static final Field<Long> TENANT = field(name("errand_order", "tenant_id"), Long.class);
    private static final String ACTIVE = "errand_order.order_state in ('UNPAID','PAID','ACCEPTED','PICKED_UP','DELIVERED_AWAITING_CONFIRMATION','DISPUTED')";
    private static final String DISPUTE = " from errand_dispute d where d.tenant_id=errand_order.tenant_id and d.order_id=errand_order.id and d.status='OPEN'";
    private static final String HANDOFF = " from errand_handoff h where h.tenant_id=errand_order.tenant_id and h.order_id=errand_order.id and h.status='OFFERED'";
    private static final String REFUND = "errand_order.payment_state='REFUND_REQUESTED' and errand_order.pending_refund_ticket is not null";
    private static final String COMMAND = """
             from commerce_settlement_command c where c.tenant_id=errand_order.tenant_id
              and c.aggregate_id=errand_order.id and c.kind='ESCROW_REFUND'
              and c.business_event_id=concat(bin_to_uuid(errand_order.id),':ESCROW_REFUND:',bin_to_uuid(errand_order.pending_refund_ticket))
            """;
    private static final String REFUND_CLOCK = """
             from errand_refund_clock f where f.tenant_id=errand_order.tenant_id and f.order_id=errand_order.id
              and f.business_event_id=concat(bin_to_uuid(errand_order.id),':ESCROW_REFUND:',bin_to_uuid(errand_order.pending_refund_ticket))
            """;
    private static final String BLOCK = "errand_order.auto_completion_block_reason <> 'NONE'";
    private static final String PAYMENT = """
            (select min(case when p.state='PAID' then p.paid_at else p.expires_at end)
             from payment_order p where p.live_escrow_biz_key=concat(errand_order.tenant_id,':ERRAND:',hex(errand_order.id))
               and p.tenant_id=errand_order.tenant_id and p.biz_id=errand_order.id
               and p.biz_type='ERRAND' and p.channel in ('WECHAT','WECHAT_FALLBACK','TIANQUE')
               and p.state in ('PAID','AUTHORIZED','CREATED'))
            """;
    private static final Field<String> SOURCE_CASE = field("""
            (select case when d.has_open_case is null or not (
                     d.open_case_document_sha256 <=> unhex(sha2(d.arbitrations_ciphertext,256)))
                     then 'SOURCE_FACTS_UNCONFIRMED' when d.has_open_case then 'SOURCE_DISPUTE_OPEN' end
             from secondhand_order_arbitration d
             where d.order_id=errand_order.source_order_id and d.tenant_id=errand_order.tenant_id)
            """, String.class);

    private static final Field<LocalDateTime> REFUND_UPDATED = date("(select c.updated_at" + COMMAND + ")");
    private final DSLContext dsl;
    private final long retryMicros;


    public JooqErrandRiskSignalRepository(DSLContext dsl, Duration settlementRetryDelay) {
        this.dsl = Objects.requireNonNull(dsl);
        if (settlementRetryDelay.isNegative()) throw new IllegalArgumentException("negative retry delay");
        this.retryMicros = settlementRetryDelay.toNanos() / 1000;
    }

    @Override
    public CursorPage<Candidate> candidates(String cursor, int limit) {
        if (limit < 1 || limit > 200) throw new IllegalArgumentException("limit must be 1..200");
        var eligible = condition(ACTIVE).or(condition(BLOCK)).or(condition(REFUND))
                .or(condition("errand_order.payment_state in ('UNPAID','AUTHORIZED') and " + PAYMENT + " is not null"))
                .or(condition("exists(select 1" + DISPUTE + ")"))
                .or(condition("exists(select 1" + HANDOFF + ")"))
                .or(condition("exists(select 1 from errand_sla_task t where t.tenant_id=errand_order.tenant_id and t.order_id=errand_order.id and t.status='OPEN')"));
        if (cursor != null) eligible = eligible.and(ID.gt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        var rows = dsl.select(TENANT, ID).from(ORDERS).where(eligible).orderBy(ID).limit(limit + 1)
                .fetch(r -> new Candidate(r.value1(), PublicId.of(UuidBytes.fromBytes(r.value2()))));
        if (rows.size() <= limit) return CursorPage.of(rows, null);
        return CursorPage.of(rows.subList(0, limit), rows.get(limit - 1).orderId().value());
    }

    private record Rule(RiskType type, Condition active, Field<LocalDateTime> deadline, ErrandSlaLayer layer) {}

    /** Correlated predicate for queries whose outer table is the unaliased errand_order. */
    public Condition activeRiskCondition(Instant now) {
        return or(rules(now).stream().map(Rule::active).toList());
    }

    @Override
    public List<Signal> signals(long tenantId, PublicId orderId, Instant now) {
        var candidate = new Candidate(tenantId, orderId);
        return signalsFor(List.of(candidate), now).get(candidate);
    }

    @Override
    public Map<Candidate,List<Signal>> signalsFor(List<Candidate> candidates, Instant now) {
        if (candidates.size() > 200) throw new IllegalArgumentException("maximum 200 candidates");
        if (candidates.isEmpty()) return Map.of();
        var result = new LinkedHashMap<Candidate,List<Signal>>();
        for (var candidate : candidates) result.put(candidate, List.of());
        var keys = result.keySet().stream().map(c -> row(c.tenantId(), UuidBytes.toBytes(c.orderId().uuid()))).toList();
        var rules = rules(now);
        var columns = new ArrayList<SelectField<?>>();
        for (var rule : rules) {
            columns.add(field(rule.active()));
            columns.add(rule.deadline());
        }
        var refundState = field("coalesce((select c.state" + COMMAND + "), 'COMMAND_MISSING')", String.class)
                .as("refund_command_state");
        columns.add(refundState);
        columns.add(REFUND_UPDATED);
        columns.add(SOURCE_CASE);
        columns.add(TENANT);
        columns.add(ID);
        for (var row : dsl.select(columns).from(ORDERS).where(row(TENANT,ID).in(keys)).fetch()) {
            var candidate = new Candidate(row.get(TENANT), PublicId.of(UuidBytes.fromBytes(row.get(ID))));
            result.put(candidate, readSignals(row, rules, now, refundState));
        }
        return Map.copyOf(result);
    }

    private List<Signal> readSignals(org.jooq.Record row, List<Rule> rules, Instant now, Field<String> refundState) {
        var hits = new ArrayList<Signal>();
        for (int i = 0; i < rules.size(); i++) {
            if (!Boolean.TRUE.equals(row.get(i * 2, Boolean.class))) continue;
            var rule = rules.get(i);
            var time = row.get(i * 2 + 1, LocalDateTime.class);
            Instant deadline = time == null ? null : time.toInstant(ZoneOffset.UTC);
            var layer = rule.type() == ACCEPT_DUE_SOON && !now.isBefore(deadline) ? BREACH : rule.layer();
            var updated = rule.type() == REFUND_UNCONFIRMED ? row.get(REFUND_UPDATED) : null;
            hits.add(new Signal(rule.type(), deadline, layer,
                    switch (rule.type()) {
                        case REFUND_UNCONFIRMED -> row.get(refundState);
                        case SOURCE_ABNORMAL -> row.get(SOURCE_CASE);
                        default -> null;
                    }, updated == null ? null : updated.toInstant(ZoneOffset.UTC)));
        }
        return List.copyOf(hits);
    }

    private static Field<LocalDateTime> date(String sql) {
        return field(sql, LocalDateTime.class);
    }

    private List<Rule> rules(Instant now) {
        var time = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        var accept = date("timestampadd(minute,errand_order.accept_window_minutes,errand_order.paid_at)");
        var pickup = date("timestampadd(minute,errand_order.pickup_window_minutes,errand_order.accepted_at)");
        var delivery = date("timestampadd(minute,errand_order.delivery_window_minutes,errand_order.picked_up_at)");
        var warn = field("timestampadd(second,-least(300,6*errand_order.accept_window_minutes),{0})", LocalDateTime.class, accept);
        var accepted = condition("errand_order.order_state='ACCEPTED' and errand_order.rider_id is not null");
        var pickedUp = condition("errand_order.order_state='PICKED_UP' and errand_order.rider_id is not null");
        var fulfillment = when(accepted,pickup).when(pickedUp,delivery);
        var handoffConflict = condition("exists(select 1" + HANDOFF + " and (not(h.from_rider <=> errand_order.rider_id) or h.stage <> errand_order.order_state))");
        var payment = date(PAYMENT);
        // A migrated clock with no verified start stays under review even after command reconstruction.
        var refundBase = date("case when exists(select 1" + REFUND_CLOCK + ") then (select f.requested_at"
                + REFUND_CLOCK + ") else coalesce((select c.requested_at" + COMMAND + "),errand_order.cancelled_at) end");
        var refundDue = field("timestampadd(microsecond,{0},{1})", LocalDateTime.class, val(retryMicros), refundBase);
        var rejectedAt = date("coalesce((select f.first_rejected_at" + REFUND_CLOCK + "),(select coalesce(c.first_rejected_at, case when c.state='REJECTED' then c.updated_at end)" + COMMAND + "))");
        var refundDeadline = coalesce(least(refundDue, coalesce(rejectedAt, refundDue)), rejectedAt);
        var sourceInvalid = condition("""
                errand_order.source_kind='SECONDHAND_ORDER' and not exists (
                  select 1 from secondhand_order s where s.tenant_id=errand_order.tenant_id
                  and s.id=errand_order.source_order_id and s.order_state not in ('CLOSED','CANCELLED')
                  and s.payment_state not in ('REFUNDED_FULL','REFUND_REQUESTED'))
                """);
        return List.of(
                new Rule(ACCEPT_DUE_SOON, condition("errand_order.order_state='PAID' and errand_order.rider_id is null").and(warn.le(time)), accept, WARN),
                new Rule(PICKUP_OVERDUE, accepted.and(pickup.le(time)), pickup, BREACH),
                new Rule(DELIVERY_OVERDUE, pickedUp.and(delivery.le(time)), delivery, CRITICAL),
                new Rule(PAYMENT_UNCONFIRMED, condition("errand_order.payment_state in ('UNPAID','AUTHORIZED')").and(payment.le(time)), payment, BREACH),
                new Rule(REFUND_UNCONFIRMED, condition(REFUND).and(refundDeadline.le(time).or(refundBase.isNull())), refundDeadline, BREACH),
                new Rule(HANDOFF_INTERRUPTED, handoffConflict.or(condition("exists(select 1" + HANDOFF + ")").and(fulfillment.le(time))), fulfillment, CRITICAL),
                new Rule(SOURCE_ABNORMAL, condition(ACTIVE).and(sourceInvalid.or(condition("errand_order.source_kind='SECONDHAND_ORDER'").and(SOURCE_CASE.isNotNull()))), val((LocalDateTime)null), CRITICAL),
                new Rule(DISPUTE_OPEN, condition("exists(select 1" + DISPUTE + ")"), date("(select min(d.opened_at)" + DISPUTE + ")"), CRITICAL),
                new Rule(AUTO_COMPLETE_BLOCK, condition(BLOCK), date("errand_order.auto_complete_deadline_at"), BREACH));
    }
}







