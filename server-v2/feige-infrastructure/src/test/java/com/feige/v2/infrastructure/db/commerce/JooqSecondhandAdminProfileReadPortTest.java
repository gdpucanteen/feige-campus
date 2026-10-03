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
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.SecondhandAdminProfileReadPort;
import com.feige.v2.commerce.port.SecondhandCreditRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.SecondhandTransactionRatingRepository;
import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating;
import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating.Dimensions;
import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating.RatedSide;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.port.ConversationListingLinkPort;
import com.feige.v2.social.port.DirectMessageAdminReadPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JooqSecondhandAdminProfileReadPortTest {

    private static final long TENANT = 71L;
    private static final Instant NOW = Instant.parse("2026-10-01T08:00:00Z");

    @Test
    @DisplayName("管理员 360 聚合读取信用事件和收到的评价，并把可信租户和用户继续传给仓储")
    void profileIncludesCreditEventsAndRatings() {
        PublicId userId = PublicId.random();
        var credits = mock(SecondhandCreditRepository.class);
        var ratings = mock(SecondhandTransactionRatingRepository.class);
        var event = new SecondhandCreditRepository.Event(PublicId.random(), TENANT, userId, 2,
                "TRADE_COMPLETED", "ORDER", "order-1", "trade:order-1:user-1", 1, NOW);
        var rating = new SecondhandTransactionRating(PublicId.random(), TENANT, PublicId.random(),
                PublicId.random(), userId, RatedSide.BUYER, 92, new Dimensions(90, 94, 92), "顺利", NOW);
        when(credits.findEvents(TENANT, userId)).thenReturn(List.of(event));
        when(ratings.findForUser(TENANT, userId)).thenReturn(List.of(rating));

        var listings = mock(SecondhandListingRepository.class);
        var orders = mock(SecondhandOrderRepository.class);
        var errands = mock(ErrandOrderRepository.class);
        when(listings.findPageBySeller(eq(TENANT), eq(userId), isNull(), eq(100)))
                .thenReturn(CursorPage.empty());
        when(orders.findPageByParty(any(), eq(TENANT), eq(userId), isNull(), eq(100)))
                .thenReturn(CursorPage.empty());
        when(errands.findPageByParty(any(), eq(TENANT), eq(userId), isNull(), eq(100)))
                .thenReturn(CursorPage.empty());

        var port = new JooqSecondhandAdminProfileReadPort(listings, orders, errands,
                mock(ConversationListingLinkPort.class), mock(DirectMessageAdminReadPort.class), credits, ratings);

        SecondhandAdminProfileReadPort.Snapshot snapshot = port.read(TENANT, userId);

        assertThat(snapshot.creditEvents()).containsExactly(
                new SecondhandAdminProfileReadPort.CreditEvent(2, "TRADE_COMPLETED", "order-1", NOW));
        assertThat(snapshot.ratings()).containsExactly(
                new SecondhandAdminProfileReadPort.Rating(rating.ratingId(), 92, "BUYER", "顺利", NOW));
        verify(credits).findEvents(TENANT, userId);
        verify(ratings).findForUser(TENANT, userId);
    }
}
