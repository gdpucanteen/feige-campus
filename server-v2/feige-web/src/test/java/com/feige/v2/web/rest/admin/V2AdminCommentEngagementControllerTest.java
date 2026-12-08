package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.social.application.CommentPinApplicationService;
import com.feige.v2.social.application.ReactionDisplayAdjustmentApplicationService;
import com.feige.v2.social.domain.CommentPin;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.web.application.admin.AdminEngagementCommandExecutor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

class V2AdminCommentEngagementControllerTest {
    private static final PublicId CONTENT = PublicId.random();
    private static final PublicId COMMENT = PublicId.random();

    private ReactionDisplayAdjustmentApplicationService adjustments;
    private CommentPinApplicationService pins;
    private com.feige.v2.identity.application.StudentVerificationApplicationService profiles;
    private V2AdminEndpointHarness.RecordingAudit audit;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        adjustments = mock(ReactionDisplayAdjustmentApplicationService.class);
        pins = mock(CommentPinApplicationService.class);
        profiles = mock(com.feige.v2.identity.application.StudentVerificationApplicationService.class);
        audit = new V2AdminEndpointHarness.RecordingAudit();
        when(profiles.snapshotFor(any(), anyLong())).thenReturn(V2AdminEndpointHarness.snapshot());
        mvc = V2AdminEndpointHarness.mvc(new V2AdminCommentEngagementController(adjustments, pins, profiles,
                V2AdminEndpointHarness.adminAudit(audit),
                new AdminEngagementCommandExecutor(UnitOfWork.passthrough(), new Commands())),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    void adjustmentReturnsSeparateActualAndDisplayCountsAndAuditsTheReason() throws Exception {
        when(adjustments.get(V2AdminEndpointHarness.TENANT_A, ReactionTargetType.CONTENT, CONTENT))
                .thenReturn(new ReactionDisplayAdjustmentApplicationService.AdjustmentView(5, 2, 7, 3));
        when(adjustments.adjust(any(), eq(ReactionTargetType.CONTENT), eq(CONTENT), eq(-1L), eq(3L)))
                .thenReturn(new ReactionDisplayAdjustmentApplicationService.AdjustmentView(5, -1, 4, 4));

        mvc.perform(put("/api/v2/admin/contents/{id}/reaction-adjustment", CONTENT.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "adjust-test-key")
                        .contentType("application/json")
                        .content("{\"adjustment\":-1,\"expectedRevision\":3,\"reason\":\"历史数据复核\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.actualReactionCount").value(5))
                .andExpect(jsonPath("$.adjustment").value(-1))
                .andExpect(jsonPath("$.reactionCount").value(4))
                .andExpect(jsonPath("$.revision").value(4))
                .andExpect(jsonPath("$.auditLogId").isString());

        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.getFirst().action()).isEqualTo("REACTION_DISPLAY_ADJUST");
        assertThat(audit.appended.getFirst().reason()).isEqualTo("历史数据复核");
    }

    @Test
    void adminPinReplaysDoNotCreateDuplicateOperationAuditRows() throws Exception {
        var activePin = new CommentPin(V2AdminEndpointHarness.TENANT_A, CONTENT, COMMENT,
                CommentPin.Source.ADMIN, V2AdminEndpointHarness.ADMIN, 1, Instant.EPOCH);
        when(pins.pinByAdmin(any(), eq(CONTENT), eq(COMMENT))).thenReturn(
                new CommentPinApplicationService.PinCommandResult(Optional.of(activePin), false),
                new CommentPinApplicationService.PinCommandResult(Optional.of(activePin), true));

        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/v2/admin/comments/{id}/pin", COMMENT.value())
                            .header("Authorization", "Bearer admin-token")
                            .header("Idempotency-Key", "same-admin-pin-key")
                            .contentType("application/json")
                            .content("{\"contentId\":\"" + CONTENT.value()
                                    + "\",\"reason\":\"置顶官方说明\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.pinned").value(true));
        }

        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.getFirst().action()).isEqualTo("COMMENT_PIN");
        verify(pins).pinByAdmin(any(), eq(CONTENT), eq(COMMENT));
    }

    @Test
    void adjustmentReplayReturnsFirstReceiptWithoutRepeatingMutationOrAudit() throws Exception {
        when(adjustments.get(anyLong(), any(), any()))
                .thenReturn(new ReactionDisplayAdjustmentApplicationService.AdjustmentView(5, 0, 5, 0));
        when(adjustments.adjust(any(), any(), any(), eq(3L), eq(0L)))
                .thenReturn(new ReactionDisplayAdjustmentApplicationService.AdjustmentView(5, 3, 8, 1));
        String first = null;
        for (int i = 0; i < 2; i++) {
            var response = mvc.perform(put("/api/v2/admin/contents/{id}/reaction-adjustment", CONTENT.value())
                            .header("Authorization", "Bearer admin-token").header("Idempotency-Key", "same-adjustment-key")
                            .contentType("application/json")
                            .content("{\"adjustment\":3,\"expectedRevision\":0,\"reason\":\"核对历史数据\"}"))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            if (first == null) first = response;
            else assertThat(response).isEqualTo(first);
        }
        assertThat(audit.appended).hasSize(1);
        verify(adjustments).adjust(any(), any(), any(), eq(3L), eq(0L));
        mvc.perform(put("/api/v2/admin/contents/{id}/reaction-adjustment", CONTENT.value())
                        .header("Authorization", "Bearer admin-token").header("Idempotency-Key", "same-adjustment-key")
                        .contentType("application/json")
                        .content("{\"adjustment\":4,\"expectedRevision\":0,\"reason\":\"核对历史数据\"}"))
                .andExpect(status().isConflict());
        assertThat(audit.appended).hasSize(1);
    }

    static final class Commands implements com.feige.v2.social.port.IdempotentCommandRepository {
        private final java.util.Map<String, String> hashes = new java.util.HashMap<>();
        private final java.util.Map<String, String> results = new java.util.HashMap<>();
        public State start(String key, PublicId actorId, String action) {
            String old = hashes.putIfAbsent(key, actorId.value() + action);
            if (old == null) return State.PROCEED;
            if (!old.equals(actorId.value() + action)) throw com.feige.v2.kernel.error.ErrorCode.IDEMPOTENT_KEY_REUSED.of("同键换体");
            return results.containsKey(key) ? State.REPLAY : State.IN_FLIGHT;
        }
        public Optional<String> existingResult(String key) { return Optional.ofNullable(results.get(key)); }
        public void complete(String key, String result) { results.put(key, result); }
        public void abandon(String key) { if (!results.containsKey(key)) hashes.remove(key); }
    }
}
