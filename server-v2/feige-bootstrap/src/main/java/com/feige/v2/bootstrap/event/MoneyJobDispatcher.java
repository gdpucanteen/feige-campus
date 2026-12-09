package com.feige.v2.bootstrap.event;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.application.MoneyDurableJobWorker;
import com.feige.v2.money.application.MerchantStatementCalendar;
import com.feige.v2.money.application.StatementApplicationService.StatementJobParams;
import com.feige.v2.money.config.MerchantRouting;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.DurableJobPort;
import com.feige.v2.money.port.DurableJobPort.Kind;
import com.feige.v2.money.port.PaymentGatewayPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 资金任务分发循环：按 {@link MoneyDurableJobWorker#ownedKinds()} 逐类领取并执行。
 *
 * <p>与 {@link OutboxDispatcher} 同款刻意薄壳：批次、租约、退避、终态判定全在
 * {@link MoneyDurableJobWorker} 与它的仓储里，这里不复制任何一条规则，也不判定业务。
 *
 * <p><b>一种类型失败不影响其它类型</b>：单类抛出异常（通常是数据库抖动）时降级为 ERROR 日志后继续
 * 下一类——否则一个坏掉的类型会把整个资金队列卡死。被领到却没回填的行停在 RUNNING，
 * 租约到期后被重新接管，重复执行由用例自身的幂等键兜住；调度本身不能停。
 *
 * <p><b>账单导入的排产也在这里</b>（这是排产不是执行，与"薄壳"不冲突）：网关具备拉取能力
 * （{@code canImportStatements}）且商户号路由非空时，每天为每个登记的 (渠道, 商户号)
 * 排一张<b>昨日</b>账单的 IMPORT_CHANNEL_STATEMENT 任务——渠道账单次日才可取，昨日是
 * 最早完整的一天。排产靠日切标记（内存）+ 去重键（库内 uk）双保险：重启重复排、
 * 多副本同时排都只会落一行。
 *
 * <p><b>日切标记的推进纪律</b>：只有"本轮所有登记商户都排完"才推进标记。旧实现先把标记
 * 置成昨日再逐商户排产且无 try/catch：任一商户排产抛异常 → 循环中断 + 异常冒泡跳过整轮资金
 * drain，而标记已是昨日 → 后续每轮直接 return，剩余商户当天的账单导入永久漏排（对账缺一天）。
 * 现在逐商户 catch，失败的留给下一轮补排（去重键保证不重复）。
 *
 * <p><b>账单日口径</b>：与 `StatementApplicationService` 同一时区（Asia/Shanghai）——渠道账单
 * 的 bill_date 是北京时间自然日，按 UTC 算"昨日"在凌晨 00:00–08:00 会取到前一天。
 *
 * <p>类型顺序按 {@link Kind} 声明序固定，不按 {@code Set} 的迭代序：日志与测试断言要能预测先后。
 */
public final class MoneyJobDispatcher {

    private static final Logger log = LoggerFactory.getLogger(MoneyJobDispatcher.class);

    private final MoneyDurableJobWorker worker;
    private final String workerId;
    private final int batchSize;
    private final Duration lease;
    private final MerchantRouting merchantRouting;
    private final PaymentGatewayPort gateway;
    private final DurableJobPort jobs;
    private final boolean statementImportEnabled;
    private final List<Kind> ownedInDeclarationOrder;
    private final StatementImportSeeder statementImports;
    private final MerchantStatementCalendar calendar;
    private final TimeProvider time;
    private Instant nextCalendarScan = Instant.MIN;

    public MoneyJobDispatcher(MoneyDurableJobWorker worker, String workerId, int batchSize, Duration lease) {
        this(worker, workerId, batchSize, lease, MerchantRouting.none(), null, null, false, TimeProvider.system());
    }

    public MoneyJobDispatcher(MoneyDurableJobWorker worker, String workerId, int batchSize, Duration lease,
                              MerchantRouting merchantRouting, PaymentGatewayPort gateway, DurableJobPort jobs,
                              boolean statementImportEnabled) {
        this(worker, workerId, batchSize, lease, merchantRouting, gateway, jobs, statementImportEnabled,
                TimeProvider.system());
    }

    public MoneyJobDispatcher(MoneyDurableJobWorker worker, String workerId, int batchSize, Duration lease,
                              MerchantRouting merchantRouting, PaymentGatewayPort gateway, DurableJobPort jobs,
                              boolean statementImportEnabled, TimeProvider time) {
        this(worker, workerId, batchSize, lease, merchantRouting, gateway, jobs, statementImportEnabled, time, null);
    }

    public MoneyJobDispatcher(MoneyDurableJobWorker worker, String workerId, int batchSize, Duration lease,
                              MerchantRouting merchantRouting, PaymentGatewayPort gateway, DurableJobPort jobs,
                              boolean statementImportEnabled, TimeProvider time, MerchantStatementCalendar calendar) {
        this.worker = Objects.requireNonNull(worker, "worker");
        if (workerId == null || workerId.isBlank()) {
            throw new IllegalArgumentException("资金任务 workerId 不能为空：多副本租约互斥依赖它");
        }
        this.workerId = workerId;
        if (batchSize < 1) {
            throw new IllegalArgumentException("资金任务 batch-size 必须 >= 1");
        }
        this.batchSize = batchSize;
        if (lease == null || lease.isNegative() || lease.isZero()) {
            throw new IllegalArgumentException("资金任务 lease 必须为正时长：它决定崩溃后多久能被接管");
        }
        this.lease = lease;
        this.merchantRouting = Objects.requireNonNull(merchantRouting, "merchantRouting");
        this.gateway = gateway;
        this.jobs = jobs;
        this.statementImportEnabled = statementImportEnabled;
        this.time = Objects.requireNonNull(time, "time");
        this.calendar = calendar;
        boolean seedingActive = calendar == null && statementImportSeedingActive();
        if (seedingActive) {
            log.info("账单导入排产已启用：每日本地日切后为 {} 个登记商户排昨日账单导入任务",
                    merchantRouting.byTenant().size());
        }
        this.statementImports = new StatementImportSeeder(seedingActive, merchantRouting,
                (tenantId, channel, merchantId, statementDate) -> {
                    String dedupeKey = Kind.IMPORT_CHANNEL_STATEMENT + ":" + channel.name() + ":" + merchantId
                            + ":" + statementDate;
                    boolean scheduled = jobs.schedule(DurableJobPort.DurableJob.parameterized(PublicId.random(),
                            Kind.IMPORT_CHANNEL_STATEMENT, dedupeKey, tenantId,
                            "channel=" + channel.name() + "|merchant=" + merchantId + "|date=" + statementDate,
                            time.now(), null));
                    if (scheduled) {
                        log.info("已排产昨日账单导入 tenant={} channel={} merchant={} date={}",
                                tenantId, channel, merchantId, statementDate);
                    }
                    return scheduled;
                }, time);
        this.ownedInDeclarationOrder = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            if (worker.ownedKinds().contains(kind)) {
                ownedInDeclarationOrder.add(kind);
            }
        }
    }

    /** 排产三条件同时成立才激活：开关、网关真的会拉账单、有登记的商户号路由。 */
    private boolean statementImportSeedingActive() {
        return statementImportEnabled && gateway != null && jobs != null
                && gateway.canImportStatements() && !merchantRouting.byTenant().isEmpty();
    }

    /** 租约署名：日志与 {@code durable_job.lease_owner} 里的同一个值，排障时按它定位副本。 */
    public String workerId() {
        return workerId;
    }

    @Scheduled(fixedDelayString = "${feige.v2.events.jobs.poll-interval:1s}")
    public void drainDueJobs() {
        // 排产失败不得拖停资金任务 drain：旧实现 seed 在 try 之外，一次排产异常会跳过整轮 drain。
        // 这里再兜一层：Seeder 内部已逐商户 catch，外层只防"路由结构/时钟等非预期异常"。
        try {
            if (calendar == null) {
                statementImports.seedIfDue();
            } else {
                seedMerchantCalendar();
            }
        } catch (RuntimeException ex) {
            log.error("账单导入排产批次异常：本轮跳过排产，资金任务照常执行（下一轮补排）", ex);
        }
        for (Kind kind : ownedInDeclarationOrder) {
            try {
                MoneyDurableJobWorker.DrainOutcome outcome = worker.drain(kind, workerId, batchSize, lease);
                if (outcome.claimed() > 0) {
                    log.info("资金任务批次完成 workerId={} kind={} claimed={} succeeded={} retried={}",
                            workerId, kind, outcome.claimed(), outcome.succeeded(), outcome.retried());
                }
            } catch (RuntimeException ex) {
                log.error("资金任务批次失败 workerId={} kind={}：已领取的行保持 RUNNING，租约到期后被接管",
                        workerId, kind, ex);
            }
        }
    }

    private void seedMerchantCalendar() {
        Instant now = time.now();
        if (now.isBefore(nextCalendarScan)) return;
        nextCalendarScan = now.plusSeconds(30);
        merchantRouting.byTenant().forEach((tenant, routes) -> routes.forEach((channel, merchantId) -> {
            if (!calendar.importAvailable(channel)) return;
            var merchant = new MerchantStatementCalendar.Merchant(tenant, channel, merchantId);
            try {
                var policy = calendar.policy(merchant);
                var dates = policy.dueDates(now);
                var scheduled = calendar.jobs(merchant, dates);
                for (LocalDate date : dates) {
                    String key = merchant.jobKey(date);
                    if (scheduled.containsKey(key)) continue;
                    String params = StatementJobParams.forImport(channel, merchantId, date, policy.zone(),
                            policy.retryMinutes()).encode();
                    jobs.schedule(DurableJobPort.DurableJob.parameterized(PublicId.random(),
                            Kind.IMPORT_CHANNEL_STATEMENT, key, tenant, params, now, null));
                }
            } catch (RuntimeException failure) {
                log.error("账单排产失败 tenant={} channel={}", tenant, channel, failure);
            }
        }));
    }

    /**
     * 排产一条"昨日账单导入"任务的窄出口：MoneyJobDispatcher 内实现为写 durable_job，
     * 单测可直接注入脚本而不必构造整个任务队列。
     */
    @FunctionalInterface
    interface StatementImportScheduler {
        boolean schedule(long tenantId, PaymentChannel channel, String merchantId, LocalDate statementDate);
    }

    /**
     * 每日账单导入排产器（从 dispatcher 拆出以便纯单测覆盖"失败不毒化日切标记"）。
     *
     * <p>语义：同一天内每个 (租户, 渠道, 商户) 只排一次；只有全部排完才推进日切标记。
     * 单商户失败逐条记录并继续排其余商户，标记不推进 → 下一轮（同一日）会重试失败的商户，
     * 已成功的商户由库内去重键（唯一键）吸收，不会重复排。
     */
    static final class StatementImportSeeder {

        /** 渠道账单口径时区：bill_date 是北京时间自然日（与 StatementApplicationService 同口径）。 */
        private static final ZoneId CHANNEL_BILLING_ZONE = ZoneId.of("Asia/Shanghai");

        private final boolean active;
        private final MerchantRouting routing;
        private final StatementImportScheduler scheduler;
        private final TimeProvider time;
        private LocalDate lastSeededDate;

        StatementImportSeeder(boolean active, MerchantRouting routing, StatementImportScheduler scheduler,
                              TimeProvider time) {
            this.active = active;
            this.routing = Objects.requireNonNull(routing, "routing");
            this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
            this.time = Objects.requireNonNull(time, "time");
        }

        /** @return true = 本轮无失败且日切标记已推进；false = 至少一个商户失败、下一轮会补排 */
        boolean seedIfDue() {
            if (!active) {
                return true;
            }
            LocalDate yesterday = time.now().atZone(CHANNEL_BILLING_ZONE).toLocalDate().minusDays(1);
            if (yesterday.equals(lastSeededDate)) {
                return true;
            }
            boolean allScheduled = true;
            for (Map.Entry<Long, Map<PaymentChannel, String>> tenant : routing.byTenant().entrySet()) {
                for (Map.Entry<PaymentChannel, String> route : tenant.getValue().entrySet()) {
                    try {
                        scheduler.schedule(tenant.getKey(), route.getKey(), route.getValue(), yesterday);
                    } catch (RuntimeException failure) {
                        allScheduled = false;
                        log.error("账单导入排产失败（不推进日切标记，下一轮补排）tenant={} channel={} date={}",
                                tenant.getKey(), route.getKey(), yesterday, failure);
                    }
                }
            }
            if (allScheduled) {
                lastSeededDate = yesterday;
            }
            return allScheduled;
        }
    }
}
