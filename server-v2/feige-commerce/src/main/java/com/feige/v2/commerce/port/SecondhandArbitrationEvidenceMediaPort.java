package com.feige.v2.commerce.port;

import com.feige.v2.kernel.id.PublicId;

/** 仲裁证据挂载前，在同一交易事务内锁定并校验媒体。 */
@FunctionalInterface
public interface SecondhandArbitrationEvidenceMediaPort {

    void requireAttachable(long tenantId, PublicId uploaderId, PublicId mediaId);
}
