package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.web.dto.ErrandEvidenceDTO;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * V40: 跑腿取送凭证 Controller 测试 — 端点参数透传 + 详情凭证脱敏
 * 服务层权限/状态校验见 ErrandEvidenceAndBidirectionalRateTest（feige-service）
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("跑腿凭证上传与脱敏测试")
@MockitoSettings(strictness = Strictness.LENIENT)
class ErrandEvidenceControllerTest {

    @Mock private ErrandOrderService errandOrderService;
    @InjectMocks private ErrandController controller;

    private HttpServletRequest requestWith(String userId) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(userId);
        return request;
    }

    @Test
    @DisplayName("上传凭证-参数透传: orderId/type/photoUrl 传给服务层")
    void uploadEvidence_passesArguments() {
        ErrandEvidenceDTO dto = new ErrandEvidenceDTO();
        dto.setType("pickup");
        dto.setPhotoUrl("https://oss.example.com/pickup.jpg");
        CommonResult<Void> result = controller.uploadEvidence("order001", dto, requestWith("rider001"));
        assertEquals(200, result.getCode());
        verify(errandOrderService).uploadEvidence("order001", "rider001", "pickup", "https://oss.example.com/pickup.jpg");
    }

    @Test
    @DisplayName("上传凭证-服务层拒绝(非骑手/非法URL)时异常向上抛出")
    void uploadEvidence_serviceRejection_propagates() {
        doThrow(new BusinessException(com.feige.common.result.ErrorCode.ERRAND_NO_PERMISSION, "仅本单骑手可上传凭证"))
                .when(errandOrderService).uploadEvidence(anyString(), anyString(), anyString(), anyString());
        ErrandEvidenceDTO dto = new ErrandEvidenceDTO();
        dto.setType("deliver");
        dto.setPhotoUrl("http://oss.example.com/a.jpg");
        assertThrows(BusinessException.class,
                () -> controller.uploadEvidence("order001", dto, requestWith("publisher001")));
    }

    @Test
    @DisplayName("详情脱敏-非订单双方: 凭证URL与联系方式/支付单号一并置空")
    void detail_masksEvidenceForStrangers() {
        ErrandOrder order = new ErrandOrder();
        order.setId("o1");
        order.setPublisherId("publisher");
        order.setApplicantId("rider");
        order.setOrderContact("13812345678");
        order.setOrderPayNumber("pay-1");
        order.setPickupPhotoUrl("https://oss.example.com/pickup.jpg");
        order.setDeliverPhotoUrl("https://oss.example.com/deliver.jpg");
        ErrandController.maskSensitiveFields(order, "stranger");
        assertNull(order.getPickupPhotoUrl(), "陌生人不应看到取件凭证");
        assertNull(order.getDeliverPhotoUrl(), "陌生人不应看到送达凭证");
        assertNull(order.getOrderPayNumber());
        assertNotEquals("13812345678", order.getOrderContact());
    }

    @Test
    @DisplayName("详情脱敏-订单双方: 发布者与骑手可见凭证原文")
    void detail_keepsEvidenceForParties() {
        ErrandOrder order = new ErrandOrder();
        order.setId("o1");
        order.setPublisherId("publisher");
        order.setApplicantId("rider");
        order.setOrderContact("13812345678");
        order.setOrderPayNumber("pay-1");
        order.setPickupPhotoUrl("https://oss.example.com/pickup.jpg");
        order.setDeliverPhotoUrl("https://oss.example.com/deliver.jpg");
        // 发布者可见
        ErrandController.maskSensitiveFields(order, "publisher");
        assertEquals("https://oss.example.com/pickup.jpg", order.getPickupPhotoUrl());
        assertEquals("https://oss.example.com/deliver.jpg", order.getDeliverPhotoUrl());
        // 骑手可见
        ErrandController.maskSensitiveFields(order, "rider");
        assertEquals("https://oss.example.com/pickup.jpg", order.getPickupPhotoUrl());
        assertEquals("https://oss.example.com/deliver.jpg", order.getDeliverPhotoUrl());
    }
}
