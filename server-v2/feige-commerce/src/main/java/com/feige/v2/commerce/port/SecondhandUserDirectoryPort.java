package com.feige.v2.commerce.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/** Tenant-scoped read boundary for identity facts exposed in the admin secondhand profile. */
public interface SecondhandUserDirectoryPort {

    /** Exact phone-index match only; implementations must also enforce active membership in tenantId. */
    List<Identity> findByExactPhone(long tenantId, String exactPhone);

    /** Returns identity facts only when the account belongs to tenantId. */
    Optional<Identity> findByUserId(long tenantId, PublicId userId);

    /** PII is intentionally held only in-memory for the audited admin response. */
    record Identity(PublicId userId, String displayName, String phone) {
        public Identity(PublicId userId, String displayName) { this(userId, displayName, null); }

        public Identity {
            java.util.Objects.requireNonNull(userId, "userId");
            java.util.Objects.requireNonNull(displayName, "displayName");
        }
    }
}
