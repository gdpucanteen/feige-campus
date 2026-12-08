package com.feige.v2.web.rest.social;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Optional;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.CommentPinApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.CommentPin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

class V2CommentPinControllerTest {
    private static final PublicId CONTENT = PublicId.random();
    private static final PublicId COMMENT = PublicId.random();
    private final CommentPinApplicationService pins = mock(CommentPinApplicationService.class);
    private final StudentVerificationApplicationService profiles = V2SocialEndpointHarness.profiles();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = V2SocialEndpointHarness.mvc(new V2CommentPinController(pins, profiles));
    }

    @Test
    void authorPinUsesAuthenticatedTenantAndReturnsPinSource() throws Exception {
        var pin = new CommentPin(V2SocialEndpointHarness.TENANT_A, CONTENT, COMMENT,
                CommentPin.Source.AUTHOR, V2SocialEndpointHarness.STUDENT, 3, V2SocialEndpointHarness.T0);
        when(pins.pinByAuthor(any(), eq(CONTENT), eq(COMMENT)))
                .thenReturn(new CommentPinApplicationService.PinCommandResult(Optional.of(pin), false));

        mvc.perform(post("/api/v2/contents/{contentId}/comments/{commentId}/pin", CONTENT.value(), COMMENT.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "author-pin-20260301"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contentId").value(CONTENT.value()))
                .andExpect(jsonPath("$.commentId").value(COMMENT.value()))
                .andExpect(jsonPath("$.source").value("AUTHOR"))
                .andExpect(jsonPath("$.revision").value(3))
                .andExpect(jsonPath("$.tenantId").doesNotExist());

        verify(pins).pinByAuthor(argThat((SocialCommandContext context) ->
                        context.actorId().equals(V2SocialEndpointHarness.STUDENT)
                                && context.tenantId() == V2SocialEndpointHarness.TENANT_A
                                && context.idempotencyKey().equals(IdempotencyKey.of("author-pin-20260301"))),
                eq(CONTENT), eq(COMMENT));
        verify(profiles).snapshotFor(V2SocialEndpointHarness.STUDENT, V2SocialEndpointHarness.TENANT_A);
    }

    @Test
    void authorUnpinReturnsEmptyStateAndRequiresIdempotencyKey() throws Exception {
        when(pins.unpinByAuthor(any(), eq(CONTENT), eq(COMMENT)))
                .thenReturn(new CommentPinApplicationService.PinCommandResult(Optional.empty(), false));

        mvc.perform(post("/api/v2/contents/{contentId}/comments/{commentId}/unpin", CONTENT.value(), COMMENT.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "author-unpin-20260301"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("NONE"))
                .andExpect(jsonPath("$.revision").value(0));

        mvc.perform(post("/api/v2/contents/{contentId}/comments/{commentId}/pin", CONTENT.value(), COMMENT.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest());
    }
}
