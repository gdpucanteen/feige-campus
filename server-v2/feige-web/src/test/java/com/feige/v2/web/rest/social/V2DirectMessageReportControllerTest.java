package com.feige.v2.web.rest.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.ReportApplicationService;
import com.feige.v2.social.application.ReportApplicationService.Filing;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import static com.feige.v2.web.rest.social.V2SocialEndpointHarness.IDEMPOTENCY_KEY;
import static com.feige.v2.web.rest.social.V2SocialEndpointHarness.STUDENT;
import static com.feige.v2.web.rest.social.V2SocialEndpointHarness.T0;
import static com.feige.v2.web.rest.social.V2SocialEndpointHarness.TENANT_A;
import static com.feige.v2.web.rest.social.V2SocialEndpointHarness.mvc;
import static com.feige.v2.web.rest.social.V2SocialEndpointHarness.snapshot;
import static com.feige.v2.web.rest.social.V2SocialEndpointHarness.tenants;

class V2DirectMessageReportControllerTest {
    private static final PublicId MESSAGE = PublicId.random();
    private static final PublicId REPORT = PublicId.random();
    private ReportApplicationService reports;
    private StudentVerificationApplicationService profiles;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reports = mock(ReportApplicationService.class);
        profiles = mock(StudentVerificationApplicationService.class);
        when(profiles.snapshotFor(any(), anyLong())).thenReturn(snapshot());
        mvc = mvc(new V2DirectMessageReportController(reports, profiles), tenants());
    }

    @Test
    void reportsExactMessageWithIdempotencyAndTypedTarget() throws Exception {
        var report = new Report(REPORT, MESSAGE, ReactionTargetType.DIRECT_MESSAGE, TENANT_A, STUDENT,
                Report.Reason.HARASSMENT, null, Report.Status.PENDING, false, T0, null, null, null);
        when(reports.file(any(), any(), any(), any(), any())).thenReturn(new Filing(report, false, 1, false));

        mvc.perform(post("/api/v2/dm/messages/" + MESSAGE.value() + "/reports")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType("application/json").content("{\"reason\":\"HARASSMENT\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reportId").value(REPORT.value()))
                .andExpect(jsonPath("$.status").value("RECEIVED"));

        ArgumentCaptor<SocialCommandContext> context = ArgumentCaptor.forClass(SocialCommandContext.class);
        verify(reports).file(context.capture(), eq(MESSAGE), eq(ReactionTargetType.DIRECT_MESSAGE),
                eq(Report.Reason.HARASSMENT), eq(null));
        assertThat(context.getValue().verification()).isEqualTo(VerificationStatus.VERIFIED);
    }

    @Test
    void missingIdempotencyAndInvalidMessageIdAreRejectedBeforeReportService() throws Exception {
        mvc.perform(post("/api/v2/dm/messages/not-a-uuid/reports")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType("application/json").content("{\"reason\":\"OTHER\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v2/dm/messages/" + MESSAGE.value() + "/reports")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json").content("{\"reason\":\"OTHER\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(reports);
    }

}
