package com.feige.v2.money.application;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
 * <p><b>本类只编排，不判定业务</b>：每种任务对应一个既有用例入口（{@code invokeChannelCreate}、
 * {@code confirmPaymentFromQuery}、{@code closeExpiredPayment}、{@code submitToChannel}），
 * 用例自己决定状态怎么推进、要不要再排一张后续任务；这里只看返回值决定"结单"还是"退避重投"。
 * 任何"如果订单是 X 就改成 Y"出现在本类，都说明领域规则漏到了执行层。
 *
 * <p><b>只领取自己确有出口的类型</b>（{@link #ownedKinds()}）：其余类型（{@link #unownedKinds()}）
 * 的领域用例还不存在，宁可让任务留在队列里可被数出来，也不领进来然后就地标成功——
 * "领了却什么都没做"会把一条真实的资金差异洗成 SUCCEEDED，比排队不动更危险。
 * 未领取行的堆积由 {@code durable_job} 的 READY/RETRY 计数暴露给运维（见台账登记）。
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
    private final MoneyPolicy policy;
    private final TimeProvider time;
    private final Map<Kind, TaskHandler> handlers = new LinkedHashMap<>();

    public MoneyDurableJobWorker(DurableJobPort jobs, PaymentApplicationService payments,
                                 RefundApplicationService refunds, MoneyPolicy policy, TimeProvider time) {
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.refunds = Objects.requireNonNull(refunds, "refunds");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.time = Objects.requireNonNull(time, "time");
        handlers.put(Kind.CHANNEL_CREATE_PAYMENT, this::createPaymentAtChannel);
        handlers.put(Kind.CHANNEL_QUERY_PAYMENT, this::queryPaymentAtChannel);
        handlers.put(Kind.CLOSE_EXPIRED_PAYMENT, this::closeExpiredPayment);
        handlers.put(Kind.CHANNEL_CREATE_REFUND, this::submitRefundToChannel);
    }

    /** 有领域出口、因此会被领取的任务类型。 */
    public Set<Kind> ownedKinds() {
        return Set.copyOf(handlers.keySet());
    }

    /**
     * 没有领域出口、因此<b>不领取</b>的任务类型。每一项都对应一处尚未建成的用例，不是遗漏：
     * <ul>
     *   <li>{@code CHANNEL_QUERY_REFUND}：{@link PaymentGatewayPort} 只有 {@code refund(...)}，
     *       没有"查退款结果"的出口，退款停在 PROCESSING 时无处可查；</li>
     *   <li>{@code CHANNEL_REFUND_LATE_PAYMENT}：关单后渠道仍收款要"按原交易退回"，而
     *       {@link RefundApplicationService} 的入口是退款单号，这条路径没有退款单；</li>
     *   <li>{@code IMPORT_CHANNEL_STATEMENT}：渠道账单由 {@code ReconciliationPort} 现读现比，
     *       没有"导入落库"的用例；</li>
     *   <li>{@code RECONCILE_PAYMENT_ORDER}：对账需要账单日期，而任务只带主体 ID（没有日期列）。</li>
     * </ul>
     */
    public Set<Kind> unownedKinds() {
        Set<Kind> rest = new LinkedHashSet<>(List.of(Kind.values()));
        rest.removeAll(handlers.keySet());
        return Set.copyOf(rest);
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
                    + " 没有领域出口，拒绝领取（详见 MoneyDurableJobWorker#unownedKinds）");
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
     * 一次任务执行的异常出口：领域异常一律转成"带原因的退避重投"，而不是往上抛。
     *
     * <p>为什么不在这里区分"可重试/不可重试"再决定抛不抛：往上抛会让行停在 RUNNING，
     * 租约到期后被无限次接管（{@code attempts} 根本没加过），变成一个每 60 秒撞一次的死循环；
     * 记一次失败至少让预算往前走，8 次之后仓储自己置 FAILED，差异变得可见且有尽头。
     * 错误码本身的 {@code retryable} 与 {@code detail} 会留在 {@code last_error} 里供人判断性质。
     */
    private Decision decide(TaskHandler handler, DurableJob job) {
        try {
            return handler.run(job);
        } catch (V2Exception ex) {
            return new Retry(ex.errorCode() + ": " + ex.detail(), policy.retryBackoff(job.attempt() + 1));
        }
    }

    // ------------------------------------------------------------------ 四类有出口的任务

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

    private Decision retryForGateway(String reason, DurableJob job) {
        return new Retry(reason, policy.retryBackoff(job.attempt() + 1));
    }
}
