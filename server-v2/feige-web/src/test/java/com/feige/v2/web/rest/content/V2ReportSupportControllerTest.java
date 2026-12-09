package com.feige.v2.web.rest.content;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.FeedbackTicket;
import com.feige.v2.platform.operation.OperationApplicationService;
import com.feige.v2.social.application.DirectMessageFeedbackEvidenceService;
import com.feige.v2.social.application.ReportApplicationService;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;
import com.feige.v2.web.error.RestErrorHandler;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.config.V2GatewayProperties;
import com.feige.v2.web.config.V2ValueJsonModule;
import com.feige.v2.web.security.V2AuthenticationFilter;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class V2ReportSupportControllerTest {
    private static final PublicId ACCOUNT = PublicId.random();
    private static final PublicId REPORT_ID = PublicId.random();
    private static final PublicId TICKET_ID = PublicId.random();
    private static final long TENANT = 101L;
    private static final Instant NOW = Instant.parse("2026-12-09T00:00:00Z");
    private static final ActiveTenant STUDENT = new ActiveTenant(ACCOUNT, TENANT, TENANT,
            ActorRole.STUDENT, 1L, null);

    private ReportApplicationService reports;
    private OperationApplicationService operations;
    private DirectMessageFeedbackEvidenceService evidence;
    private MockMvc mvc;
    private AtomicBoolean insideTransaction;

    @BeforeEach
    void setUp() {
        reports = mock(ReportApplicationService.class);
        operations = mock(OperationApplicationService.class);
        evidence = mock(DirectMessageFeedbackEvidenceService.class);
        insideTransaction = new AtomicBoolean();
        StudentVerificationApplicationService profiles = mock(StudentVerificationApplicationService.class);
        when(profiles.snapshotFor(eq(ACCOUNT), eq(TENANT))).thenReturn(
                new StudentVerificationApplicationService.VerificationSnapshot(ACCOUNT, TENANT,
                        com.feige.v2.contracts.access.VerificationStatus.UNVERIFIED, null,
                        com.feige.v2.contracts.access.SchoolAccessPolicyMode.OFF, 1L, null));
        TenantApplicationService tenants = mock(TenantApplicationService.class);
        when(tenants.authenticate("student-token")).thenReturn(new AuthenticatedRequest(STUDENT,
                new TokenClaims("token", ACCOUNT, PublicId.random(), TENANT, 1L, TENANT,
                        ActorRole.STUDENT, NOW, NOW.plusSeconds(900))));
        UnitOfWork transactions = new UnitOfWork() {
            @Override
            public <T> T inTransaction(Supplier<T> action) {
                insideTransaction.set(true);
                try {
                    return action.get();
                } finally {
                    insideTransaction.set(false);
                }
            }
        };
        doAnswer(invocation -> {
            org.assertj.core.api.Assertions.assertThat(insideTransaction.get()).isTrue();
            return null;
        }).when(evidence).link(eq(TENANT), eq(TICKET_ID), eq(ACCOUNT), eq(REPORT_ID), eq(ACCOUNT), eq(NOW));
        JsonMapper viewMapper = JsonMapper.builder().addModule(new V2ValueJsonModule())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .changeDefaultPropertyInclusion(inc -> inc.withValueInclusion(JsonInclude.Include.NON_NULL)).build();
        mvc = MockMvcBuilders.standaloneSetup(new V2ReportSupportController(reports, operations, evidence,
                        profiles, TimeProvider.fixed(NOW), transactions))
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(viewMapper))
                .addFilters(new TraceIdFilter(), new V2AuthenticationFilter(tenants,
                        new JsonMapper(), new V2GatewayProperties(null, false, null, null, null).publicPaths()))
                .build();
    }

    @Test
    void createsOneSupportTicketAndLinksOnlyTheReportInsideOneTransaction() throws Exception {
        when(reports.myReport(any(), eq(REPORT_ID))).thenReturn(Report.pending(REPORT_ID, PublicId.random(),
                ReactionTargetType.DIRECT_MESSAGE, TENANT, ACCOUNT, Report.Reason.HARASSMENT, null, NOW, false));
        when(evidence.feedbackTicketOfReport(TENANT, ACCOUNT, REPORT_ID)).thenReturn(Optional.empty());
        when(operations.submitFeedback(eq(STUDENT), eq("ABUSE"), any(), any()))
                .thenReturn(FeedbackTicket.open(TICKET_ID, TENANT, ACCOUNT, "ABUSE", "私信举报跟进",
                        null, NOW));

        mvc.perform(post("/api/v2/reports/{reportId}/feedback", REPORT_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "report-follow-up-001"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.feedbackId").value(TICKET_ID.value()))
                .andExpect(jsonPath("$.reportId").value(REPORT_ID.value()))
                .andExpect(jsonPath("$.state").value("OPEN"));

        verify(operations).submitFeedback(eq(STUDENT), eq("ABUSE"), any(),
                eq(IdempotencyKey.of("dm-report-" + REPORT_ID.value()).scopedTo(ACCOUNT.value(),
                        "feedback.dm-report." + REPORT_ID.value())));
        verify(evidence).link(TENANT, TICKET_ID, ACCOUNT, REPORT_ID, ACCOUNT, NOW);
    }

    @Test
    void refusesNonMessageReportsBeforeCreatingAnyTicket() throws Exception {
        when(reports.myReport(any(), eq(REPORT_ID))).thenReturn(Report.pending(REPORT_ID, PublicId.random(),
                ReactionTargetType.CONTENT, TENANT, ACCOUNT, Report.Reason.HARASSMENT, null, NOW, false));

        mvc.perform(post("/api/v2/reports/{reportId}/feedback", REPORT_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "report-follow-up-002"))
                .andExpect(status().isNotFound());

        verifyNoInteractions(operations, evidence);
    }

    @Test
    void requiresIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v2/reports/{reportId}/feedback", REPORT_ID.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(reports, operations, evidence);
    }

    @Test
    void repeatRequestReturnsTheExistingTicketWithoutCreatingOrRelinking() throws Exception {
        when(reports.myReport(any(), eq(REPORT_ID))).thenReturn(Report.pending(REPORT_ID, PublicId.random(),
                ReactionTargetType.DIRECT_MESSAGE, TENANT, ACCOUNT, Report.Reason.HARASSMENT, null, NOW, false));
        when(evidence.feedbackTicketOfReport(TENANT, ACCOUNT, REPORT_ID)).thenReturn(Optional.of(TICKET_ID));
        when(operations.feedbackOf(eq(STUDENT), eq(TICKET_ID))).thenReturn(Optional.of(
                FeedbackTicket.open(TICKET_ID, TENANT, ACCOUNT, "ABUSE", "客服跟进",
                        null, NOW)));

        mvc.perform(post("/api/v2/reports/{reportId}/feedback", REPORT_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "report-follow-up-003"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.feedbackId").value(TICKET_ID.value()));

        verify(operations).feedbackOf(STUDENT, TICKET_ID);
        org.mockito.Mockito.verify(operations, org.mockito.Mockito.never())
                .submitFeedback(any(), any(), any(), any());
        org.mockito.Mockito.verify(evidence, org.mockito.Mockito.never())
                .link(anyLong(), any(), any(), any(), any(), any());
    }
}
