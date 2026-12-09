package com.feige.v2.web.rest.commerce;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.commerce.application.SecondhandOfferApplicationService;
import com.feige.v2.commerce.domain.trade.SecondhandOffer;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.web.rest.trade.V2SecondhandOfferController;

@DisplayName("二手议价交付面")
class V2SecondhandOfferControllerTest {

    private static final PublicId OFFER = PublicId.random();
    private static final PublicId LISTING = V2CommerceEndpointHarness.LISTING;
    private static final Instant T0 = Instant.parse("2026-10-31T02:00:00Z");

    private SecondhandOfferApplicationService offers;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        offers = mock(SecondhandOfferApplicationService.class);
        mvc = V2CommerceEndpointHarness.mvc(new V2SecondhandOfferController(offers),
                V2CommerceEndpointHarness.tenants());
    }

    private static SecondhandOffer offer(SecondhandOffer.State state) {
        return new SecondhandOffer(OFFER, V2CommerceEndpointHarness.TENANT_A, LISTING,
                V2CommerceEndpointHarness.STUDENT, V2CommerceEndpointHarness.COUNTERPARTY,
                Money.ofCnyMinor(9_900), "便宜点", state, T0, T0, T0.plusSeconds(3600), null, null, 1L, false, 7L);
    }

    private static SecondhandOfferApplicationService.OfferView view(SecondhandOffer.State state) {
        return new SecondhandOfferApplicationService.OfferView(offer(state), "九成新的机械键盘",
                V2CommerceEndpointHarness.PRICE);
    }

    @Test
    @DisplayName("POST /listings/{id}/offers：201；金额/留言下传，缺幂等头 400")
    void createsOffer() throws Exception {
        when(offers.makeOffer(any(), eq(LISTING), eq(9_900L), eq("CNY"), eq("便宜点"), eq(7L), any()))
                .thenReturn(view(SecondhandOffer.State.PENDING));

        mvc.perform(post("/api/v2/secondhand/listings/" + LISTING.value() + "/offers")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amountMinor\":9900}"))
                .andExpect(status().is(426))
                .andExpect(jsonPath("$.code").value("CLIENT_UPGRADE_REQUIRED"));

        mvc.perform(post("/api/v2/secondhand/listings/" + LISTING.value() + "/offers")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amountMinor\":9900,\"listingVersion\":7,\"currency\":\"CNY\",\"message\":\"便宜点\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(OFFER.value()))
                .andExpect(jsonPath("$.state").value("PENDING"))
                .andExpect(jsonPath("$.listingVersion").value(7))
                .andExpect(jsonPath("$.amountMinor").value(9_900))
                .andExpect(jsonPath("$.listingTitle").value("九成新的机械键盘"));

        mvc.perform(post("/api/v2/secondhand/listings/" + LISTING.value() + "/offers")
                        .header("Authorization", "Bearer student-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amountMinor\":9900,\"listingVersion\":7}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("GET /offers/mine 与 /offers/received：state/cursor/limit 透传，分页信封")
    void listsOffers() throws Exception {
        when(offers.mine(any(), eq(SecondhandOffer.State.PENDING), any(), eq(20)))
                .thenReturn(new SecondhandOfferApplicationService.OfferPage(
                        List.of(view(SecondhandOffer.State.PENDING)), null, false));
        when(offers.received(any(), eq(null), any(), eq(20)))
                .thenReturn(new SecondhandOfferApplicationService.OfferPage(
                        List.of(view(SecondhandOffer.State.ACCEPTED)), "next", true));

        mvc.perform(get("/api/v2/secondhand/offers/mine?state=PENDING")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].state").value("PENDING"))
                .andExpect(jsonPath("$.hasMore").value(false));

        mvc.perform(get("/api/v2/secondhand/offers/received")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].state").value("ACCEPTED"))
                .andExpect(jsonPath("$.nextCursor").value("next"));
    }

    @Test
    void rejectsMalformedListingIdInMyOffers() throws Exception {
        when(offers.mine(any(), any(), any(), eq(20)))
                .thenReturn(new SecondhandOfferApplicationService.OfferPage(List.of(), null, false));

        mvc.perform(get("/api/v2/secondhand/offers/mine").param("listingId", "bad-id")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void returnsOnlyTheCurrentBuyersListingOffer() throws Exception {
        when(offers.mineForListing(any(), eq(LISTING), eq(SecondhandOffer.State.ACCEPTED), eq(null), eq(1)))
                .thenReturn(new SecondhandOfferApplicationService.OfferPage(
                        List.of(view(SecondhandOffer.State.ACCEPTED)), null, false));

        mvc.perform(get("/api/v2/secondhand/offers/mine").param("listingId", LISTING.value())
                        .param("limit", "1").param("state", "ACCEPTED")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(OFFER.value()))
                .andExpect(jsonPath("$.hasMore").value(false));
    }

    @Test
    @DisplayName("accept/reject/cancel：走对应用例并回执；缺幂等头 400")
    void decisionsRouteToService() throws Exception {
        when(offers.accept(any(), eq(OFFER), any())).thenReturn(view(SecondhandOffer.State.ACCEPTED));
        when(offers.reject(any(), eq(OFFER), any())).thenReturn(view(SecondhandOffer.State.REJECTED));
        when(offers.cancel(any(), eq(OFFER), any())).thenReturn(view(SecondhandOffer.State.CANCELLED));

        for (String action : List.of("accept", "reject", "cancel")) {
            mvc.perform(post("/api/v2/secondhand/offers/" + OFFER.value() + "/" + action)
                            .header("Authorization", "Bearer student-token")
                            .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                    .andExpect(status().isOk());
        }
        verify(offers).accept(any(), eq(OFFER), any());
        verify(offers).reject(any(), eq(OFFER), any());
        verify(offers).cancel(any(), eq(OFFER), any());
    }
}
