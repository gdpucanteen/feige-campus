package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.feige.v2.platform.operation.AgreementPublicationSchedule;
import com.feige.v2.platform.operation.AgreementPublicationScheduleService;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

class V2AdminAgreementScheduleControllerTest {
    private static final String DOC_KEY = "TRADING_RULES";
    private static final String SCHEDULE_ID = "01a3261d-e000-7000-8000-000000000001";
    private static final Instant EFFECTIVE_AT = Instant.parse("2026-12-10T08:00:00Z");
    private AgreementPublicationScheduleService schedules;
    private V2AdminEndpointHarness.RecordingAudit auditGateway;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        schedules = mock(AgreementPublicationScheduleService.class);
        auditGateway = new V2AdminEndpointHarness.RecordingAudit();
        mvc = V2AdminEndpointHarness.mvc(new V2AdminAgreementScheduleController(schedules,
                V2AdminEndpointHarness.adminAudit(auditGateway),
                com.feige.v2.kernel.tx.UnitOfWork.passthrough()),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    void platformAdminSchedulesAndAuditsTheReviewedRevision() throws Exception {
        when(schedules.schedule(eq(DOC_KEY), eq(7L), eq(EFFECTIVE_AT), any(), eq("学期更新")))
                .thenReturn(sample(AgreementPublicationSchedule.Status.SCHEDULED));

        mvc.perform(post("/api/v2/admin/agreements/{docKey}/schedule", DOC_KEY)
                        .header("Authorization", "Bearer platform-token")
                        .header("Idempotency-Key", "agreement-schedule-001")
                        .contentType("application/json")
                        .content("{\"editRevision\":7,\"effectiveAt\":\"2026-12-10T08:00:00Z\","
                                + "\"reason\":\"学期更新\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schedule.id").value(SCHEDULE_ID))
                .andExpect(jsonPath("$.schedule.status").value("SCHEDULED"));
        assertThat(auditGateway.appended).singleElement().satisfies(entry -> {
            assertThat(entry.action()).isEqualTo("AGREEMENT_SCHEDULE");
            assertThat(entry.afterSummary()).contains(DOC_KEY, SCHEDULE_ID, "7");
        });
    }

    @Test
    void schoolAdminCannotScheduleGlobalRules() throws Exception {
        mvc.perform(post("/api/v2/admin/agreements/{docKey}/schedule", DOC_KEY)
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "agreement-schedule-001")
                        .contentType("application/json")
                        .content("{\"editRevision\":7,\"effectiveAt\":\"2026-12-10T08:00:00Z\","
                                + "\"reason\":\"学期更新\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(schedules);
    }

    @Test
    void cancelAuditsAndLatestReadDoesNotInventASchedule() throws Exception {
        when(schedules.latest(DOC_KEY)).thenReturn(Optional.empty());
        mvc.perform(get("/api/v2/admin/agreements/{docKey}/schedule", DOC_KEY)
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schedule").doesNotExist());

        when(schedules.cancel(eq(DOC_KEY), eq(SCHEDULE_ID), any()))
                .thenReturn(sample(AgreementPublicationSchedule.Status.CANCELLED));
        mvc.perform(post("/api/v2/admin/agreements/{docKey}/schedule/{scheduleId}/cancel",
                        DOC_KEY, SCHEDULE_ID)
                        .header("Authorization", "Bearer platform-token")
                        .header("Idempotency-Key", "agreement-cancel-001")
                        .contentType("application/json")
                        .content("{\"reason\":\"撤销排期\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schedule.status").value("CANCELLED"));
        assertThat(auditGateway.appended).singleElement()
                .extracting(entry -> entry.action()).isEqualTo("AGREEMENT_SCHEDULE_CANCEL");
    }

    @Test
    void scheduleRequiresIdempotencyKeyBeforeAnyWrite() throws Exception {
        mvc.perform(post("/api/v2/admin/agreements/{docKey}/schedule", DOC_KEY)
                        .header("Authorization", "Bearer platform-token")
                        .contentType("application/json")
                        .content("{\"editRevision\":7,\"effectiveAt\":\"2026-12-10T08:00:00Z\","
                                + "\"reason\":\"学期更新\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(schedules);
    }

    private static AgreementPublicationSchedule sample(AgreementPublicationSchedule.Status status) {
        return new AgreementPublicationSchedule(SCHEDULE_ID, DOC_KEY, 7L, EFFECTIVE_AT, status,
                "admin-1", "学期更新", Instant.parse("2026-12-04T00:00:00Z"),
                status == AgreementPublicationSchedule.Status.SCHEDULED ? null : EFFECTIVE_AT,
                null, status == AgreementPublicationSchedule.Status.CANCELLED ? "admin-2" : null);
    }
}
