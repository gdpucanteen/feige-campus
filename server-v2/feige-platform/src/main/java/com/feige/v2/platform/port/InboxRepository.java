package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.platform.event.InboxEvent;

/** Inbox 仓储端口：幂等判定的唯一事实源，禁止用 Redis TTL 替代。 */
public interface InboxRepository {

    Optional<InboxEvent> find(String eventId, String consumerGroup);

    /** @return false 表示已被其他消费者抢先登记（唯一键冲突），调用方必须重读并走重复分支 */
    boolean insertIfAbsent(InboxEvent event);

    boolean update(InboxEvent event, Instant expectedSeenAt);
}
