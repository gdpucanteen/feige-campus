package com.feige.v2.commerce.port;

import com.feige.v2.kernel.id.PublicId;

/** Validation of the optional image attached to a rider handoff offer. */
@FunctionalInterface
public interface ErrandHandoffMediaPort {

    void requireAttachableImage(long tenantId, PublicId uploaderId, PublicId mediaId);
}
