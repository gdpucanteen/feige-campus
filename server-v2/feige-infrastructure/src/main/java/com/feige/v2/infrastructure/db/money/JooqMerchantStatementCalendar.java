package com.feige.v2.infrastructure.db.money;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.money.application.MerchantStatementCalendar.Job;
import com.feige.v2.money.application.MerchantStatementCalendar.JobState;
import com.feige.v2.money.application.MerchantStatementCalendar.Merchant;
import com.feige.v2.money.application.MerchantStatementCalendar.Policy;
import com.feige.v2.money.application.MerchantStatementCalendar.Repository;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

public final class JooqMerchantStatementCalendar implements Repository {
    private final DSLContext dsl;

    public JooqMerchantStatementCalendar(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public Optional<Policy> find(Merchant merchant) {
        return dsl.fetchOptional("""
                SELECT version, enabled, billing_zone, release_minute, lookback_days, retry_minutes,
                       missing_after_minutes
                FROM merchant_statement_policy WHERE tenant_id=? AND channel=? AND merchant_id=?
                """, merchant.tenantId(), merchant.channel().name(), merchant.merchantId())
                .map(row -> new Policy(row.get("version", Long.class), row.get("enabled", Boolean.class),
                        ZoneId.of(row.get("billing_zone", String.class)),
                        LocalTime.ofSecondOfDay(row.get("release_minute", Integer.class) * 60L),
                        row.get("lookback_days", Integer.class), row.get("retry_minutes", Integer.class),
                        row.get("missing_after_minutes", Integer.class)));
    }

    @Override
    public boolean save(Merchant merchant, Policy policy, Instant at) {
        int minute = policy.releaseTime().toSecondOfDay() / 60;
        if (policy.version() == 0) {
            try {
                return dsl.execute("""
                        INSERT INTO merchant_statement_policy
                            (tenant_id, channel, merchant_id, version, enabled, billing_zone, release_minute,
                             lookback_days, retry_minutes, missing_after_minutes, updated_at)
                        VALUES (?, ?, ?, 1, ?, ?, ?, ?, ?, ?, ?)
                        """, merchant.tenantId(), merchant.channel().name(), merchant.merchantId(), policy.enabled(),
                        policy.zone().getId(), minute, policy.lookbackDays(), policy.retryMinutes(),
                        policy.missingAfterMinutes(), MoneyValues.utc(at)) == 1;
            } catch (RuntimeException failure) {
                if (!MoneyValues.isDuplicateKey(failure)) throw failure;
                return false;
            }
        }
        return dsl.execute("""
                UPDATE merchant_statement_policy SET enabled=?, billing_zone=?, release_minute=?, lookback_days=?,
                    retry_minutes=?, missing_after_minutes=?, updated_at=?, version=version+1
                WHERE tenant_id=? AND channel=? AND merchant_id=? AND version=?
                """, policy.enabled(), policy.zone().getId(), minute, policy.lookbackDays(), policy.retryMinutes(),
                policy.missingAfterMinutes(), MoneyValues.utc(at), merchant.tenantId(), merchant.channel().name(),
                merchant.merchantId(), policy.version()) == 1;
    }

    @Override
    public Map<String, Job> jobs(Merchant merchant, List<String> keys) {
        var key = DSL.field(DSL.name("business_key"), String.class);
        var state = DSL.field(DSL.name("state"), String.class);
        var attempts = DSL.field(DSL.name("attempts"), Integer.class);
        var runAfter = DSL.field(DSL.name("run_after"), LocalDateTime.class);
        var finished = DSL.field(DSL.name("finished_at"), LocalDateTime.class);
        return dsl.select(key, state, attempts, runAfter, finished).from(DSL.table(DSL.name("durable_job")))
                .where(DSL.field(DSL.name("tenant_id"), Long.class).eq(merchant.tenantId()))
                .and(DSL.field(DSL.name("job_type"), String.class).eq("IMPORT_CHANNEL_STATEMENT"))
                .and(key.in(keys)).fetchMap(key, row -> new Job(JobState.valueOf(row.value2()), row.value3(),
                        MoneyValues.instant(row.value4()), MoneyValues.instant(row.value5())));
    }

    @Override
    public Map<LocalDate, Integer> differences(Merchant merchant, LocalDate from, LocalDate to) {
        return dsl.fetch("""
                SELECT statement_date, COUNT(*) AS revisions FROM merchant_statement_snapshot
                WHERE tenant_id=? AND channel=? AND merchant_id=? AND statement_date BETWEEN ? AND ? AND accepted=FALSE
                GROUP BY statement_date
                """, merchant.tenantId(), merchant.channel().name(), merchant.merchantId(), from, to)
                .stream().collect(java.util.stream.Collectors.toMap(
                        row -> row.get("statement_date", LocalDate.class),
                        row -> row.get("revisions", Integer.class)));
    }

    @Override
    public boolean acceptSnapshot(Merchant merchant, LocalDate date, String digest, int lineCount, Instant at) {
        if (insertSnapshot(merchant, date, digest, lineCount, at, true)) return true;
        return dsl.fetchOptional("""
                SELECT digest FROM merchant_statement_snapshot
                WHERE tenant_id=? AND channel=? AND merchant_id=? AND statement_date=? AND accepted_once=1
                FOR UPDATE
                """, merchant.tenantId(), merchant.channel().name(), merchant.merchantId(), date)
                .map(row -> digest.equals(row.get("digest", String.class))).orElse(false);
    }

    @Override
    public void recordDifference(Merchant merchant, LocalDate date, String digest, int lineCount, Instant at) {
        insertSnapshot(merchant, date, digest, lineCount, at, false);
    }

    private boolean insertSnapshot(Merchant merchant, LocalDate date, String digest, int lineCount, Instant at,
            boolean accepted) {
        try {
            dsl.execute("""
                    INSERT INTO merchant_statement_snapshot
                        (tenant_id, channel, merchant_id, statement_date, digest, line_count, accepted, observed_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, merchant.tenantId(), merchant.channel().name(), merchant.merchantId(), date, digest,
                    lineCount, accepted, MoneyValues.utc(at));
            return true;
        } catch (RuntimeException failure) {
            if (!MoneyValues.isDuplicateKey(failure)) throw failure;
            return false;
        }
    }
}
