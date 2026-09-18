package com.feige.v2.platform.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.platform.event.DeadLetterEntry;

/** 死信仓储端口：死信不得静默丢弃，必须可查询、可授权重放。 */
public interface DeadLetterRepository {

    void append(DeadLetterEntry entry);

    Optional<DeadLetterEntry> find(String id);

    List<DeadLetterEntry> findOpen(int limit);

    boolean update(DeadLetterEntry entry, long expectedVersion);
}
