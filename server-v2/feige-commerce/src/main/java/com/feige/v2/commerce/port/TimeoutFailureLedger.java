package com.feige.v2.commerce.port;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.kernel.id.PublicId;

/**
 * 超时任务的失败账（P1-4）：让"永久失败的超时任务"有一个出口，而不是每 30 秒被重扫一次、永不停止。
 *
 * <p>缺口形状：调度器对单任务异常只记一行 ERROR 日志（"保持原状，下一轮重扫"）。这在**瞬时**故障上
 * 是正确设计，但对**确定性失败**（数据损坏、约束冲突、领域永久拒绝）没有终点——而且这类僵尸单据
 * 每轮都真实占用一个页配额（单类单轮上限 {@code MAX_PAGES_PER_KIND × batch-size}），攒够了就把
 * 正常单据挤出去，全程无计数、无退避、无告警。
 *
 * <p>本端口给出的三条纪律：
 * <ol>
 *   <li><b>计数 + 退避</b>：失败即 {@code attempts+1}；未达上限按 {@link Policy#retryBackoff()} 退避，
 *       调度器据此跳过还没到重试时刻的单据——不再每轮硬撞；</li>
 *   <li><b>死信但不静默</b>：达上限转 {@code DEAD_LETTER}，按 {@link Policy#deadLetterBackoff()}
 *       以低频**继续重放**（不是永久丢弃），同时由调用方记 ERROR 与读数上报。
 *       低频重放而非永久停止是刻意的：骑手封禁/账户冻结这类失败会在恢复后自行生效，
 *       把它做成"必须人工复位"就会把一次可自愈的故障变成一次人工工单；</li>
 *   <li><b>成功即清账</b>：处理成功必须 {@link #clear}</b>，否则退避状态会粘在一个已经好的单据上。</li>
 * </ol>
 *
 * <p>租户维度刻意不进本端口：调度器跨租户轮转，失败账按 (超时类, 聚合类型, 聚合 ID) 定位，
 * 与租户无关（落库分类为 GLOBAL，不设 tenant_id 列）。
 */
public interface TimeoutFailureLedger {

    /** 聚合类型：落库列值即领域口径，避免调用方各自拼字符串拼歪。 */
    enum AggregateType {
        ERRAND_ORDER("errand_order"),
        SECONDHAND_ORDER("secondhand_order");

        private final String column;

        AggregateType(String column) {
            this.column = column;
        }

        /** 落库列值（与 {@code commerce_settlement_command.aggregate_type} 同口径）。 */
        public String column() {
            return column;
        }
    }

    /**
     * 失败账状态：落库列值即本枚举名。
     *
     * <p>提到端口上（原先只是适配器里的两个私有字符串常量）是因为**读数侧要按它分组**：
     * 失败账积压指标以 {@code state} 为 label，若读写两侧各拼一份字面量，
     * 改名只发生在一处时指标会照常有数据、只是永远与写入侧对不上（"恒不响"那一族）。
     */
    enum State {
        /** 未达上限，按普通退避重试。 */
        RETRY,
        /** 达上限，按死信间隔低频重放（不是永久丢弃）。 */
        DEAD_LETTER
    }

    /**
     * 退避口径。
     *
     * @param maxAttempts       达到该次数即转 {@code DEAD_LETTER}（必须 >= 1）
     * @param retryBackoff      死信之前的退避间隔
     * @param deadLetterBackoff 死信之后的低频重放间隔（必须 >= retryBackoff 才有意义）
     */
    record Policy(int maxAttempts, Duration retryBackoff, Duration deadLetterBackoff) {

        public Policy {
            if (maxAttempts < 1) {
                throw new IllegalArgumentException("maxAttempts 必须 >= 1: " + maxAttempts);
            }
            requirePositive(retryBackoff, "retryBackoff");
            requirePositive(deadLetterBackoff, "deadLetterBackoff");
            if (deadLetterBackoff.compareTo(retryBackoff) < 0) {
                throw new IllegalArgumentException("deadLetterBackoff 不得小于 retryBackoff：死信之后应当更慢，"
                        + "否则 DEAD_LETTER 只是换了个名字的每轮硬撞");
            }
        }

        private static void requirePositive(Duration value, String name) {
            Objects.requireNonNull(value, name);
            if (value.isZero() || value.isNegative()) {
                throw new IllegalArgumentException(name + " 必须为正: " + value);
            }
        }
    }

    /** 一次超时任务失败的事实。{@code errorCode} 只有领域拒绝（{@code V2Exception}）才有。 */
    record Failure(String timeoutKind, AggregateType aggregateType, PublicId aggregateId,
                   String errorClass, String errorCode, String message, Instant at) {

        private static final int MESSAGE_WIDTH = 512;

        public Failure {
            requireText(timeoutKind, "timeoutKind");
            Objects.requireNonNull(aggregateType, "aggregateType");
            Objects.requireNonNull(aggregateId, "aggregateId");
            requireText(errorClass, "errorClass");
            Objects.requireNonNull(at, "at");
            // 超宽由本类截断而不是让数据库抛：一条消息过长不得让"记账"本身失败，
            // 那会把可观测性问题升级成调度器中断。与 outbox 的 last_error 列同口径。
            message = message == null || message.isBlank() ? "(无消息)" : message;
            if (message.length() > MESSAGE_WIDTH) {
                message = message.substring(0, MESSAGE_WIDTH);
            }
        }

        private static void requireText(String value, String name) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(name + " 不得为空");
            }
        }
    }

    /**
     * 记一次失败并推进退避状态，返回累计失败次数。
     *
     * <p>并发下允许轻微少计（多副本同时记同一单据）：代价只是死信晚一次到达，
     * 而为此加租约会把"记一次失败"变成需要跨进程协调的重操作。
     */
    int recordFailure(Failure failure, Policy policy);

    /** 处理成功后清除失败账；没有行也视为成功（幂等），不抛异常。 */
    void clear(String timeoutKind, AggregateType aggregateType, PublicId aggregateId);

    /**
     * 本批候选里"还没到重试时刻"的聚合 ID：退避中的与死信待重放的都算。调用方据此跳过它们。
     *
     * <p>这是 P1-4 的关键一刀——僵尸单据不再每轮吃一个页配额，而是在自己的时钟上低频重试。
     */
    Set<PublicId> notDue(String timeoutKind, AggregateType aggregateType, Collection<PublicId> candidates,
                         Instant now);

    /** 当前处于死信态的条数，供告警读数（拉模式）。 */
    int deadLetterCount();
}
