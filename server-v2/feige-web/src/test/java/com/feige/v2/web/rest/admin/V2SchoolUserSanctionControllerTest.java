package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.identity.application.SchoolUserSanctionWorkflow;
import com.feige.v2.identity.application.SchoolUserSanctionWorkflow.CreateCommand;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.rest.identity.V2SchoolUserSanctionController;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

class V2SchoolUserSanctionControllerTest {
    private static final PublicId SUBJECT = PublicId.random();
    private final SchoolUserSanctionWorkflow workflow = mock(SchoolUserSanctionWorkflow.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = V2AdminEndpointHarness.mvc(new V2SchoolUserSanctionController(workflow),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    void previewResolvesTrustedAdministratorAndMapsTheSelectedActionAndMfaCode() throws Exception {
        Instant startsAt = Instant.parse("2026-11-30T10:00:00Z");
        when(workflow.preview(any(), any())).thenReturn(new SchoolUserSanctionWorkflow.Preview(
                SUBJECT, startsAt, null, List.of(new SchoolUserSanctionWorkflow.ActionPreview(
                        "forum.post.normal", "普通帖", 1)), "/api/v2/me/sanctions", List.of()));

        mvc.perform(post("/api/v2/admin/users/{subjectId}/sanctions/preview", SUBJECT.value())
                        .header("Authorization", "Bearer admin-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceType":"ADMIN_USER_DIRECTORY","sourceId":"%s","sourceRole":"SUBJECT",
                                 "actions":["forum.post.normal"],"startsAt":"2026-11-30T10:00:00Z",
                                 "publicReason":"违反校规","internalEvidence":"案件材料","caseReference":"CASE-11D",
                                 "otpCode":"123456"}
                                """.formatted(SUBJECT.value())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subjectId").value(SUBJECT.value()))
                .andExpect(jsonPath("$.actions[0].overlappingSanctions").value(1));

        verify(workflow).preview(any(), argThat(command -> command.subjectId().equals(SUBJECT)
                && command.actions().equals(java.util.Set.of(BusinessAction.FORUM_POST_NORMAL))
                && command.otpCode().equals("123456") && command.sourceId().equals(SUBJECT.value())));
    }

    @Test
    void adminWriteRouteRequiresAuthenticationAndRejectsUnknownActions() throws Exception {
        String body = """
                {"sourceType":"ADMIN_USER_DIRECTORY","sourceId":"%s","sourceRole":"SUBJECT",
                 "actions":["forum.post.normal"],"startsAt":"2026-11-30T10:00:00Z",
                 "publicReason":"违反校规","internalEvidence":"案件材料","caseReference":"CASE-11D"}
                """.formatted(SUBJECT.value());

        mvc.perform(post("/api/v2/admin/users/{subjectId}/sanctions", SUBJECT.value())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());

        mvc.perform(post("/api/v2/admin/users/{subjectId}/sanctions/preview", SUBJECT.value())
                        .header("Authorization", "Bearer admin-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.replace("forum.post.normal", "made.up.action")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void historyIncludesTheServerBusinessActionDirectoryForSanctionOnlyAdministrators() throws Exception {
        when(workflow.history(any(), any(), any(), any(), any(), any(), anyInt()))
                .thenReturn(new com.feige.v2.kernel.pagination.CursorPage<>(List.of(), null, false));

        mvc.perform(get("/api/v2/admin/users/{subjectId}/sanctions", SUBJECT.value())
                        .header("Authorization", "Bearer admin-token")
                        .param("sourceType", "ADMIN_USER_DIRECTORY")
                        .param("sourceId", SUBJECT.value())
                        .param("sourceRole", "SUBJECT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.actions[?(@.key == 'forum.post.normal')].label")
                        .value(org.hamcrest.Matchers.contains("普通帖")))
                .andExpect(jsonPath("$.actions[?(@.key == 'forum.post.normal')].requirements").exists());
    }

    @Test
    void appealQueueAlwaysRequestsOpenRowsAndEmitsHumanReadableActionLabels() throws Exception {
        var appeal = appeal("OPEN");
        when(workflow.appeals(any(), any(), anyInt()))
                .thenReturn(new com.feige.v2.kernel.pagination.CursorPage<>(List.of(appeal), null, false));

        mvc.perform(get("/api/v2/admin/sanction-appeals")
                        .header("Authorization", "Bearer admin-token")
                        .param("status", "REJECTED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].status").value("OPEN"))
                .andExpect(jsonPath("$.items[0].actionLabels[0].actionKey").value("forum.post.normal"))
                .andExpect(jsonPath("$.items[0].actionLabels[0].label").value("普通帖"));

        verify(workflow).appeals(any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.eq(20));
    }

    @Test
    void appealDecisionMapsBothVersionsMfaAndResultToTheHttpReceipt() throws Exception {
        var decided = appeal("REJECTED");
        when(workflow.decideAppeal(any(), any(), any())).thenReturn(decided);

        mvc.perform(post("/api/v2/admin/sanction-appeals/{appealId}/decision", decided.appealId().value())
                        .header("Authorization", "Bearer admin-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedAppealVersion":1,"expectedSanctionVersion":3,"uphold":false,
                                 "reviewReason":"证据支持原处分","otpCode":"123456"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.actionLabels[0].label").value("普通帖"));

        verify(workflow).decideAppeal(any(), any(), argThat(command -> !command.uphold()
                && command.expectedAppealVersion() == 1 && command.expectedSanctionVersion() == 3
                && command.reviewReason().equals("证据支持原处分") && command.otpCode().equals("123456")));
    }

    private static com.feige.v2.identity.port.SchoolUserSanctionRepository.SanctionAppeal appeal(String status) {
        Instant submittedAt = Instant.parse("2026-11-30T10:00:00Z");
        return new com.feige.v2.identity.port.SchoolUserSanctionRepository.SanctionAppeal(
                PublicId.random(), PublicId.random(), SUBJECT, "本人申诉案情", status, submittedAt,
                "OPEN".equals(status) ? null : PublicId.random(), "OPEN".equals(status) ? null : submittedAt,
                "OPEN".equals(status) ? null : "证据支持原处分", 1, 3,
                java.util.Set.of(BusinessAction.FORUM_POST_NORMAL),
                List.of(new com.feige.v2.identity.port.SchoolUserSanctionRepository.ActionLabel(
                        BusinessAction.FORUM_POST_NORMAL.key, BusinessAction.FORUM_POST_NORMAL.label)),
                submittedAt, null, null, "公开处分理由");
    }
}
