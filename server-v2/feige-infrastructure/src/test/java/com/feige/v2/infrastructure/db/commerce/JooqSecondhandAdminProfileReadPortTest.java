package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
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
import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating;
import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating.Dimensions;
import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating.RatedSide;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.port.ConversationListingLinkPort;
import com.feige.v2.social.port.DirectMessageAdminReadPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class JooqSecondhandAdminProfileReadPortTest {

    private static final long TENANT = 71L;
    private static final Instant NOW = Instant.parse("2026-10-01T08:00:00Z");

    @Test
    @DisplayName("管理员 360 聚合读取历史计分审计事件和收到的评价，并沿用可信租户范围")
    void profileIncludesCreditEventsAndRatings() {
        PublicId userId = PublicId.random();
        var credits = mock(SecondhandCreditRepository.class);
        var ratings = mock(SecondhandTransactionRatingRepository.class);
        var event = new SecondhandCreditRepository.Event(PublicId.random(), TENANT, userId, 2,
                "TRADE_COMPLETED", "ORDER", "order-1", "trade:order-1:user-1", 1, NOW);
        var rating = new SecondhandTransactionRating(PublicId.random(), TENANT, PublicId.random(),
                PublicId.random(), userId, RatedSide.BUYER, 92, new Dimensions(90, 94, 92), "顺利", NOW);
        when(credits.findRecentEvents(TENANT, userId, 100)).thenReturn(List.of(event));
        when(ratings.findRecentForUser(TENANT, userId, 100)).thenReturn(List.of(rating));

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
        // 读侧已改为"最近 N 条"有界接口，断言要跟着接口走，不能继续验旧的无界方法
        verify(credits).findRecentEvents(TENANT, userId, 100);
        verify(ratings).findRecentForUser(TENANT, userId, 100);
    }

    @Test
    @DisplayName("360 档案明细有界：商品与订单只取首页，不沿游标遍历全量")
    void profileDetailsAreBoundedWithoutFollowingCursors() {
        PublicId userId = PublicId.random();
        var listings = mock(SecondhandListingRepository.class);
        var orders = mock(SecondhandOrderRepository.class);
        var errands = mock(ErrandOrderRepository.class);
        var credits = mock(SecondhandCreditRepository.class);
        var ratings = mock(SecondhandTransactionRatingRepository.class);

        PublicId listingId = PublicId.random();
        SecondhandListing listing = mock(SecondhandListing.class);
        when(listing.listingId()).thenReturn(listingId);
        when(listing.title()).thenReturn("有界商品");
        when(listing.state()).thenReturn(SecondhandListing.State.ON_SALE);
        when(listing.createdAt()).thenReturn(NOW);
        when(listings.findPageBySeller(eq(TENANT), eq(userId), nullable(String.class), anyInt()))
                .thenReturn(CursorPage.of(List.of(listing), "more-listings"), CursorPage.empty());

        SecondhandOrder order = mock(SecondhandOrder.class);
        when(order.orderId()).thenReturn(PublicId.random());
        when(order.orderNo()).thenReturn("SO-BOUNDED");
        when(order.listingId()).thenReturn(listingId);
        when(order.orderState()).thenReturn(TradeOrderState.COMPLETED);
        when(order.paidAmount()).thenReturn(Money.ofMinor(1_000, Money.CNY));
        when(order.createdAt()).thenReturn(NOW);
        when(orders.findPageByParty(eq(SecondhandOrderRepository.PartyRole.BUYER), eq(TENANT), eq(userId),
                nullable(String.class), anyInt()))
                .thenReturn(CursorPage.of(List.of(order), "more-orders"), CursorPage.empty());
        when(orders.findPageByParty(eq(SecondhandOrderRepository.PartyRole.SELLER), eq(TENANT), eq(userId),
                nullable(String.class), anyInt())).thenReturn(CursorPage.empty());
        when(errands.findPageByParty(any(), eq(TENANT), eq(userId), nullable(String.class), anyInt()))
                .thenReturn(CursorPage.empty());
        when(credits.findRecentEvents(TENANT, userId, 100)).thenReturn(List.of());
        when(ratings.findRecentForUser(TENANT, userId, 100)).thenReturn(List.of());

        var messages = mock(DirectMessageAdminReadPort.class);
        var port = new JooqSecondhandAdminProfileReadPort(listings, orders, errands,
                mock(ConversationListingLinkPort.class), messages, credits, ratings);

        SecondhandAdminProfileReadPort.Snapshot snapshot = port.read(TENANT, userId);

        assertThat(snapshot.listings()).hasSize(1);
        assertThat(snapshot.orders()).hasSize(1);
        verifyNoInteractions(messages);
        ArgumentCaptor<String> listingCursors = ArgumentCaptor.forClass(String.class);
        verify(listings, atLeastOnce()).findPageBySeller(eq(TENANT), eq(userId), listingCursors.capture(), anyInt());
        assertThat(listingCursors.getAllValues()).as("不得跟随 more-listings 翻到底").containsOnlyNulls();
        ArgumentCaptor<String> orderCursors = ArgumentCaptor.forClass(String.class);
        verify(orders, atLeastOnce()).findPageByParty(eq(SecondhandOrderRepository.PartyRole.BUYER), eq(TENANT),
                eq(userId), orderCursors.capture(), anyInt());
        assertThat(orderCursors.getAllValues()).as("不得跟随 more-orders 翻到底").containsOnlyNulls();
    }

    @Test
    @DisplayName("P3-26：360 档案订单行的案号取自解密后的领域聚合——SQL 投影里没有这一格（案卷是密文列）")
    void profileOrderRowsCarryLatestArbitrationCaseId() {
        PublicId userId = PublicId.random();
        PublicId caseId = PublicId.random();
        var listings = mock(SecondhandListingRepository.class);
        var orders = mock(SecondhandOrderRepository.class);
        var errands = mock(ErrandOrderRepository.class);
        var credits = mock(SecondhandCreditRepository.class);
        var ratings = mock(SecondhandTransactionRatingRepository.class);
        var links = mock(ConversationListingLinkPort.class);
        var messages = mock(DirectMessageAdminReadPort.class);

        SecondhandOrder inDispute = mock(SecondhandOrder.class);
        when(inDispute.orderId()).thenReturn(PublicId.random());
        when(inDispute.orderNo()).thenReturn("SO-D1");
        when(inDispute.listingId()).thenReturn(PublicId.random());
        when(inDispute.orderState()).thenReturn(TradeOrderState.SHIPPED);
        when(inDispute.paidAmount()).thenReturn(Money.ofMinor(9_900, Money.CNY));
        when(inDispute.createdAt()).thenReturn(NOW);
        when(inDispute.latestArbitrationCaseId()).thenReturn(caseId);

        // 无争议的历史单：领域返回 null，档案行必须留空，不能拿别的案号顶上。
        SecondhandOrder quiet = mock(SecondhandOrder.class);
        when(quiet.orderId()).thenReturn(PublicId.random());
        when(quiet.orderNo()).thenReturn("SO-D2");
        when(quiet.listingId()).thenReturn(PublicId.random());
        when(quiet.orderState()).thenReturn(TradeOrderState.COMPLETED);
        when(quiet.paidAmount()).thenReturn(Money.ofMinor(1_000, Money.CNY));
        when(quiet.createdAt()).thenReturn(NOW);

        when(listings.findPageBySeller(eq(TENANT), eq(userId), isNull(), eq(100))).thenReturn(CursorPage.empty());
        when(orders.findPageByParty(eq(SecondhandOrderRepository.PartyRole.BUYER), eq(TENANT), eq(userId),
                isNull(), eq(100))).thenReturn(CursorPage.of(List.of(inDispute, quiet), null));
        when(orders.findPageByParty(eq(SecondhandOrderRepository.PartyRole.SELLER), eq(TENANT), eq(userId),
                isNull(), eq(100))).thenReturn(CursorPage.empty());
        when(errands.findPageByParty(any(), eq(TENANT), eq(userId), isNull(), eq(100)))
                .thenReturn(CursorPage.empty());
        when(credits.findRecentEvents(TENANT, userId, 100)).thenReturn(List.of());
        when(ratings.findRecentForUser(TENANT, userId, 100)).thenReturn(List.of());

        var port = new JooqSecondhandAdminProfileReadPort(listings, orders, errands, links, messages, credits, ratings);

        SecondhandAdminProfileReadPort.Snapshot snapshot = port.read(TENANT, userId);

        assertThat(snapshot.orders()).hasSize(2);
        assertThat(snapshot.orders().get(0).orderNo()).isEqualTo("SO-D1");
        assertThat(snapshot.orders().get(0).arbitrationCaseId()).isEqualTo(caseId.value());
        assertThat(snapshot.orders().get(1).arbitrationCaseId()).as("无争议行的案号必须留空").isNull();
        verify(inDispute).latestArbitrationCaseId();
    }
}
