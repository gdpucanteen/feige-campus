package com.feige.v2.money.application;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.config.MoneyPolicy;
import com.feige.v2.money.port.DurableJobPort;
import com.feige.v2.money.port.DurableJobPort.DurableJob;
import com.feige.v2.money.port.DurableJobPort.Kind;
import com.feige.v2.money.port.PaymentGatewayPort;

/**
 * 资金任务的执行器：领取一批排队任务 → 调对应的用例 → 回填终态。
 *
 * <p><b>为什么 HTTP 只能在这里发生</b>：{@link PaymentGatewayPort} 的 javadoc 写明它只能由 worker 调用
 * ——请求线程里"事务提交后发 HTTP"会在提交与调用之间崩溃，留下"本地有单、渠道无单"；
 * 放到这里，进程崩溃后同一任务按租约被接管重放，重复外呼由渠道请求号与账本幂等键兜住。
 *
 * <p><b>本类只编排，不判定业务</b>：每种任务对应一个既有用例入口
 * （{@code invokeChannelCreate}、{@code confirmPaymentFromQuery}、{@code closeExpiredPayment}、
 * {@code submitToChannel}、{@code queryRefundFromChannel}、{@code refundLatePaymentFromChannel}、
 * {@code importStatement}、{@code reconcileFromQueue}），用例自己决定状态怎么推进、
 * 要不要再排一张后续任务；这里只看返回值决定"结单"还是"退避重投"。
 * 任何"如果订单是 X 就改成 Y"出现在本类，都说明领域规则漏到了执行层。
 *
 * <p>九类任务全部有领域出口（HANDOFF §15.5.1 的四类缺口已闭合；出款终态对账 LED-02 补齐第九类）：
 * 没有出口的类型宁可留在队列里可数，也不领进来就地标成功——"领了却什么都没做"
 * 会把一条真实的资金差异洗成 SUCCEEDED，比排队不动更危险。外部能力未配置时
 * （缺渠道凭据 ⇒ 桩件抛 503；证书在但平台公钥没配上 ⇒ 适配器抛非领域异常），
 * 一律转成"带原因的退避重投"，预算耗尽置 FAILED，差异可见且有尽头——见 {@link #decide}。
 */
public final class MoneyDurableJobWorker {

    /** 一次批次的产出，供调度层打日志与断言。 */
    public record DrainOutcome(Kind kind, int claimed, int succeeded, int retried) {
    }

    /** 单个任务的执行结论：结单，还是带原因退避重投。 */
    private sealed interface Decision permits Finished, Retry {
    }

    private record Finished() implements Decision {
    }

    private record Retry(String reason, Duration delay) implements Decision {
    }

    @FunctionalInterface
    private interface TaskHandler {
        Decision run(DurableJob job);
    }

    private final DurableJobPort jobs;
    private final PaymentApplicationService payments;
    private final RefundApplicationService refunds;
    private final StatementApplicationService statements;
    private final ReconciliationApplicationService reconciliations;
    private final WalletApplicationService wallets;
    private final MoneyPolicy policy;
    private final TimeProvider time;
    private final Map<Kind, TaskHandler> handlers = new LinkedHashMap<>();

    public MoneyDurableJobWorker(DurableJobPort jobs, PaymentApplicationService payments,
                                 RefundApplicationService refunds, StatementApplicationService statements,
                                 ReconciliationApplicationService reconciliations, MoneyPolicy policy,
                                 TimeProvider time) {
        this(jobs, payments, refunds, statements, reconciliations, null, policy, time);
    }

    public MoneyDurableJobWorker(DurableJobPort jobs, PaymentApplicationService payments,
                                 RefundApplicationService refunds, StatementApplicationService statements,
                                 ReconciliationApplicationService reconciliations, WalletApplicationService wallets,
                                 MoneyPolicy policy, TimeProvider time) {
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.refunds = Objects.requireNonNull(refunds, "refunds");
        this.statements = Objects.requireNonNull(statements, "statements");
        this.reconciliations = Objects.requireNonNull(reconciliations, "reconciliations");
        // 出款终态对账（LED-02）的执行出口；生产装配必须给，测试台装配缺失时
        // RECONCILE_PAYOUT 的 handler 在领取时按"无领域出口"拒绝（见 drain），不静默吞任务。
        this.wallets = wallets;
        this.policy = Objects.requireNonNull(policy, "policy");
        this.time = Objects.requireNonNull(time, "time");
        handlers.put(Kind.CHANNEL_CREATE_PAYMENT, this::createPaymentAtChannel);
        handlers.put(Kind.CHANNEL_QUERY_PAYMENT, this::queryPaymentAtChannel);
        handlers.put(Kind.CLOSE_EXPIRED_PAYMENT, this::closeExpiredPayment);
        handlers.put(Kind.CHANNEL_CREATE_REFUND, this::submitRefundToChannel);
        handlers.put(Kind.CHANNEL_QUERY_REFUND, this::queryRefundAtChannel);
        handlers.put(Kind.CHANNEL_REFUND_LATE_PAYMENT, this::refundLatePaymentAtChannel);
        handlers.put(Kind.IMPORT_CHANNEL_STATEMENT, this::importChannelStatement);
        handlers.put(Kind.RECONCILE_PAYMENT_ORDER, this::reconcilePaymentOrder);
        handlers.put(Kind.RECONCILE_PAYOUT, this::reconcilePayout);
    }

    /** 有领域出口、因此会被领取的任务类型。 */
    public Set<Kind> ownedKinds() {
        return Set.copyOf(handlers.keySet());
    }

    /**
     * 领取并执行一批同类型任务。
     *
     * @param limit 单批上限（{@code feige.v2.events.jobs.batch-size}）
     * @param lease 租约时长（{@code feige.v2.events.jobs.lease}）：必须大于一次渠道调用的最坏耗时
     * @throws com.feige.v2.kernel.error.V2Exception 该类型没有领域出口（调用方配置错误，拒绝静默跳过）
     */
    public DrainOutcome drain(Kind kind, String workerId, int limit, Duration lease) {
        TaskHandler handler = handlers.get(Objects.requireNonNull(kind, "kind"));
        if (handler == null) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("资金任务类型 " + kind
                    + " 没有领域出口，拒绝领取");
        }
        Instant now = time.now();
        List<DurableJob> claimed = jobs.claimDue(kind, workerId, now, limit, lease);
        int succeeded = 0;
        int retried = 0;
        for (DurableJob job : claimed) {
            Decision decision = decide(handler, job);
            if (decision instanceof Retry retry) {
                // 退避重投：attempts 由仓储侧 +1，预算耗尽后仓储自己置 FAILED，本类不判预算。
                retried++;
                if (!jobs.markFailed(job.jobId(), retry.reason(), time.now().plus(retry.delay()))) {
                    retried--;
                }
                continue;
            }
            if (jobs.markFinished(job.jobId(), time.now())) {
                succeeded++;
            }
        }
        return new DrainOutcome(kind, claimed.size(), succeeded, retried);
    }

    /**
     * 一次任务执行的异常出口：任何异常都转成"带原因的退避重投"，而不是往上抛。
     *
     * <p>为什么不在这里区分"可重试/不可重试"再决定抛不抛：往上抛会让行停在 RUNNING，
     * 租约到期后被无限次接管（{@code attempts} 根本没加过），变成一个每 60 秒撞一次的死循环；
     * 记一次失败至少让预算往前走，8 次之后仓储自己置 FAILED，差异变得可见且有尽头。
     * 错误码本身的 {@code retryable} 与 {@code detail} 会留在 {@code last_error} 里供人判断性质。
     *
     * <p><b>为什么捕获的是 RuntimeException 而不是只抓 {@code V2Exception}</b>：渠道适配器把响应
     * 转成领域值的那几步抛的就是非领域异常——{@code WechatPayV3Crypto.sign} 在
     * {@code GeneralSecurityException} 上抛 {@code IllegalStateException("签名失败")}，
     * 平台证书公钥未配置时 {@code verifyCallback} 抛 ISE（此刻 HTTP 已经发生），
     * {@code PublicId.parse} 对非 UUID 抛 {@code IllegalArgumentException}，
     * {@code Money} 的币种/溢出校验也抛 IAE。只抓 V2Exception 的话，一张这样的坏行会让
     * 整个批次（默认 batch-size=20）里排在它后面的 19 张任务一起停在 RUNNING，每轮租约到期
     * 后被同一批重领、又在同一行撞掉，资金队列就此停止前进，而 attempts 一次都没加过——
     * 上面那句"有尽头"根本不成立。平台侧同-shaped 的 {@code DurableJobRunner#runBatch}
     * 抓的是 {@code Exception}，这里对齐：预算必须为每张被领到的任务前进。
     */
    private Decision decide(TaskHandler handler, DurableJob job) {
        try {
            return handler.run(job);
        } catch (V2Exception ex) {
            return new Retry(ex.errorCode() + ": " + ex.detail(), policy.retryBackoff(job.attempt() + 1));
        } catch (RuntimeException ex) {
            return new Retry(ex.getClass().getName() + ": " + ex.getMessage(),
                    policy.retryBackoff(job.attempt() + 1));
        }
    }

    // ------------------------------------------------------------------ 九类有出口的任务

    private Decision createPaymentAtChannel(DurableJob job) {
        PaymentApplicationService.ChannelInvocationResult result = payments.invokeChannelCreate(job.subjectId());
        if (result.failure() == null) {
            return new Finished();
        }
        // "订单已终结"这类跳过不是失败：渠道调用不该再发生，任务也就没有下一次。
        return result.retryable() ? retryForGateway(result.failure(), job) : new Finished();
    }

    private Decision queryPaymentAtChannel(DurableJob job) {
        PaymentApplicationService.CallbackResult result = payments.confirmPaymentFromQuery(job.subjectId());
        // IGNORED = 渠道仍在中间态：按 gatewayQueryDelay 再查一次，这是回调丢失时的唯一收敛手段。
        return result.status() == PaymentApplicationService.CallbackResult.Status.IGNORED
                ? new Retry("渠道结果未知，稍后再查", policy.gatewayQueryDelay())
                : new Finished();
    }

    private Decision closeExpiredPayment(DurableJob job) {
        PaymentApplicationService.CallbackResult result = payments.closeExpiredPayment(job.subjectId());
        return result.status() == PaymentApplicationService.CallbackResult.Status.IGNORED
                ? new Retry("关单前渠道仍在确认，稍后再试", policy.gatewayQueryDelay())
                : new Finished();
    }

    /**
     * 提交退款给渠道。结单与否不由本方法判断渠道结果——
     * {@code submitToChannel} 自己会落终态或排下一次查询任务，任务层重复推进就是两次出金。
     */
    private Decision submitRefundToChannel(DurableJob job) {
        refunds.submitToChannel(job.subjectId());
        return new Finished();
    }

    /** 查询渠道退款结果：仍停在 PROCESSING 说明渠道还没给终态，按查询延迟再来一轮。 */
    private Decision queryRefundAtChannel(DurableJob job) {
        RefundApplicationService.RefundResult result = refunds.queryRefundFromChannel(job.subjectId());
        return result.state() == com.feige.v2.money.domain.payment.RefundState.PROCESSING
                ? new Retry("渠道退款仍在处理，稍后再查", policy.gatewayQueryDelay())
                : new Finished();
    }

    /**
     * 关单后渠道仍收款的原路退回。FAILED 即结单：补偿工单已在排队任务之前开出，
     * 人工通道已就位；确定性出款号的重复失败靠人看，不靠无限重试。
     */
    private Decision refundLatePaymentAtChannel(DurableJob job) {
        PaymentApplicationService.LateRefundOutcome outcome = payments.refundLatePaymentFromChannel(job.subjectId());
        if (outcome.stale()) {
            return new Finished();
        }
        return switch (outcome.outcome()) {
            case SUCCEEDED, FAILED -> new Finished();
            case PROCESSING, UNKNOWN -> new Retry("渠道晚付退款未到终态，稍后再查", policy.gatewayQueryDelay());
        };
    }

    /** 拉取并落库渠道账单，并为涉事订单排逐单对账任务。 */
    private Decision importChannelStatement(DurableJob job) {
        int retryMinutes = StatementApplicationService.StatementJobParams.decode(job.params()).retryMinutes();
        try {
            statements.importFromJob(job.tenantId(), job.params(), job.traceId());
            return new Finished();
        } catch (V2Exception failure) {
            if (retryMinutes <= 0) throw failure;
            return new Retry(failure.errorCode() + ": " + failure.detail(), Duration.ofMinutes(retryMinutes));
        }
    }

    /** 逐单四方对账：差异在用例内开工单，本层不重复判差异。 */
    private Decision reconcilePaymentOrder(DurableJob job) {
        reconciliations.reconcileFromQueue(job.subjectId(), job.params());
        return new Finished();
    }

    /**
     * 出款终态对账（LED-02）：超时窗已过仍无渠道终态 → 用例内已置 FAILED 并解冻，结单；
     * 已是终态（渠道同步确认落账/管理员驳回/此前已判）→ 结单，绝不重复解冻；仍在窗内 →
     * 按"距超时还剩多久"重投，不赶在渠道终态之前判死。operator 传 null（worker 触发口径，
     * 账本与审计按系统动作留痕）。
     */
    private Decision reconcilePayout(DurableJob job) {
        if (wallets == null) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                    "出款对账出口未装配（WalletApplicationService 缺失），任务 " + job.jobId() + " 拒绝领取");
        }
        WalletApplicationService.PayoutReconcileDecision decision =
                wallets.reconcileAcceptedPayout(job.subjectId(), null);
        return switch (decision.status()) {
            case RELEASED_ON_TIMEOUT, MARKED_STUCK, ALREADY_TERMINAL -> new Finished();
            case NOT_DUE_YET -> new Retry("出款受理后仍在对账超时窗内，渠道终态未回",
                    decision.recheckAfter());
        };
    }

    private Decision retryForGateway(String reason, DurableJob job) {
        return new Retry(reason, policy.retryBackoff(job.attempt() + 1));
    }
}
