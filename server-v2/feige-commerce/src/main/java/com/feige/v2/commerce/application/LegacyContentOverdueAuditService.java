package com.feige.v2.commerce.application;

import java.time.Instant;

import com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository;
import com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository.AuditRow;
import com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository.ContentFamily;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/** School-scoped reads of legacy disposal metadata. */
public final class LegacyContentOverdueAuditService {
    private final LegacyContentOverdueAuditRepository audits;

    public LegacyContentOverdueAuditService(LegacyContentOverdueAuditRepository audits) {
        this.audits = audits;
    }

    public CursorPage<AuditRow> page(long tenantId, ContentFamily family, Instant from, Instant to,
                                     PublicId cursor, int limit) {
        return audits.page(tenantId, family, from, to, cursor, limit);
    }
}
