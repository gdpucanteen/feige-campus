package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.service.SecondhandService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 二手模块 P0 能力补齐 — 控制器层单元测试
 *
 * 覆盖:
 *  - 发布请求透传 originPrice / negotiable（PublishCommand 16 参）
 *  - 退款申请携带 evidenceUrls 凭证
 *  - 客服介入 PUT /{id}/refund/arbitrate（未登录拒绝 + 委派）
 *  - GET /history 浏览历史 + GET /{id}/similar 相似推荐
 *  - GET /seller/{sellerId}/profile | /items 卖家主页
 *  - GET /{id}/favorite/count 收藏计数
 *  - 详情接口记录浏览历史
 */
@ExtendWith(MockitoExtension.class)
class SecondhandControllerP0EndpointsTest {
    @Mock SecondhandService service;
    @Mock HttpServletRequest request;
    @InjectMocks SecondhandController controller;

    @Test
    void publishPassesOriginPriceAndNegotiableThroughToCommand() {
        when(request.getAttribute("userId")).thenReturn("u1");
        when(request.getAttribute("schoolId")).thenReturn(3);

        SecondhandController.PublishRequest req = new SecondhandController.PublishRequest();
        req.setOrderTitle("机械键盘");
        req.setOrderCost(new BigDecimal("99.00"));
        req.setOriginPrice(new BigDecimal("199.00"));
        req.setNegotiable(1);
        controller.publish(req, request);

        ArgumentCaptor<SecondhandService.PublishCommand> captor =
                ArgumentCaptor.forClass(SecondhandService.PublishCommand.class);
        verify(service).publishSecondhand(captor.capture());
        assertEquals("u1", captor.getValue().publisherId());
        assertEquals(3, captor.getValue().schoolId());
        assertEquals(new BigDecimal("199.00"), captor.getValue().originPrice());
        assertEquals(1, captor.getValue().negotiable());
    }

    @Test
    void refundRequestForwardsEvidenceUrls() {
        when(request.getAttribute("userId")).thenReturn("buyer");
        SecondhandController.RefundRequestDTO dto = new SecondhandController.RefundRequestDTO();
        dto.setReason("与描述不符");
        dto.setEvidenceUrls(List.of("https://oss.example.com/e1.jpg"));
        assertEquals(200, controller.requestRefund("i1", dto, request).getCode());
        verify(service).requestRefund("i1", "buyer", "与描述不符",
                List.of("https://oss.example.com/e1.jpg"));
    }

    @Test
    void arbitrateRequiresLoginAndDelegates() {
        when(request.getAttribute("userId")).thenReturn(null);
        SecondhandController.ArbitrateRequest req = new SecondhandController.ArbitrateRequest();
        req.setReason("协商不一致");
        assertThrows(BusinessException.class, () -> controller.requestArbitration("i1", req, request));
        when(request.getAttribute("userId")).thenReturn("buyer");
        assertEquals(200, controller.requestArbitration("i1", req, request).getCode());
        verify(service).requestArbitration("i1", "buyer", "协商不一致");
    }

    @Test
    void historySimilarAndSellerEndpointsDelegate() {
        when(request.getAttribute("userId")).thenReturn("u1");
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Secondhand>(1, 10);
        when(service.pageUserViewHistory(1, 10, "u1")).thenReturn(page);
        assertEquals(200, controller.myViewHistory(1, 10, null, request).getCode());

        when(service.getSimilarItems("i1", 6)).thenReturn(List.of(new Secondhand().setId("similar-1")));
        assertEquals(1, controller.similarItems("i1", 6, null).getData().size());

        when(service.getSellerProfile("seller1")).thenReturn(new java.util.HashMap<>(
                java.util.Map.of("userId", "seller1", "onSaleCount", 3L)));
        assertEquals("seller1", controller.sellerProfile("seller1").getData().get("userId"));

        when(service.pageSellerItems("seller1", 1, 10)).thenReturn(page);
        assertEquals(200, controller.sellerItems("seller1", 1, 10, null).getCode());
    }

    @Test
    void favoriteCountEndpointReturnsDbCount() {
        when(service.countItemFavorites("i1")).thenReturn(7L);
        assertEquals(7L, controller.favoriteCount("i1").getData());
    }

    @Test
    void wantEndpointRequiresLoginAndReturnsLatestCount() {
        when(request.getAttribute("userId")).thenReturn(null);
        assertThrows(BusinessException.class, () -> controller.want("i1", request));

        when(request.getAttribute("userId")).thenReturn("buyer");
        when(service.wantItem("i1", "buyer")).thenReturn(3L);
        assertEquals(3L, controller.want("i1", request).getData().get("wantCount"));
    }

    @Test
    void detailAlsoRecordsViewHistory() {
        Secondhand item = new Secondhand().setId("i1").setPublisherId("seller");
        when(request.getAttribute("userId")).thenReturn("viewer");
        when(service.getSecondhandDetail("i1")).thenReturn(item);
        controller.detail("i1", request);
        verify(service).incrementViewCount("i1", "viewer");
        // P0: 详情接口异步记录浏览历史
        verify(service).recordViewHistory("i1", "viewer");
    }
}
