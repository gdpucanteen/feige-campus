package com.feige.v2.web.rest.trade;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.BrowseHistoryApplicationService;
import com.feige.v2.commerce.application.SecondhandCatalogApplicationService;
import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.application.SellerFollowApplicationService;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.application.DirectMessageApplicationService;
import com.feige.v2.social.port.ConversationListingLinkPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class V2SecondhandSocialControllerTest {

    private final BrowseHistoryApplicationService history = mock(BrowseHistoryApplicationService.class);

    @Test
    void unverifiedBuyerDelegatesListingConversationAccessToPolicyService() throws Exception {
        var listings = mock(SecondhandListingApplicationService.class);
        var listing = mock(com.feige.v2.commerce.domain.trade.SecondhandListing.class);
        PublicId conversationId = PublicId.random();
        when(listing.sellerId()).thenReturn(V2TradeEndpointHarness.SELLER);
        when(listings.detail(any(), eq(V2TradeEndpointHarness.LISTING))).thenReturn(listing);
        var messages = mock(DirectMessageApplicationService.class);
        var profiles = mock(StudentVerificationApplicationService.class);
        when(profiles.snapshotFor(any(), anyLong())).thenReturn(new StudentVerificationApplicationService.VerificationSnapshot(
                V2TradeEndpointHarness.RIDER, V2TradeEndpointHarness.TENANT,
                com.feige.v2.contracts.access.VerificationStatus.UNVERIFIED, null,
                com.feige.v2.contracts.access.SchoolAccessPolicyMode.OFF, 1L, null));
        when(messages.openListingView(any(), eq(V2TradeEndpointHarness.SELLER), eq(V2TradeEndpointHarness.LISTING)))
                .thenReturn(new DirectMessageApplicationService.DmConversationView(
                        conversationId, V2TradeEndpointHarness.SELLER,
                        "同学", null, null, 0L, false, false, false, false, Instant.now(), null));
        var mvc = V2TradeEndpointHarness.mvc(new V2SecondhandSocialController(
                mock(SellerFollowApplicationService.class), history, listings, mock(SecondhandCatalogApplicationService.class),
                messages, mock(ConversationListingLinkPort.class), profiles));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                        "/api/v2/secondhand/listings/" + V2TradeEndpointHarness.LISTING.value() + "/inquire")
                        .header("Authorization", "Bearer rider-token").header("Idempotency-Key", "inquire-test-key"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.conversationId").value(conversationId.value()));
        verify(messages).openListingView(any(), eq(V2TradeEndpointHarness.SELLER), eq(V2TradeEndpointHarness.LISTING));
    }

    @Test
    @DisplayName("足迹第二页接受仓储签发的时间水位 + ID 复合游标")
    void browseHistoryAcceptsCompositeCursor() throws Exception {
        String listingId = PublicId.random().value();
        String cursor = "1763596800123456|" + PublicId.random().value();
        Instant lastAt = Instant.parse("2026-11-20T10:00:00.123456Z");
        when(history.myHistory(any(), eq(cursor), eq(20))).thenReturn(new CursorPage<>(
                List.of(new BrowseHistoryApplicationService.HistoryItem(listingId, lastAt, lastAt)), null, false));
        var mvc = V2TradeEndpointHarness.mvc(new V2SecondhandSocialController(
                mock(SellerFollowApplicationService.class), history, mock(SecondhandListingApplicationService.class),
                mock(SecondhandCatalogApplicationService.class), mock(DirectMessageApplicationService.class),
                mock(ConversationListingLinkPort.class), mock(StudentVerificationApplicationService.class)));

        mvc.perform(get("/api/v2/users/browse-history")
                        .param("cursor", cursor)
                        .header("Authorization", "Bearer seller-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].listingId").value(listingId))
                .andExpect(jsonPath("$.items[0].lastAt").value("2026-11-20T10:00:00.123456Z"));

        verify(history).myHistory(any(), eq(cursor), eq(20));
    }
}
