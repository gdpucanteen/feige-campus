package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.Channel;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.ExternalKey;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.LocalStatus;
import com.feige.v2.commerce.domain.trade.SecondhandComplaintPolicy;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

public interface SecondhandChannelComplaintRepository {
    java.util.Optional<SecondhandComplaintPolicy> policy(long tenantId, SecondhandComplaintPolicy.Scope scope);

    boolean savePolicy(SecondhandComplaintPolicy policy, long expectedVersion, Instant now);

    java.util.Optional<SecondhandComplaintPolicy.Effective> effectivePolicy(long tenantId, Channel channel,
                                                                           String merchantRef);

    boolean insert(SecondhandChannelComplaint entry);

    Optional<SecondhandChannelComplaint> find(long tenantId, PublicId id);

    Optional<SecondhandChannelComplaint> findByExternalForUpdate(long tenantId, ExternalKey key);

    boolean compareAndSet(SecondhandChannelComplaint next, long expectedVersion);

    CursorPage<SecondhandChannelComplaint> page(long tenantId, LocalStatus status, Channel channel, PublicId cursor,
                                               int limit, Instant overdueAt);
}
