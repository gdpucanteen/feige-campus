package com.feige.v2.social.port;

import com.feige.v2.kernel.id.PublicId;

/**
 * Checks and locks a message that is still reportable by the caller in the trusted tenant.
 * Implementations are called inside the report write unit of work and must hold the matched
 * message/conversation rows stable until that transaction completes.
 */
@FunctionalInterface
public interface DirectMessageReportAccessPort {
    boolean reportableBy(long tenantId, PublicId reporterId, PublicId messageId);
}
