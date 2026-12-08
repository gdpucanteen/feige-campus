package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.FeedbackTicket;
import com.feige.v2.platform.operation.OperationApplicationService;
import com.feige.v2.social.application.DirectMessageFeedbackEvidenceService;
import com.feige.v2.social.port.DirectMessageAdminReadPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

class V2AdminFeedbackDmEvidenceControllerTest {
    private static final PublicId TICKET_ID = PublicId.random();
    private static final PublicId SUBMITTER_ID = PublicId.random();
    private static final PublicId REPORT_ID = PublicId.random();
    private static final PublicId MESSAGE_ID = PublicId.random();

    private OperationApplicationService operations;
    private DirectMessageFeedbackEvidenceService evidence;
    private V2AdminEndpointHarness.RecordingAudit audit;
    private MockMvc mvc;
    private AtomicBoolean insideTransaction;
    private AtomicInteger transactionsStarted;

    @BeforeEach
    void setUp() {
        operations = mock(OperationApplicationService.class);
        evidence = mock(DirectMessageFeedbackEvidenceService.class);
        audit = new V2AdminEndpointHarness.RecordingAudit();
        insideTransaction = new AtomicBoolean();
        transactionsStarted = new AtomicInteger();
        UnitOfWork unitOfWork = new UnitOfWork() {
            @Override
            public <T> T inTransaction(Supplier<T> action) {
                transactionsStarted.incrementAndGet();
                insideTransaction.set(true);
                try {
                    T result = action.get();
                    org.assertj.core.api.Assertions.assertThat(audit.appended).hasSize(1);
                    return result;
                } finally {
                    insideTransaction.set(false);
                }
            }
        };
        when(operations.feedbackOf(any(), eq(TICKET_ID))).thenReturn(Optional.of(FeedbackTicket.open(TICKET_ID,
                V2AdminEndpointHarness.TENANT_A, SUBMITTER_ID, "ABUSE", "用户描述", null,
                Instant.parse("2026-12-01T00:00:00Z"))));
        when(operations.lockFeedbackForEvidenceLink(any(), eq(TICKET_ID)))
                .thenAnswer(invocation -> {
                    org.assertj.core.api.Assertions.assertThat(insideTransaction.get()).isTrue();
                    return Optional.of(FeedbackTicket.open(TICKET_ID,
                        V2AdminEndpointHarness.TENANT_A, SUBMITTER_ID, "ABUSE", "用户描述", null,
                        Instant.parse("2026-12-01T00:00:00Z")));
                });
        doAnswer(invocation -> {
            org.assertj.core.api.Assertions.assertThat(insideTransaction.get()).isTrue();
            return null;
        }).when(evidence).link(anyLong(), eq(TICKET_ID), eq(SUBMITTER_ID), eq(REPORT_ID), any(), any());
        mvc = V2AdminEndpointHarness.mvc(new V2AdminFeedbackDmEvidenceController(operations, evidence,
                V2AdminEndpointHarness.adminAudit(audit), TimeProvider.fixed(Instant.parse("2026-12-01T00:00:00Z")),
                unitOfWork),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    void linksOnlyThroughFeedbackTicketAndAuditsMessageRead() throws Exception {
        mvc.perform(post("/api/v2/admin/feedback/" + TICKET_ID.value() + "/dm-evidence")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content("{\"reportId\":\"" + REPORT_ID.value() + "\",\"reason\":\"客服复核骚扰举报\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feedbackId").value(TICKET_ID.value()))
                .andExpect(jsonPath("$.reportId").value(REPORT_ID.value()));
        verify(evidence).link(eq(V2AdminEndpointHarness.TENANT_A), eq(TICKET_ID), eq(SUBMITTER_ID), eq(REPORT_ID), any(),
                eq(Instant.parse("2026-12-01T00:00:00Z")));
        verify(operations).lockFeedbackForEvidenceLink(any(), eq(TICKET_ID));
        org.assertj.core.api.Assertions.assertThat(transactionsStarted.get()).isEqualTo(1);

        var message = new DirectMessageAdminReadPort.Message(MESSAGE_ID, SUBMITTER_ID, "消息内容",
                Instant.parse("2026-11-30T00:00:00Z"), null, "AVAILABLE", false, null);
        when(evidence.messageOf(V2AdminEndpointHarness.TENANT_A, TICKET_ID)).thenReturn(message);
        mvc.perform(get("/api/v2/admin/feedback/" + TICKET_ID.value() + "/dm-evidence")
                        .param("reason", "客服核实该案关联消息")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feedbackId").value(TICKET_ID.value()))
                .andExpect(jsonPath("$.sourceMessageId").value(MESSAGE_ID.value()))
                .andExpect(jsonPath("$.body").value("消息内容"));
        verify(evidence).messageOf(V2AdminEndpointHarness.TENANT_A, TICKET_ID);
        org.assertj.core.api.Assertions.assertThat(audit.appended)
                .extracting(com.feige.v2.platform.port.OperationAuditGateway.OperationAuditEntry::action)
                .contains("DM_EVIDENCE_LINK", "DM_CHAT_VIEW");
    }

    @Test
    void refusesMissingReasonBeforeReadingMessageBody() throws Exception {
        mvc.perform(get("/api/v2/admin/feedback/" + TICKET_ID.value() + "/dm-evidence")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
        org.mockito.Mockito.verifyNoInteractions(evidence);
    }
}
