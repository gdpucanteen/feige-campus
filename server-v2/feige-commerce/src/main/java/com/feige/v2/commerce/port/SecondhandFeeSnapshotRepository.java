package com.feige.v2.commerce.port;

import java.util.Optional;

import com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot;
import com.feige.v2.kernel.id.PublicId;

/** Tenant-scoped immutable fee facts for secondhand orders. */
public interface SecondhandFeeSnapshotRepository {
    boolean insert(SecondhandFeeSnapshot snapshot);
    Optional<SecondhandFeeSnapshot> find(long tenantId, PublicId orderId);
}
