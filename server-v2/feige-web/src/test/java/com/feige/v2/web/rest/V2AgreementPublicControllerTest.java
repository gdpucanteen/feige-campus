package com.feige.v2.web.rest;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.platform.operation.AgreementDocument;
import com.feige.v2.platform.operation.AgreementDocumentPage;
import com.feige.v2.platform.operation.AgreementService;
import com.feige.v2.platform.operation.AgreementWithdrawn;
import com.feige.v2.web.error.RestErrorHandler;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class V2AgreementPublicControllerTest {
    @Test
    void richTextImageLoadsWithoutClientHeadersAndDeniesUnpublishedImages() throws Exception {
        var media = mock(com.feige.v2.platform.media.MediaApplicationService.class);
        var agreements = mock(com.feige.v2.platform.operation.AgreementStore.class);
        var id = com.feige.v2.kernel.id.PublicId.random();
        var body = new byte[] {1, 2, 3};
        when(media.readPublicAgreementImage(id, agreements))
                .thenReturn(new com.feige.v2.platform.media.MediaApplicationService.ImageContent("image/png",
                        new java.io.ByteArrayInputStream(body), body.length))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("规则图片尚未发布"));
        var properties = new com.feige.v2.web.config.V2GatewayProperties(null, true, null, null, null);
        var gate = new com.feige.v2.web.security.V2GatewayGateFilter(new tools.jackson.databind.json.JsonMapper(),
                "2.0.0", com.feige.v2.web.security.WriteGate.fromStartupConfig(true), properties.gateExemptPaths());
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new V2PublicAgreementImageController(media, agreements))
                .setControllerAdvice(new RestErrorHandler()).addFilters(gate).build();
        String path = "/api/v2/agreements/images/" + id.value() + "/preview";
        mvc.perform(get(path))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(content().contentType("image/png"))
                .andExpect(content().bytes(body));
        mvc.perform(get(path)).andExpect(status().isNotFound());
    }
    @Test
    void oldArticleLinkReturnsWithdrawalDetailsWithoutCaching() throws Exception {
        AgreementService agreements = mock(AgreementService.class);
        when(agreements.getPublished("OLD_RULES")).thenThrow(
                new AgreementWithdrawn(Optional.of(new AgreementWithdrawn.Replacement("NEW_RULES", "新规则"))));
        when(agreements.getPublished("NO_REPLACEMENT")).thenThrow(new AgreementWithdrawn(Optional.empty()));
        when(agreements.getPublished("DRAFT_RULES"))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("协议尚未发布"));
        Instant now = Instant.parse("2026-12-01T00:00:00Z");
        when(agreements.getPublished("NEW_RULES")).thenReturn(new AgreementDocument("NEW_RULES", "新规则", "<p>正文</p>",
                "v1", AgreementDocument.Status.PUBLISHED, "admin-1", now, now));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new V2AgreementPublicController(agreements))
                .setControllerAdvice(new RestErrorHandler()).build();

        mvc.perform(get("/api/v2/agreements/OLD_RULES"))
                .andExpect(status().isNotFound())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.details.agreementWithdrawn").value(true))
                .andExpect(jsonPath("$.details.replacementDocKey").value("NEW_RULES"))
                .andExpect(jsonPath("$.details.replacementTitle").value("新规则"));
        mvc.perform(get("/api/v2/agreements/NO_REPLACEMENT"))
                .andExpect(status().isNotFound())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.details.agreementWithdrawn").value(true))
                .andExpect(jsonPath("$.details.replacementDocKey").doesNotExist());
        mvc.perform(get("/api/v2/agreements/DRAFT_RULES"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.details.agreementWithdrawn").doesNotExist());
        mvc.perform(get("/api/v2/agreements/NEW_RULES"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.content").value("<p>正文</p>"));
    }

    @Test
    void directoryOnlyEmitsPublicSummaryFields() throws Exception {
        AgreementService agreements = mock(AgreementService.class);
        when(agreements.listPublished(null, 50, null)).thenReturn(new AgreementDocumentPage(List.of(new AgreementDocument.Summary(
                AgreementDocument.KEY_TRADING_RULES, "二手交易规则", "v1",
                AgreementDocument.Status.PUBLISHED, "admin-1", Instant.parse("2026-12-01T00:00:00Z"), 2L)), null, false));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new V2AgreementPublicController(agreements)).build();

        mvc.perform(get("/api/v2/agreements"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].docKey").value("TRADING_RULES"))
                .andExpect(jsonPath("$.items[0].title").value("二手交易规则"))
                .andExpect(jsonPath("$.items[0].version").value("v1"))
                .andExpect(jsonPath("$.items[0].updatedAt").exists())
                .andExpect(jsonPath("$.items[0].content").doesNotExist())
                .andExpect(jsonPath("$.items[0].status").doesNotExist())
                .andExpect(jsonPath("$.items[0].updatedBy").doesNotExist());
    }
}
