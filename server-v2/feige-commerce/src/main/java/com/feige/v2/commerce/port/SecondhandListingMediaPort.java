package com.feige.v2.commerce.port;

import java.util.List;

import com.feige.v2.kernel.id.PublicId;

/** Media ownership and availability gate for secondhand listing writes. */
@FunctionalInterface
public interface SecondhandListingMediaPort {

    void requireAttachableImages(long tenantId, PublicId actorId, List<PublicId> mediaIds);
}
