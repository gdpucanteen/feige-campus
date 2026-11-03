package com.feige.v2.bootstrap.event;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.identity.port.AccountAnonymizationPort;
import com.feige.v2.identity.port.AccountAnonymizationPort.DueAccount;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.kernel.time.TimeProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 注销账号保留期到期后的匿名化循环（CP-03 的常驻执行者）。
 *
 * <p>注销（软删）对用户报出了"数据保留至 X"（{@code SessionAuthService#deleteAccount}），
 * 本作业就是兑现那一天的那个人：到期扫描 → 单账号同事务匿名化（字段清单见
 * {@link AccountAnonymizationPort}），账本/审计/内容侧不动。
 *
 * <p>薄壳纪律与 {@code SecondhandCommentEncryptionBackfillWorker} 同款（台账 O-04 定形的）：
 * <ul>
 *   <li><b>try 收进单行</b>：一个账号匿名化失败只淘汰该账号——落 durable_job 跳过行
 *       （job_type {@code ACCOUNT_ANONYMIZE_SKIP}，BLOCKED：不得自动重试、必须人工介入，
 *       消费 {@code V2DurableJobFailedOrBlocked} 告警），后续扫描经 NOT EXISTS 不再取回；
 *       旧的"任一行失败终止整轮"会让确定性队首把回填永久钉死在第一批；</li>
 *   <li><b>轮数与批次上限</b>：单轮至多 {@code maxRounds} 批，防止一次大事务排队过长，
 *       也保证异常情况下有尽头；剩余账号下一 tick 继续；</li>
 *   <li><b>幂等</b>：谓词按"到期且尚未匿名化"（{@code status_reason} 标记判定），
 *       多副本谁先条件更新到谁赢，后到者 0 行推进不计失败——第二跑零变化；</li>
 *   <li><b>留痕</b>：每个匿名化账号写一条系统动作审计（{@code identity.account.anonymize}），
 *       审计写入失败只落 ERROR，不回滚匿名化也不中断本轮。</li>
 * </ul>
 *
 * <p>到期未匿名化的总量由 {@link AccountAnonymizationGauges} 以
 * {@code feige_v2_account_anonymization_backlog} 暴露（OBSERVABILITY §3.3）：
 * worker 死了或跳过堆积，读数不降——「保留期承诺已兑现」由此可证伪。
 */
@Component
public final class AccountAnonymizationWorker {

    private static final Logger log = LoggerFactory.getLogger(AccountAnonymizationWorker.class);

    private final AccountAnonymizationPort anonymization;
    private final AuditTrailPort audit;
    private final TimeProvider time;
    private final int batchSize;
    private final int maxRounds;

    public AccountAnonymizationWorker(
            AccountAnonymizationPort anonymization,
            AuditTrailPort audit,
            TimeProvider time,
            @Value("${feige.v2.identity.account-anonymize.batch-size:200}") int batchSize,
            @Value("${feige.v2.identity.account-anonymize.max-rounds:10}") int maxRounds) {
        this.anonymization = Objects.requireNonNull(anonymization, "anonymization");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.time = Objects.requireNonNull(time, "time");
        if (batchSize < 1 || maxRounds < 1) {
            throw new IllegalArgumentException("匿名化批大小与轮数上限必须 >= 1，收到 "
                    + batchSize + "/" + maxRounds);
        }
        this.batchSize = batchSize;
        this.maxRounds = maxRounds;
    }

    /** 固定延迟轮询（默认 1 小时一轮，启动后 10 分钟首跑），上一轮完成才开始下一轮。 */
    @Scheduled(fixedDelayString = "${feige.v2.identity.account-anonymize.interval-ms:3600000}",
            initialDelayString = "${feige.v2.identity.account-anonymize.initial-delay-ms:600000}")
    public void anonymizeDueAccounts() {
        runOnce(time.now());
    }

    /**
     * 可直驱的一轮（测试与运维手动触发）。@return 本轮实际匿名化的账号数。
     */
    public int runOnce(Instant now) {
        Objects.requireNonNull(now, "now");
        int anonymized = 0;
        int newlySkipped = 0;
        for (int round = 0; round < maxRounds; round++) {
            List<DueAccount> due;
            try {
                due = anonymization.findDueBatch(now, batchSize);
            } catch (RuntimeException ex) {
                // 整页拉取失败（连接/库抖动）无法继续本轮：终止并保留已推进的计数，下一 tick 重试。
                log.error("注销账号匿名化：拉取到期批失败，本轮已匿名化 {} 个账号，下一 tick 继续",
                        anonymized, ex);
                break;
            }
            if (due.isEmpty()) {
                break;
            }
            for (DueAccount account : due) {
                try {
                    if (!anonymization.anonymize(account.accountId(), now)) {
                        // 0 行 = 已被匿名化或并发副本抢先：不是失败，不得记入跳过表。
                        continue;
                    }
                    anonymized++;
                    recordAudit(account, now);
                } catch (RuntimeException ex) {
                    // 单账号失败只淘汰该账号：落跳过表后下一轮扫描不再取回，批内其余行继续。
                    newlySkipped += recordSkip(account, ex, now);
                }
            }
            if (due.size() < batchSize) {
                break;
            }
        }
        if (anonymized > 0) {
            log.info("注销账号匿名化：本轮匿名化 {} 个账号（保留期已到，身份层个人标识已抹除）", anonymized);
        }
        if (newlySkipped > 0) {
            log.warn("注销账号匿名化：{} 个账号确定性失败已记入跳过表（durable_job BLOCKED，"
                            + "job_type=ACCOUNT_ANONYMIZE_SKIP），等待人工修数后清理重放；"
                            + "跳过行仍计入 feige_v2_account_anonymization_backlog",
                    newlySkipped);
        }
        return anonymized;
    }

    /** 系统动作审计：定时任务没有登录态，按 SystemActorFact 留痕，失败不拖垮本轮。 */
    private void recordAudit(DueAccount account, Instant now) {
        try {
            audit.recordSystem("account-anonymization-worker", account.tenantId(),
                    "identity.account.anonymize", "account", account.accountId().value(),
                    "注销保留期到期：展示名/手机号/登录标识/微信绑定/MFA 票据已匿名化；"
                            + "账本与审计按合规保留不动",
                    now, null, AuditTrailPort.Outcome.ALLOWED);
        } catch (RuntimeException ex) {
            log.error("注销账号匿名化审计写入失败 accountId={}（匿名化已提交，审计缺口需人工补记）",
                    account.accountId().value(), ex);
        }
    }

    /**
     * 把一个确定性失败记入跳过表。@return 新登记的行数（0 或 1）。登记自身失败只落 ERROR
     * ——下一轮会重撞该账号，但不得拖垮批内其余账号。
     */
    private int recordSkip(DueAccount account, RuntimeException cause, Instant now) {
        String reason = cause.getClass().getSimpleName()
                + (cause.getMessage() == null || cause.getMessage().isBlank()
                        ? "" : (": " + cause.getMessage()));
        try {
            if (anonymization.markSkipped(account.accountId(), reason, now)) {
                log.error("注销账号匿名化单账号失败，已记入跳过表 accountId={} reason={}",
                        account.accountId().value(), reason);
                return 1;
            }
            log.error("注销账号匿名化单账号失败（跳过表已有该行，未重复登记） accountId={} reason={}",
                    account.accountId().value(), reason);
            return 0;
        } catch (RuntimeException markEx) {
            log.error("注销账号匿名化：跳过表写入失败 accountId={}（下一轮会重撞同一账号）",
                    account.accountId().value(), markEx);
            return 0;
        }
    }

    /** 只读：当前生效配置（测试/诊断用）。 */
    public int batchSize() {
        return batchSize;
    }

    public int maxRounds() {
        return maxRounds;
    }
}
