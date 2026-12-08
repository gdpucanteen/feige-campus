package com.feige.v2.web.rest.social;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.identity.application.PublicProfileApplicationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

class V2MyPublicProfileControllerTest {
    private final PublicProfileApplicationService profiles = mock(PublicProfileApplicationService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = V2SocialEndpointHarness.mvc(new V2MyPublicProfileController(profiles));
    }

    @Test
    void readsOnlyTheAuthenticatedUsersPublicNameAndVersion() throws Exception {
        when(profiles.current(any())).thenReturn(new PublicProfileApplicationService.PublicProfile(
                V2SocialEndpointHarness.STUDENT, "本人昵称", 4));

        mvc.perform(get("/api/v2/users/me/public-profile").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(V2SocialEndpointHarness.STUDENT.value()))
                .andExpect(jsonPath("$.displayName").value("本人昵称"))
                .andExpect(jsonPath("$.version").value(4))
                .andExpect(jsonPath("$.tenantId").doesNotExist())
                .andExpect(jsonPath("$.studentNumber").doesNotExist());
    }

    @Test
    void updatesOnlyDisplayNameAndRequiresIdempotencyKey() throws Exception {
        when(profiles.update(any(), any())).thenReturn(new PublicProfileApplicationService.PublicProfile(
                V2SocialEndpointHarness.STUDENT, "更新昵称", 5));

        mvc.perform(put("/api/v2/users/me/public-profile")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "profile-00001")
                        .contentType("application/json")
                        .content("""
                                {"displayName":"更新昵称","expectedVersion":4}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("更新昵称"))
                .andExpect(jsonPath("$.version").value(5));

        verify(profiles).update(any(), org.mockito.ArgumentMatchers.argThat(command ->
                command.displayName().equals("更新昵称") && command.expectedVersion() == 4
                        && command.idempotencyKey().equals(IdempotencyKey.of("profile-00001"))));
    }

    @Test
    void rejectsUnsignedAndUnknownIdentityFields() throws Exception {
        mvc.perform(put("/api/v2/users/me/public-profile")
                        .contentType("application/json")
                        .content("{\"displayName\":\"改名\",\"expectedVersion\":1}"))
                .andExpect(status().isUnauthorized());

        mvc.perform(put("/api/v2/users/me/public-profile")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "profile-00002")
                        .contentType("application/json")
                        .content("{\"displayName\":\"改名\",\"expectedVersion\":1,\"tenantId\":999}"))
                .andExpect(status().isBadRequest());
    }
}
