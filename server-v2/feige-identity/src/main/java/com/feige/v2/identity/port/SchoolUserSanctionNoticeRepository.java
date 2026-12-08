package com.feige.v2.identity.port;

import com.feige.v2.kernel.id.PublicId;
import java.time.Instant;
import java.util.List;

/** 处分本人通知的事务 outbox；dispatch 至少一次，通知事实按 outbox id 幂等。 */
public interface SchoolUserSanctionNoticeRepository {
    int materializeExpired(Instant at, int limit);
    List<Notice> pending(int limit);
    void delivered(PublicId noticeId, Instant at);
    void failed(PublicId noticeId, String errorCode, Instant at);

    record Notice(PublicId id, long tenantId, PublicId recipientId, PublicId sanctionId,
            String operation, String publicReason, List<String> actionKeys, Instant startsAt,
            Instant endsAt, String appealStatus, String reviewReason, Instant createdAt) {
        public Notice { actionKeys = List.copyOf(actionKeys); }
    }
}
