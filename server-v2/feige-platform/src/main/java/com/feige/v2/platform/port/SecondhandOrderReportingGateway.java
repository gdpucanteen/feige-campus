package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

public interface SecondhandOrderReportingGateway {
    String ACTION = "secondhand.order-reporting-classification";

    Optional<Classification> find(long tenantId, PublicId orderId);

    boolean compareAndSet(long tenantId, PublicId orderId, Classification expected, boolean testOrder);

    boolean claim(String key, PublicId actor, long school, PublicId order, String fingerprint, Instant now);

    void complete(String key, PublicId order, Instant now);

    record Classification(boolean testOrder, long version) {
    }
}
