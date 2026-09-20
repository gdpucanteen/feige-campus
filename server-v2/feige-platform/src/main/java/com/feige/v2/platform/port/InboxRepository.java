package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.platform.event.InboxEvent;

/** Inbox 仓储端口：幂等判定的唯一事实源，禁止用 Redis TTL 替代。 */
public interface InboxRepository {

    Optional<InboxEvent> find(String eventId, String consumerGroup);

    /** @return false 表示已被其他消费者抢先登记（唯一键冲突），调用方必须重读并走重复分支 */
    boolean insertIfAbsent(InboxEvent event);

    /**
     * 推进行状态。CAS 锚是调用方从行里读到的<b>旧 attempts</b>：
     * markFailed 之后聚合的 attempts 已 +1，行上还是旧值——锚定旧值才能让
     * "失败计数持久化"这一步真正落库（锚定新值则永远失配，RETRY 永远进不了死信台账，
     * DeadLetterReplayIT 实证）。失配 = 另一消费者已推进，本更新该输。
     *
     * @param expectedAttempts 本轮消费开始前行上的 attempts 值
     * @return false 表示 CAS 失配（并发推进）或行已 PROCESSED
     */
    boolean update(InboxEvent event, int expectedAttempts);

    /**
     * 死信重放前置：把 FAILED 行重置回 RECEIVED、attempts 归零，让重投的消息能重新走
     * 完整消费流程（否则模板一读到 attempts≥max 就立刻再判死信）。
     *
     * @return false 表示行不存在或已是 PROCESSED（已生效的事件绝不允许被重放改写）
     */
    boolean resetForReplay(String eventId, String consumerGroup);
}
