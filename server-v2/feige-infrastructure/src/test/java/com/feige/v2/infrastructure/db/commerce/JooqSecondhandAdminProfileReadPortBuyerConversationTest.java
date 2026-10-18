package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.SecondhandAdminProfileReadPort;
import com.feige.v2.commerce.port.SecondhandCreditRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.SecondhandTransactionRatingRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.port.ConversationListingLinkPort;
import com.feige.v2.social.port.DirectMessageAdminReadPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JooqSecondhandAdminProfileReadPortBuyerConversationTest {

    private static final long TENANT = 71L;
    private static final Instant NOW = Instant.parse("2026-10-01T08:00:00Z");

    @Test
    @DisplayName("360 档案为买家时也聚合订单商品关联的 IM，会话不重复")
    void includesConversationsForListingsBoughtByUser() {
        PublicId userId = PublicId.random();
        PublicId listingId = PublicId.random();
        PublicId orderId = PublicId.random();
        PublicId conversationId = PublicId.random();
        var listings = mock(SecondhandListingRepository.class);
        var orders = mock(SecondhandOrderRepository.class);
        var errands = mock(ErrandOrderRepository.class);
        var links = mock(ConversationListingLinkPort.class);
        var messages = mock(DirectMessageAdminReadPort.class);
        var credits = mock(SecondhandCreditRepository.class);
        var ratings = mock(SecondhandTransactionRatingRepository.class);

        SecondhandOrder order = mock(SecondhandOrder.class);
        when(order.orderId()).thenReturn(orderId);
        when(order.orderNo()).thenReturn("SO-1");
        when(order.listingId()).thenReturn(listingId);
        when(order.orderState()).thenReturn(TradeOrderState.COMPLETED);
        when(order.paidAmount()).thenReturn(Money.ofMinor(1000, Money.CNY));
        when(order.createdAt()).thenReturn(NOW);

        when(listings.findPageBySeller(eq(TENANT), eq(userId), isNull(), eq(100)))
                .thenReturn(CursorPage.empty());
        when(orders.findPageByParty(eq(SecondhandOrderRepository.PartyRole.BUYER), eq(TENANT), eq(userId),
                isNull(), eq(100))).thenReturn(CursorPage.of(List.of(order), null));
        when(orders.findPageByParty(eq(SecondhandOrderRepository.PartyRole.SELLER), eq(TENANT), eq(userId),
                isNull(), eq(100))).thenReturn(CursorPage.empty());
        when(errands.findPageByParty(any(), eq(TENANT), eq(userId), isNull(), eq(100)))
                .thenReturn(CursorPage.empty());
        when(links.conversationIdsForListing(TENANT, listingId)).thenReturn(List.of(conversationId, conversationId));
        when(messages.pageOf(TENANT, conversationId, 200)).thenReturn(List.of(
                new DirectMessageAdminReadPort.Message(PublicId.random(), PublicId.random(), "hello", NOW, null,
                        "AVAILABLE", false, null)));
        when(credits.findEvents(TENANT, userId)).thenReturn(List.of());
        when(ratings.findForUser(TENANT, userId)).thenReturn(List.of());

        var port = new JooqSecondhandAdminProfileReadPort(listings, orders, errands, links, messages, credits, ratings);

        SecondhandAdminProfileReadPort.Snapshot snapshot = port.read(TENANT, userId);

        assertThat(snapshot.conversations()).hasSize(1);
        assertThat(snapshot.conversations().getFirst().listingId()).isEqualTo(listingId);
        assertThat(snapshot.conversations().getFirst().messages()).hasSize(1);
        verify(links).conversationIdsForListing(TENANT, listingId);
    }
}
