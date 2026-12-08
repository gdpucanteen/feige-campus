package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.feige.v2.commerce.application.SecondhandListingAppealApplicationService;
import com.feige.v2.commerce.port.SecondhandListingAppealRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.operation.AdminAuditService;
import org.junit.jupiter.api.Test;

class V2AdminSecondhandAppealControllerTest {

    private static final long SCHOOL = V2AdminEndpointHarness.TENANT_A;
    private static final String BASE = "/api/v2/admin/secondhand/appeals";
    private final SecondhandListingAppealApplicationService appeals =
            mock(SecondhandListingAppealApplicationService.class);
    private final MediaApplicationService media = mock(MediaApplicationService.class);
    private final AdminAuditService audit = mock(AdminAuditService.class);
    private final V2AdminSecondhandAppealController controller =
            new V2AdminSecondhandAppealController(appeals, media, audit, UnitOfWork.passthrough());
    private final org.springframework.test.web.servlet.MockMvc mvc =
            V2AdminEndpointHarness.mvc(controller, V2AdminEndpointHarness.tenants());

    @Test
    void studentCannotReadQueueOrIssueEvidencePreview() throws Exception {
        mvc.perform(get(BASE).header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/" + PublicId.random().value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(appeals, media);
    }

    @Test
    void detailChecksCaseMediaAuthorizationBeforeSigningPreviewUrl() throws Exception {
        PublicId appealId = PublicId.random();
        PublicId evidenceId = PublicId.random();
        var appeal = new SecondhandListingAppealRepository.Appeal(PublicId.random(), SCHOOL,
                PublicId.random(), PublicId.random(), PublicId.random(), "补充说明该商品符合规则", V2AdminEndpointHarness.T0,
                List.of(evidenceId), null, null, null, null);
        when(appeals.detail(any(), eq(appealId))).thenReturn(appeal);
        when(appeals.requireEvidenceMedia(any(), eq(appeal.appealId()), eq(evidenceId)))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("申诉证据不存在"));

        mvc.perform(get(BASE + "/" + appealId.value()).header("Authorization", "Bearer admin-token"))
                .andExpect(status().isNotFound());

        verify(appeals).requireEvidenceMedia(any(), eq(appeal.appealId()), eq(evidenceId));
        verify(media, never()).issueAdminPreviewUrl(any(), any());
    }

    @Test
    void queueUsesAuthenticatedSchoolInsteadOfCallerSuppliedSchoolId() throws Exception {
        when(appeals.pending(any(), eq(null), eq(20)))
                .thenReturn(new CursorPage<>(List.of(), null, false));

        mvc.perform(get(BASE).param("schoolId", "202").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray());

        verify(appeals).pending(eq(V2AdminEndpointHarness.admin(SCHOOL)), eq(null), eq(20));
    }
}
