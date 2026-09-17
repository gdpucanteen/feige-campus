package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.service.SecondhandService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SecondhandControllerDeepCoverageTest {
    @Mock SecondhandService service;
    @Mock HttpServletRequest request;
    @InjectMocks SecondhandController controller;

    @Test
    void detailMasksContactForUnrelatedUserButKeepsItForBuyerAndSeller() {
        Secondhand item = new Secondhand().setId("i").setPublisherId("seller").setApplicantId("buyer").setOrderContact("138");
        when(request.getAttribute("userId")).thenReturn("other", "buyer", "seller");
        when(service.getSecondhandDetail("i")).thenReturn(item);
        assertNull(controller.detail("i", request).getData().getOrderContact());
        item.setOrderContact("138");
        assertEquals("138", controller.detail("i", request).getData().getOrderContact());
        item.setOrderContact("138");
        assertEquals("138", controller.detail("i", request).getData().getOrderContact());
        verify(service, times(3)).incrementViewCount(eq("i"), anyString());
    }

    @Test
    void confirmRefundAndFavoriteEndpointsValidateIdentityAndDelegate() {
        when(request.getAttribute("userId")).thenReturn("u");
        assertEquals(200, controller.confirmReceipt("i", request).getCode());
        when(request.getAttribute("userId")).thenReturn(null);
        assertThrows(BusinessException.class, () -> controller.confirmReceipt("i", request));
        when(request.getAttribute("userId")).thenReturn("u");
        SecondhandController.RefundRequestDTO refund = new SecondhandController.RefundRequestDTO();
        refund.setReason("changed mind");
        assertEquals(200, controller.requestRefund("i", refund, request).getCode());
        when(request.getAttribute("userId")).thenReturn(null);
        assertThrows(BusinessException.class, () -> controller.approveRefund("i", request));
        when(request.getAttribute("userId")).thenReturn("u");
        assertEquals(200, controller.rejectRefund("i", refund, request).getCode());
        when(request.getAttribute("userId")).thenReturn(null);
        assertThrows(BusinessException.class, () -> controller.toggleFavorite("i", request));
        when(request.getAttribute("userId")).thenReturn("u");
        when(service.toggleFavorite("i", "u")).thenReturn(true, false);
        assertTrue(controller.toggleFavorite("i", request).getData());
        assertFalse(controller.toggleFavorite("i", request).getData());
        assertFalse(controller.checkFavorite("i", request).getData());
        when(service.isFavorited("i", "u")).thenReturn(true);
        assertTrue(controller.checkFavorite("i", request).getData());
    }

    @Test
    void buyerPagesAndFishtankOperationsUseJwtSchoolAndUser() {
        Page<Secondhand> page = new Page<>(1, 10);
        when(request.getAttribute("userId")).thenReturn("u");
        // V3-R2-4: myPurchased 新增 escrowState 逗号分隔参数（null=不过滤，"2,3,4"=退款售后 tab）
        when(service.pagePurchasedSecondhand(1, 10, "u", 2, null)).thenReturn(page);
        when(service.pagePurchasedSecondhand(1, 10, "u", 2, List.of(2, 3, 4))).thenReturn(page);
        when(service.pageUserFavorites(1, 10, "u")).thenReturn(page);
        assertEquals(200, controller.myPurchased(1, 10, null, 2, null, request).getCode());
        assertEquals(200, controller.myPurchased(1, 10, null, 2, "2,3,4", request).getCode());
        assertEquals(200, controller.myFavorites(1, 10, null, request).getCode());
        when(request.getAttribute("schoolId")).thenReturn(7, null);
        when(service.getFishtanks("u", 7)).thenReturn(List.of(Map.of("id", "f1")));
        when(service.getFishtanks("u", 0)).thenReturn(List.of());
        assertEquals(1, controller.getFishtanks(request).getData().size());
        assertTrue(controller.getFishtanks(request).getData().isEmpty());
        when(service.getFishtankItems("f1", 1, 10)).thenReturn(page);
        assertEquals(200, controller.getFishtankItems("f1", 1, 10, null).getCode());
        when(service.getPickupPoints(7)).thenReturn(List.of(Map.of("id", "p1")));
        when(request.getAttribute("schoolId")).thenReturn(7);
        assertEquals(1, controller.getPickupPoints(request).getData().size());
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(service.getPickupPoints(0)).thenReturn(List.of());
        assertTrue(controller.getPickupPoints(request).getData().isEmpty());
    }

    @Test
    void deliveryPricingRecommendationsAndFinancialViewsDelegate() {
        when(request.getAttribute("userId")).thenReturn("u");
        when(request.getAttribute("schoolId")).thenReturn(3);
        when(service.createDeliveryOrder(eq("i"), eq("u"), eq("Dorm"), eq(new BigDecimal("2.50"))))
                .thenReturn(Map.of("order", "d"));
        var delivery = new SecondhandController.DeliveryDTO();
        delivery.setDeliveryAddress("Dorm");
        delivery.setDeliveryFee(new BigDecimal("2.50"));
        assertEquals("d", controller.createDelivery("i", delivery, request).getData().get("order"));
        when(service.getPriceSuggestion("books", 3)).thenReturn(Map.of("median", 20));
        assertEquals(20, controller.getPriceSuggestion("books", request).getData().get("median"));
        when(service.bumpItem("i", "u")).thenReturn(false, true);
        assertFalse(controller.bumpItem("i", request).getData());
        assertTrue(controller.bumpItem("i", request).getData());
        when(service.getRecommendations("u", 3, 5)).thenReturn(List.of(new Secondhand()));
        assertEquals(1, controller.getRecommendations(5, null, request).getData().size());
        when(service.getSellerIncome("u", 1, 10)).thenReturn(new Page<>(1, 10));
        when(service.getBuyerSpending("u", 1, 10)).thenReturn(new Page<>(1, 10));
        assertEquals(200, controller.getSellerIncome(1, 10, null, request).getCode());
        assertEquals(200, controller.getBuyerSpending(1, 10, null, request).getCode());
        assertEquals(200, controller.setPickupPoint("i", "p1", request).getCode());
    }

    @Test
    void pageSizeAlias_precedenceAndFallback() {
        // DIM-A1: pageSize 为标准参数名，size 为历史兼容别名；同时传入时 pageSize 优先
        lenient().when(request.getAttribute("userId")).thenReturn("u");
        lenient().when(request.getAttribute("schoolId")).thenReturn(3);
        Page<Secondhand> page = new Page<>(1, 10);
        when(service.pageSecondhandWithPrice(anyInt(), anyInt(), any(), any(), any(), any(), any(), any(), any())).thenReturn(page);

        controller.list(1, 10, 20, null, null, null, "latest", null, null, null, request); // pageSize=20 优先
        controller.list(1, 15, null, null, null, null, "latest", null, null, null, request); // 仅传 size=15 → 回退 size

        org.mockito.ArgumentCaptor<Integer> sizeCaptor = org.mockito.ArgumentCaptor.forClass(Integer.class);
        verify(service, times(2)).pageSecondhandWithPrice(anyInt(), sizeCaptor.capture(), any(), any(), any(), any(), any(), any(), any());
        assertEquals(List.of(20, 15), sizeCaptor.getAllValues());
    }

    @Test
    void searchReviewCreditModerationAndResellEndpointsDelegate() {
        when(request.getAttribute("userId")).thenReturn("u");
        when(request.getAttribute("schoolId")).thenReturn(3);
        when(service.esSearch("phone", 3, 0, 10)).thenReturn(List.of(new Secondhand()));
        assertEquals(1, controller.esSearch("phone", 0, 10, null, request).getData().size());
        var review = new SecondhandController.ReviewDTO();
        review.setRole("buyer"); review.setRating(5); review.setComment("good");
        assertEquals(200, controller.submitReview("i", review, request).getCode());
        when(service.getItemReviews("i")).thenReturn(List.of(Map.of("rating", 5)));
        when(service.hasReviewed("i", "u")).thenReturn(true);
        assertEquals(1, controller.getItemReviews("i").getData().size());
        assertTrue(controller.hasReviewed("i", request).getData());
        when(service.getSellerCredit("seller")).thenReturn(Map.of("score", 4.8));
        assertEquals(4.8, controller.getSellerCredit("seller").getData().get("score"));
        var report = new SecondhandController.ReportDTO();
        report.setReason("counterfeit"); report.setDescription("details");
        assertEquals(200, controller.reportItem("i", report, request).getCode());
        when(service.toggleBlockUser("bad", "u")).thenReturn(true);
        when(service.isBlocked("u", "bad")).thenReturn(true);
        assertTrue(controller.toggleBlock("bad", request).getData());
        assertTrue(controller.isBlocked("bad", request).getData());
        when(service.createResellCommand("i", "u")).thenReturn(null);
        assertEquals(200, controller.createResell("i", request).getCode());
    }
}
