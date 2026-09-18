package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.platform.event.CallbackInboxRecord;

public interface CallbackInboxRepository {

    /** @return false 表示 (channel, notificationId) 已存在 —— 渠道重复投递 */
    boolean appendIfAbsent(CallbackInboxRecord record);

    Optional<CallbackInboxRecord> find(String channel, String notificationId);

    Optional<CallbackInboxRecord> findById(String id);

    boolean update(CallbackInboxRecord record, long expectedVersion);

    long countUnprocessed(Instant now);
}
