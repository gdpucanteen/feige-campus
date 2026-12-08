package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.port.SecondhandLegacyRepublishPort;
import com.feige.v2.commerce.port.SecondhandLegacyRepublishPort.ConsentRecord;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

class V2AdminLegacyRepublishControllerTest {

    private static final long TENANT = 101L;
    private final SecondhandLegacyRepublishPort records = mock(SecondhandLegacyRepublishPort.class);
    private final AdminAuditService audit = mock(AdminAuditService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        TenantApplicationService tenants = V2AdminEndpointHarness.tenants();
        mvc = V2AdminEndpointHarness.mvc(new V2AdminLegacyRepublishController(records, audit), tenants);
    }

    @Test
    void pageIsTenantScopedAndSensitiveReadRequiresReasonAndIsAudited() throws Exception {
        PublicId source = PublicId.random();
        PublicId target = PublicId.random();
        PublicId seller = PublicId.random();
        Instant consentedAt = Instant.parse("2026-12-01T03:04:05Z");
        when(records.page(eq(TENANT), eq(seller), eq(null), eq(20)))
                .thenReturn(new CursorPage<>(List.of(new ConsentRecord(TENANT, source, target, seller, 7,
                        "secondhand-identity-v1", consentedAt)), null, false));

        mvc.perform(get("/api/v2/admin/secondhand/legacy-republish-consents")
                        .param("sellerId", seller.value())
                        .param("reason", "核查历史商品实名重发同意记录")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].sourceListingId").value(source.value()))
                .andExpect(jsonPath("$.items[0].republishedListingId").value(target.value()))
                .andExpect(jsonPath("$.items[0].sellerId").value(seller.value()))
                .andExpect(jsonPath("$.items[0].consentVersion").value("secondhand-identity-v1"))
                .andExpect(jsonPath("$.hasMore").value(false));

        verify(records).page(TENANT, seller, null, 20);
        verify(audit).record(any(), eq(AdminAuditService.SensitiveAction.SECONDHAND_LEGACY_REPUBLISH_VIEW),
                eq("secondhand_legacy_republish_consent"), org.mockito.ArgumentMatchers.isNull(),
                eq("核查历史商品实名重发同意记录"), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.isNull(), any(), any(), any());
    }

    @Test
    void rejectsMissingReasonAndInvalidCursorBeforeReading() throws Exception {
        mvc.perform(get("/api/v2/admin/secondhand/legacy-republish-consents")
                        .param("reason", "有")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v2/admin/secondhand/legacy-republish-consents")
                        .param("reason", "核查记录")
                        .param("cursor", "not-an-id")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsUnboundedPageBeforeReadingSensitiveRecords() throws Exception {
        mvc.perform(get("/api/v2/admin/secondhand/legacy-republish-consents")
                        .param("reason", "核查历史同意记录")
                        .param("limit", "101")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(records);
    }
}
