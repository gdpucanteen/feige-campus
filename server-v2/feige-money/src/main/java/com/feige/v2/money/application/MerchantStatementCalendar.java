package com.feige.v2.money.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.money.config.MerchantRouting;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.AuditTrailPort;
import com.feige.v2.money.port.PaymentGatewayPort;

public final class MerchantStatementCalendar {
    public static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Shanghai");
    public static final int MAX_DAYS = 31;
    public static final int MAX_MINUTES = 1_440;
    public static final Policy DEFAULTS = new Policy(0, true, DEFAULT_ZONE, LocalTime.MIDNIGHT, 1, 0, 120);

    public record Merchant(long tenantId, PaymentChannel channel, String merchantId) {
        public String jobKey(LocalDate date) {
            return "IMPORT_CHANNEL_STATEMENT:" + channel.name() + ":" + merchantId + ":" + date;
        }
    }

    public record Policy(long version, boolean enabled, ZoneId zone, LocalTime releaseTime, int lookbackDays,
                         int retryMinutes, int missingAfterMinutes) {
        public Policy {
            if (version < 0 || zone == null || !ZoneId.getAvailableZoneIds().contains(zone.getId())
                    || releaseTime == null || releaseTime.getSecond() != 0 || releaseTime.getNano() != 0
                    || lookbackDays < 1 || lookbackDays > MAX_DAYS || retryMinutes < 0 || retryMinutes > MAX_MINUTES
                    || missingAfterMinutes < 1 || missingAfterMinutes > MAX_MINUTES) {
                throw ErrorCode.VALIDATION_FAILED.of("账单日历配置超出允许范围");
            }
        }

        public Instant releaseAt(LocalDate date) {
            return date.plusDays(1).atTime(releaseTime).atZone(zone).toInstant();
        }

        public Instant missingAt(LocalDate date) {
            return releaseAt(date).plus(missingAfterMinutes, ChronoUnit.MINUTES);
        }

        public List<LocalDate> dueDates(Instant now) {
            if (!enabled) return List.of();
            LocalDate today = now.atZone(zone).toLocalDate();
            return today.minusDays(lookbackDays).datesUntil(today)
                    .filter(date -> !releaseAt(date).isAfter(now)).toList();
        }
    }

    public enum JobState { READY, RUNNING, RETRY, SUCCEEDED, FAILED, BLOCKED }
    public enum DayState { DISABLED, WAITING_RELEASE, AWAITING_IMPORT, MISSING, QUEUED, RUNNING, RETRY, IMPORTED,
        FAILED, REVISED }
    public record Job(JobState state, int attempts, Instant runAfter, Instant finishedAt) { }
    public record Day(LocalDate date, Instant releaseAt, Instant missingAt, DayState state, Job job, int revisions) { }
    public record Route(PaymentChannel channel, String merchantLabel, boolean importAvailable, Policy policy) { }

    public interface Repository {
        Optional<Policy> find(Merchant merchant);
        boolean save(Merchant merchant, Policy policy, Instant at);
        Map<String, Job> jobs(Merchant merchant, List<String> keys);
        Map<LocalDate, Integer> differences(Merchant merchant, LocalDate from, LocalDate to);
        boolean acceptSnapshot(Merchant merchant, LocalDate date, String digest, int lineCount, Instant at);
        void recordDifference(Merchant merchant, LocalDate date, String digest, int lineCount, Instant at);
    }

    private final MerchantRouting routing;
    private final Repository repository;
    private final PaymentGatewayPort gateway;
    private final boolean importEnabled;
    private final AuditTrailPort audit;
    private final UnitOfWork transactions;
    private final TimeProvider time;

    public MerchantStatementCalendar(MerchantRouting routing, Repository repository, PaymentGatewayPort gateway,
            boolean importEnabled, AuditTrailPort audit, UnitOfWork transactions, TimeProvider time) {
        this.routing = routing;
        this.repository = repository;
        this.gateway = gateway;
        this.importEnabled = importEnabled;
        this.audit = audit;
        this.transactions = transactions;
        this.time = time;
    }

    public List<Route> routes(long tenantId) {
        return routing.byTenant().getOrDefault(tenantId, Map.of()).keySet().stream().sorted()
                .map(channel -> route(merchant(tenantId, channel))).toList();
    }

    public Merchant merchant(long tenantId, PaymentChannel channel) {
        var merchant = routing.configuredMerchantId(tenantId, channel)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("当前学校未登记该渠道商户"));
        return new Merchant(tenantId, channel, merchant);
    }

    public Policy policy(Merchant merchant) {
        return repository.find(merchant).orElse(DEFAULTS);
    }

    public boolean importAvailable(PaymentChannel channel) {
        return importEnabled && gateway.canImportStatements(channel);
    }

    public Route save(long tenantId, PaymentChannel channel, Policy proposed, PublicId actorId, String reason) {
        Merchant merchant = merchant(tenantId, channel);
        Instant now = time.now();
        return transactions.inTransaction(() -> {
            if (!repository.save(merchant, proposed, now)) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("账单日历配置已更新，请刷新");
            }
            PublicId auditId = PublicId.random();
            audit.record(AuditTrailPort.AuditFact.of(auditId, tenantId, actorId, "STATEMENT_CALENDAR_CONFIGURED",
                    "merchant_statement_policy", auditId, "OK", channel + " version=" + (proposed.version() + 1)
                            + " " + reason, null, now));
            return route(merchant);
        });
    }

    public List<Day> days(long tenantId, PaymentChannel channel, LocalDate from, LocalDate to) {
        if (from == null || to == null || from.isAfter(to) || ChronoUnit.DAYS.between(from, to) >= MAX_DAYS
                || from.getYear() < 1970 || to.getYear() > 9998) {
            throw ErrorCode.VALIDATION_FAILED.of("账单日历每次最多查询 31 个自然日");
        }
        Merchant merchant = merchant(tenantId, channel);
        Policy policy = policy(merchant);
        List<LocalDate> dates = from.datesUntil(to.plusDays(1)).toList();
        var jobs = jobs(merchant, dates);
        var differences = repository.differences(merchant, from, to);
        Instant now = time.now();
        boolean enabled = policy.enabled() && importAvailable(channel);
        return dates.reversed().stream().map(date -> {
            Job job = jobs.get(merchant.jobKey(date));
            int revisions = differences.getOrDefault(date, 0);
            Instant releaseAt = policy.releaseAt(date);
            Instant missingAt = policy.missingAt(date);
            return new Day(date, releaseAt, missingAt, state(job, revisions, enabled, releaseAt, missingAt, now),
                    job, revisions);
        }).toList();
    }

    public Map<String, Job> jobs(Merchant merchant, List<LocalDate> dates) {
        return dates.isEmpty() ? Map.of() : repository.jobs(merchant, dates.stream().map(merchant::jobKey).toList());
    }

    private Route route(Merchant merchant) {
        String id = merchant.merchantId();
        return new Route(merchant.channel(), id.length() <= 4 ? "****" : "****" + id.substring(id.length() - 4),
                importAvailable(merchant.channel()), policy(merchant));
    }

    private static DayState state(Job job, int revisions, boolean enabled, Instant releaseAt, Instant missingAt,
            Instant now) {
        if (revisions > 0) return DayState.REVISED;
        if (job != null) {
            return switch (job.state()) {
                case READY -> DayState.QUEUED;
                case RUNNING -> DayState.RUNNING;
                case RETRY -> DayState.RETRY;
                case SUCCEEDED -> DayState.IMPORTED;
                case FAILED, BLOCKED -> DayState.FAILED;
            };
        }
        if (!enabled) return DayState.DISABLED;
        if (now.isBefore(releaseAt)) return DayState.WAITING_RELEASE;
        return now.isBefore(missingAt) ? DayState.AWAITING_IMPORT : DayState.MISSING;
    }
}
