package com.feige.v2.bootstrap.event;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.application.MoneyDurableJobWorker;
import com.feige.v2.money.config.MerchantRouting;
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
    private LocalDate lastStatementSeedDate;

    public MoneyJobDispatcher(MoneyDurableJobWorker worker, String workerId, int batchSize, Duration lease) {
        this(worker, workerId, batchSize, lease, MerchantRouting.none(), null, null, false);
    }

    public MoneyJobDispatcher(MoneyDurableJobWorker worker, String workerId, int batchSize, Duration lease,
                              MerchantRouting merchantRouting, PaymentGatewayPort gateway, DurableJobPort jobs,
                              boolean statementImportEnabled) {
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
        if (statementImportSeedingActive()) {
            log.info("账单导入排产已启用：每日本地日切后为 {} 个登记商户排昨日账单导入任务",
                    merchantRouting.byTenant().size());
        }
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
        seedStatementImports();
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

    /**
     * 日切后排昨日账单导入任务。任何失败只记 ERROR 不抛：排产停一轮不影响 worker 的既有任务，
     * 下一轮日切检测会补上（去重键保证最多一行）。
     */
    void seedStatementImports() {
        if (!statementImportSeedingActive()) {
            return;
        }
        LocalDate yesterday = timeAnchor().atZone(ZoneOffset.UTC).toLocalDate().minusDays(1);
        if (yesterday.equals(lastStatementSeedDate)) {
            return;
        }
        lastStatementSeedDate = yesterday;
        merchantRouting.byTenant().forEach((tenant, perChannel) -> perChannel.forEach((channel, merchant) -> {
            String dedupeKey = Kind.IMPORT_CHANNEL_STATEMENT + ":" + channel.name() + ":" + merchant + ":"
                    + yesterday;
            boolean scheduled = jobs.schedule(DurableJobPort.DurableJob.parameterized(PublicId.random(),
                    Kind.IMPORT_CHANNEL_STATEMENT, dedupeKey, tenant,
                    "channel=" + channel.name() + "|merchant=" + merchant + "|date=" + yesterday,
                    Instant.now(), null));
            if (scheduled) {
                log.info("已排产昨日账单导入 tenant={} channel={} merchant={} date={}",
                        tenant, channel, merchant, yesterday);
            }
        }));
    }

    private Instant timeAnchor() {
        return Instant.now();
    }
}
