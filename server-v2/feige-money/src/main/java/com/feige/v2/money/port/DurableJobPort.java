package com.feige.v2.money.port;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * 可重放任务出口：把"必须调用外部世界"的动作排队成持久化任务，而不是在事务提交回调里发 HTTP。
 *
 * <p>每个任务都有 {@code dedupeKey}，同一外部调用只排队一次；worker 崩溃后按同一 key 重放，
 * 外部副作用的重复由下游幂等键（账本 businessEventId / 渠道请求号）兜住。
 */
public interface DurableJobPort {

    /** 幂等排队：{@code job.dedupeKey()} 已存在时不再重复入队。 */
    boolean schedule(DurableJob job);

    boolean enqueueExists(String dedupeKey);

    /** worker 完成/失败后回填；实现方负责退避重试与死信转补偿工单。 */
    boolean markFinished(PublicId jobId, Instant finishedAt);

    boolean markFailed(PublicId jobId, String reason, Instant nextRunAt);

    /**
     * worker 领取：把"到期且当前无人持有"的任务租给本 worker。
     *
     * <p>可领取的形态有两种：READY/RETRY 且 {@code runAfter} 已到，或 RUNNING 但租约已过期
     * （持锁 worker 崩溃后由后来者接管）。实现方必须以行级锁 + 条件更新保证同一任务只被一个
     * worker 拿到——两个 worker 同时调渠道就是两次扣款。
     *
     * @param limit   单批上限，避免一次领取把整个队列压在同一个连接上
     * @param lease   租约时长：必须大于一次外部调用的最坏耗时，否则慢调用会被别人接管重复执行
     * @return 本 worker 实际拿到的任务（已被置为 RUNNING 并写上租约）
     */
    List<DurableJob> claimDue(Kind kind, String workerId, Instant now, int limit, Duration lease);

    /**
     * 排队任务。
     *
     * <p>{@code subjectId} 是聚合型任务的目标引用（订单号/退款号）；{@code params} 是
     * 非聚合任务的结构化参数（账单导入的 渠道/商户/账单日、对账的账单日），两者互斥地承载
     * "这次外部调用打向谁"。允许 {@code subjectId} 为空的前提是带了非空 {@code params}——
     * 两者都空的任务无法重放，属于装配错误。
     */
    record DurableJob(PublicId jobId, Kind kind, String dedupeKey, long tenantId, PublicId subjectId,
                      Instant runAfter, int attempt, String traceId, String params) {

        public DurableJob {
            Objects.requireNonNull(jobId, "jobId");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(runAfter, "runAfter");
            if (dedupeKey == null || dedupeKey.isBlank()) {
                throw new IllegalArgumentException("任务必须携带去重键");
            }
            if (tenantId <= 0) {
                throw new IllegalArgumentException("任务必须属于具体租户");
            }
            if (attempt < 0) {
                throw new IllegalArgumentException("尝试次数不得为负");
            }
            if (subjectId == null && (params == null || params.isBlank())) {
                throw new IllegalArgumentException("任务必须能定位目标：subjectId 与 params 至少携带一个");
            }
            if (params != null && params.length() > 1024) {
                throw new IllegalArgumentException("任务参数不得超过 1024 字符");
            }
        }

        /** 兼容入口：聚合型任务（有明确 subjectId、无附加参数）。 */
        public DurableJob(PublicId jobId, Kind kind, String dedupeKey, long tenantId, PublicId subjectId,
                          Instant runAfter, int attempt, String traceId) {
            this(jobId, kind, dedupeKey, tenantId, subjectId, runAfter, attempt, traceId, null);
        }

        public static DurableJob immediate(PublicId jobId, Kind kind, long tenantId, PublicId subjectId,
                                          Instant now, String traceId) {
            return new DurableJob(jobId, kind, kind.name() + ":" + subjectId, tenantId, subjectId, now, 0, traceId);
        }

        /** 参数化任务（账单导入/逐单对账）：目标由 params 描述，去重键自带定位信息。 */
        public static DurableJob parameterized(PublicId jobId, Kind kind, String dedupeKey, long tenantId,
                                               String params, Instant runAfter, String traceId) {
            return new DurableJob(jobId, kind, dedupeKey, tenantId, null, runAfter, 0, traceId, params);
        }

        public DurableJob retryAt(Instant newRunAfter) {
            return new DurableJob(jobId, kind, dedupeKey, tenantId, subjectId, newRunAfter, attempt + 1, traceId,
                    params);
        }
    }

    /** 任务类型即"外部世界的一次副作用"，全部可重放。 */
    enum Kind {
        /** 调渠道下单/取预支付参数。 */
        CHANNEL_CREATE_PAYMENT,
        /** 主动查询渠道支付结果（回调丢失或状态未知时的唯一收敛手段）。 */
        CHANNEL_QUERY_PAYMENT,
        /** 调渠道退款。 */
        CHANNEL_CREATE_REFUND,
        /** 查询渠道退款结果。 */
        CHANNEL_QUERY_REFUND,
        /** 关单后渠道仍收款：原路退回（补偿，不改本地状态）。 */
        CHANNEL_REFUND_LATE_PAYMENT,
        /** 超时关单。 */
        CLOSE_EXPIRED_PAYMENT,
        /** 导入渠道账单。 */
        IMPORT_CHANNEL_STATEMENT,
        /** 单笔订单四方对账。 */
        RECONCILE_PAYMENT_ORDER,
        /**
         * 出款受理后的终态对账（LED-02）：渠道异步受理（ACCEPTED_ASYNC）不等于到账，
         * 受理点按 {@code money.payoutReconcileTimeoutMinutes} 排一张本任务；到期时提现单
         * 仍停在 PENDING（渠道终态回调未到）即置 FAILED 并解冻，走人工核实。
         * 去重键 = {@code RECONCILE_PAYOUT:<withdrawalId>}，同单只排一张。
         */
        RECONCILE_PAYOUT
    }
}
