package com.feige.v2.infrastructure.db.commerce;

import com.feige.v2.commerce.port.AdminErrandFinanceReadPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.time.TimeProvider;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Objects;
import org.jooq.DSLContext;
import org.jooq.Record;

public final class JooqAdminErrandFinanceReadPort implements AdminErrandFinanceReadPort {
    private final DSLContext dsl;
    private final CursorCodec cursors;
    private final TimeProvider time;

    public JooqAdminErrandFinanceReadPort(DSLContext dsl, CursorCodec cursors, TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl);
        this.cursors = Objects.requireNonNull(cursors);
        this.time = Objects.requireNonNull(time);
    }

    @Override
    public Summary summary(long tenant, PublicId order) {
        return dsl.transactionResult(tx -> {
            var row = root(tx.dsl(), tenant, order);
            var currency = string(row, "currency");
            var totals = new HashMap<String, Money>();
            for (var bucket : tx.dsl().fetch(ErrandFinanceFactQueries.POSTED, tenant, order.value(), currency)) {
                totals.put(string(bucket, "bucket"), Money.ofMinor(bucket.get("total", java.math.BigDecimal.class)
                        .longValueExact(), currency));
            }
            Money zero = Money.ofMinor(0, currency);
            return new Summary(order.value(), string(row, "order_no"), row.get("version", Long.class), time.now(),
                    string(row, "order_state"), string(row, "payment_state"), string(row, "settlement_state"),
                    fundingPath(row), Objects.toString(string(row, "source_kind"), "NONE"), string(row, "source_id"),
                    row.get("source_pricing_revision", Integer.class), money(row, "fee_minor"), money(row, "paid_minor"),
                    money(row, "refunded_minor"), money(row, "share_minor"), string(row, "rider"),
                    money(row, "rider_income_minor"), money(row, "rider_debit_minor"),
                    totals.getOrDefault("WALLET_REFUND", zero), totals.getOrDefault("EARNING", zero),
                    totals.getOrDefault("COMPENSATION", zero), totals.getOrDefault("RIDER_DEBIT", zero));
        });
    }

    private static String fundingPath(Record row) {
        if (row.get("covered", Boolean.class)) return "SOURCE_TICKET";
        if (row.get("advance", Boolean.class)) return "SELLER_ADVANCE";
        return "DIRECT";
    }

    @Override
    public Page facts(long tenant, PublicId order, Kind kind, String cursor, int limit) {
        if (limit < 1 || limit > 100) throw ErrorCode.VALIDATION_FAILED.of("limit 必须在 1 到 100 之间");
        var prefix = "errand-finance|" + tenant + "|" + order.value() + "|" + kind + "|";
        var position = position(prefix, cursor);
        return dsl.transactionResult(tx -> {
            var query = tx.dsl();
            var root = root(query, tenant, order);
            boolean source = "SOURCE_TICKET".equals(fundingPath(root));
            var bind = new ArrayList<Object>();
            bind.add(tenant);
            bind.add(order.value());
            bind.add(source ? "SECONDHAND" : "ERRAND");
            bind.add(source ? string(root, "source_id") : order.value());
            var projection = switch (kind) {
                case PAYMENTS -> ErrandFinanceFactQueries.PAYMENTS;
                case REFUNDS -> ErrandFinanceFactQueries.REFUNDS;
                case SETTLEMENTS -> ErrandFinanceFactQueries.SETTLEMENTS;
                case LEDGER -> ErrandFinanceFactQueries.LEDGER;
                case RIDERS -> ErrandFinanceFactQueries.RIDERS;
                case AUDIT -> ErrandFinanceFactQueries.AUDIT;
            };
            String sql;
            if (kind == Kind.PAYMENTS) {
                sql = ErrandFinanceFactQueries.CONTEXT + projection;
                if (position != null) {
                    sql += " where id>uuid_to_bin(?)";
                    bind.add(position[1]);
                }
                sql += " order by id limit ?";
            } else {
                sql = ErrandFinanceFactQueries.CONTEXT + " select f.* from (" + projection + ") f";
                if (position != null) {
                    sql += " where (f.fact_type,f.fact_id)>(?,?)";
                    bind.add(position[0]);
                    bind.add(position[1]);
                }
                sql += " order by f.fact_type,f.fact_id limit ?";
            }
            bind.add(limit + 1);
            var rows = query.fetch(sql, bind.toArray());
            var items = rows.stream().limit(limit).map(row -> fact(row, source, kind)).toList();
            String next = null;
            if (rows.size() > limit) {
                var last = items.getLast();
                next = cursors.encode(prefix + last.factType() + "|" + last.factId(), time.now());
            }
            return new Page(items, next);
        });
    }

    private String[] position(String prefix, String cursor) {
        if (cursor == null) return null;
        try {
            var payload = cursors.decode(cursor, time.now());
            if (!payload.startsWith(prefix)) throw new IllegalArgumentException();
            var position = payload.substring(prefix.length()).split("\\|", 2);
            if (position.length != 2) throw new IllegalArgumentException();
            return position;
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            throw ErrorCode.VALIDATION_FAILED.of("无效的订单财务游标");
        }
    }

    private static Fact fact(Record row, boolean source, Kind kind) {
        boolean paymentScope = kind == Kind.PAYMENTS || kind == Kind.REFUNDS
                || Boolean.TRUE.equals(value(row, "payment_scope", Boolean.class));
        return new Fact(string(row, "fact_type"), string(row, "fact_id"),
                source && paymentScope ? "SOURCE_TICKET" : "ERRAND_ORDER", string(row, "state"),
                instant(row, "occurred_at"), money(row, "amount_minor"), string(row, "reference_id"),
                string(row, "business_event_id"), string(row, "category"), string(row, "related_rider_id"),
                string(row, "channel_receipt_id"), instant(row, "confirmed_at"), money(row, "refunded_amount_minor"),
                string(row, "balance_slot"), string(row, "case_id"), string(row, "case_state"), string(row, "domain_receipt"));
    }

    @Override
    public Action action(long tenant, PublicId order, PublicId auditId) {
        var row = dsl.fetchOne("""
                select a.action,a.occurred_at,a.outcome from errand_order o join operation_audit a
                  on a.tenant_id=o.tenant_id and a.target_type='errand_order' and a.target_id=bin_to_uuid(o.id)
                where o.tenant_id=? and o.id=uuid_to_bin(?) and a.id=uuid_to_bin(?)
                """, tenant, order.value(), auditId.value());
        if (row == null) throw ErrorCode.RESOURCE_NOT_FOUND.of("订单处置记录不存在");
        return new Action(auditId.value(), string(row, "action"), instant(row, "occurred_at"), string(row, "outcome"));
    }

    private static Record root(DSLContext query, long tenant, PublicId order) {
        var row = query.fetchOne(ErrandFinanceFactQueries.ROOT, tenant, order.value());
        if (row == null) throw ErrorCode.RESOURCE_NOT_FOUND.of("订单不存在");
        return row;
    }

    private static <T> T value(Record row, String field, Class<T> type) {
        return row.field(field) == null ? null : row.get(field, type);
    }

    private static String string(Record row, String field) {
        return value(row, field, String.class);
    }

    private static Money money(Record row, String field) {
        Long amount = value(row, field, Long.class);
        String currency = string(row, "currency");
        return amount == null || currency == null ? null : Money.ofMinor(amount, currency);
    }

    private static Instant instant(Record row, String field) {
        var at = value(row, field, LocalDateTime.class);
        return at == null ? null : at.toInstant(ZoneOffset.UTC);
    }
}
