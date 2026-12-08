package com.feige.v2.web.rest.trade;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.application.SecondhandListingAppealApplicationService;
import com.feige.v2.commerce.port.SecondhandListingAppealRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

class V2SecondhandListingAppealControllerTest {

    private static final String BASE = "/api/v2/secondhand/listings/";

    private final SecondhandListingAppealApplicationService appeals =
            mock(SecondhandListingAppealApplicationService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = V2TradeEndpointHarness.mvc(new V2SecondhandListingAppealController(appeals));
    }

    @Test
    void sellerReadsOwnAppealWithMediaIdsFromAuthenticatedSchool() throws Exception {
        PublicId listingId = V2TradeEndpointHarness.LISTING;
        PublicId mediaId = V2TradeEndpointHarness.MEDIA;
        var appeal = appeal(listingId, List.of(mediaId));
        when(appeals.mine(any(), eq(listingId))).thenReturn(Optional.of(appeal));

        mvc.perform(get(path(listingId)).header("Authorization", "Bearer seller-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(appeal.appealId().value()))
                .andExpect(jsonPath("$.listingId").value(listingId.value()))
                .andExpect(jsonPath("$.mediaIds[0]").value(mediaId.value()))
                .andExpect(jsonPath("$.outcome").doesNotExist());

        verify(appeals).mine(eq(V2TradeEndpointHarness.seller(V2TradeEndpointHarness.TENANT)), eq(listingId));
    }

    @Test
    void sellerCannotReadAppealForAnotherOwnersListing() throws Exception {
        PublicId listingId = V2TradeEndpointHarness.LISTING;
        doThrow(ErrorCode.ACCESS_DENIED.of("只有商品卖家本人可以读取申诉"))
                .when(appeals).mine(any(), eq(listingId));

        mvc.perform(get(path(listingId)).header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void submitUsesAuthenticatedSchoolAndPassesIdempotencyKeyAndAttachments() throws Exception {
        PublicId listingId = V2TradeEndpointHarness.LISTING;
        PublicId mediaId = V2TradeEndpointHarness.MEDIA;
        String key = "appeal-submit-http-001";
        var appeal = appeal(listingId, List.of(mediaId));
        when(appeals.submitForLatestDecision(any(), eq(listingId), eq("商品情况与图片一致，请重新复核。"),
                eq(List.of(mediaId)), any(IdempotencyKey.class))).thenReturn(appeal);

        mvc.perform(post(path(listingId))
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", key)
                        .contentType("application/json")
                        .content("""
                                {"submissionText":"商品情况与图片一致，请重新复核。","mediaIds":["%s"]}
                                """.formatted(mediaId.value())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(appeal.appealId().value()))
                .andExpect(jsonPath("$.mediaIds[0]").value(mediaId.value()));

        ArgumentCaptor<ActiveTenant> seller = ArgumentCaptor.forClass(ActiveTenant.class);
        ArgumentCaptor<IdempotencyKey> idempotencyKey = ArgumentCaptor.forClass(IdempotencyKey.class);
        verify(appeals).submitForLatestDecision(seller.capture(), eq(listingId),
                eq("商品情况与图片一致，请重新复核。"), eq(List.of(mediaId)), idempotencyKey.capture());
        org.assertj.core.api.Assertions.assertThat(seller.getValue().tenantId())
                .isEqualTo(V2TradeEndpointHarness.TENANT);
        org.assertj.core.api.Assertions.assertThat(seller.getValue().actorId())
                .isEqualTo(V2TradeEndpointHarness.SELLER);
        org.assertj.core.api.Assertions.assertThat(idempotencyKey.getValue()).isEqualTo(IdempotencyKey.of(key));
    }

    @Test
    void otherSchoolCannotSubmitAndTenantComesOnlyFromAuthentication() throws Exception {
        PublicId listingId = V2TradeEndpointHarness.LISTING;
        doThrow(ErrorCode.RESOURCE_NOT_FOUND.of("商品不存在"))
                .when(appeals).submitForLatestDecision(any(), eq(listingId), any(), any(), any());

        mvc.perform(post(path(listingId))
                        .header("Authorization", "Bearer other-school-token")
                        .header("Idempotency-Key", "appeal-submit-http-002")
                        .contentType("application/json")
                        .content("""
                                {"submissionText":"商品情况与图片一致，请重新复核。","mediaIds":[],"tenantId":101}
                                """))
                .andExpect(status().isBadRequest());
        verify(appeals, never()).submitForLatestDecision(any(), any(), any(), any(), any());

        mvc.perform(post(path(listingId))
                        .header("Authorization", "Bearer other-school-token")
                        .header("Idempotency-Key", "appeal-submit-http-003")
                        .contentType("application/json")
                        .content("""
                                {"submissionText":"商品情况与图片一致，请重新复核。","mediaIds":[]}
                                """))
                .andExpect(status().isNotFound());
        ArgumentCaptor<ActiveTenant> seller = ArgumentCaptor.forClass(ActiveTenant.class);
        verify(appeals).submitForLatestDecision(seller.capture(), eq(listingId), any(), eq(List.of()), any());
        org.assertj.core.api.Assertions.assertThat(seller.getValue().tenantId()).isEqualTo(202L);
    }

    @Test
    void submitRequiresIdempotencyKeyAndRejectsInvalidBodyAndMediaIdsBeforeServiceCall() throws Exception {
        PublicId listingId = V2TradeEndpointHarness.LISTING;
        String body = """
                {"submissionText":"商品情况与图片一致，请重新复核。","mediaIds":[]}
                """;

        mvc.perform(post(path(listingId)).header("Authorization", "Bearer seller-token")
                        .contentType("application/json").content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post(path(listingId)).header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", "appeal-submit-http-004")
                        .contentType("application/json")
                        .content("{\"submissionText\":\"短\",\"mediaIds\":[]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(path(listingId)).header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", "appeal-submit-http-005")
                        .contentType("application/json")
                        .content("""
                                {"submissionText":"商品情况与图片一致，请重新复核。","mediaIds":["invalid"]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/secondhand/listings/not-a-uuid/appeal")
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", "appeal-submit-http-006")
                        .contentType("application/json").content(body))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(appeals);
    }

    @Test
    void inaccessibleMediaIsRejectedByApplicationServiceAtHttpBoundary() throws Exception {
        PublicId listingId = V2TradeEndpointHarness.LISTING;
        PublicId foreignMediaId = PublicId.random();
        doThrow(ErrorCode.ACCESS_DENIED.of("申诉图片不属于当前卖家或不可用"))
                .when(appeals).submitForLatestDecision(any(), eq(listingId), any(), eq(List.of(foreignMediaId)), any());

        mvc.perform(post(path(listingId))
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", "appeal-submit-http-007")
                        .contentType("application/json")
                        .content("""
                                {"submissionText":"商品情况与图片一致，请重新复核。","mediaIds":["%s"]}
                                """.formatted(foreignMediaId.value())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    private static String path(PublicId listingId) {
        return BASE + listingId.value() + "/appeal";
    }

    private static SecondhandListingAppealRepository.Appeal appeal(PublicId listingId, List<PublicId> mediaIds) {
        return new SecondhandListingAppealRepository.Appeal(PublicId.random(), V2TradeEndpointHarness.TENANT,
                listingId, PublicId.random(), V2TradeEndpointHarness.SELLER,
                "商品情况与图片一致，请重新复核。", V2TradeEndpointHarness.T0, mediaIds,
                null, null, null, null);
    }
}
