package com.feige.web.controller.internal;

import com.feige.common.api.dto.ErrandOrderDTO;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Errand内部API控制器测试")
class ErrandInternalControllerTest {

    @InjectMocks
    private ErrandInternalController errandInternalController;

    @Mock
    private ErrandOrderService errandOrderService;

    @Test
    @DisplayName("正常场景 - 根据orderId获取跑腿订单")
    void testGetErrandById_success() {
        ErrandOrder order = new ErrandOrder();
        order.setId("errand001");
        order.setOrderCode("ORD001");
        order.setPublisherId("user001");
        order.setSchoolId(1);
        order.setOrderCost(new BigDecimal("10.00"));
        order.setOrderState(0);
        order.setOrderContent("帮我取快递");
        order.setOrderTitle("取件跑腿");
        order.setApplicantId("user002");
        order.setCreateTime(LocalDateTime.now());
        order.setFinishTime(null);
        when(errandOrderService.getById("errand001")).thenReturn(order);

        ErrandOrderDTO dto = errandInternalController.getErrandById("errand001");

        assertNotNull(dto);
        assertEquals("errand001", dto.getId());
        assertEquals("ORD001", dto.getOrderNum());
        assertEquals("user001", dto.getUserId());
        assertEquals(1, dto.getSchoolId());
        assertEquals(new BigDecimal("10.00"), dto.getReward());
        assertEquals(0, dto.getStatus());
        assertEquals("取件跑腿", dto.getTitle());
        assertEquals("user002", dto.getRiderId());
    }

    @Test
    @DisplayName("边界条件 - 订单不存在返回null")
    void testGetErrandById_notFound_returnsNull() {
        when(errandOrderService.getById("errand999")).thenReturn(null);

        ErrandOrderDTO dto = errandInternalController.getErrandById("errand999");

        assertNull(dto);
    }

    @Test
    @DisplayName("正常场景 - 更新跑腿订单状态")
    void testUpdateErrandStatus_success() {
        when(errandOrderService.updateErrandStatus("errand001", 1)).thenReturn(true);

        Boolean result = errandInternalController.updateErrandStatus("errand001", 1);

        assertTrue(result);
    }

    @Test
    @DisplayName("边界条件 - 更新订单状态失败")
    void testUpdateErrandStatus_failed() {
        when(errandOrderService.updateErrandStatus("errand999", 1)).thenReturn(false);

        Boolean result = errandInternalController.updateErrandStatus("errand999", 1);

        assertFalse(result);
    }

    @Test
    @DisplayName("正常场景 - 分配骑手")
    void testAssignRider_success() {
        when(errandOrderService.assignRider("errand001", "user002")).thenReturn(true);

        Boolean result = errandInternalController.assignRider("errand001", "user002");

        assertTrue(result);
    }

    @Test
    @DisplayName("边界条件 - 分配骑手失败")
    void testAssignRider_failed() {
        when(errandOrderService.assignRider("errand999", "user002")).thenReturn(false);

        Boolean result = errandInternalController.assignRider("errand999", "user002");

        assertFalse(result);
    }

    @Test
    @DisplayName("正常场景 - DTO字段完整映射验证")
    void testGetErrandById_dtoFieldMapping() {
        ErrandOrder order = new ErrandOrder();
        order.setId("errand010");
        order.setOrderCode("ORD010");
        order.setPublisherId("user010");
        order.setSchoolId(2);
        order.setOrderCost(new BigDecimal("25.50"));
        order.setOrderState(1);
        order.setOrderContent("帮我买饭");
        order.setOrderTitle("午餐跑腿");
        order.setApplicantId("rider010");
        order.setCreateTime(LocalDateTime.of(2024,1,1,10,0));
        order.setFinishTime(LocalDateTime.of(2024,1,1,12,0));
        when(errandOrderService.getById("errand010")).thenReturn(order);

        ErrandOrderDTO dto = errandInternalController.getErrandById("errand010");

        assertNotNull(dto);
        assertEquals("errand010", dto.getId());
        assertEquals("ORD010", dto.getOrderNum());
        assertEquals("user010", dto.getUserId());
        assertEquals(2, dto.getSchoolId());
        assertEquals(new BigDecimal("25.50"), dto.getReward());
        assertEquals(1, dto.getStatus());
        assertEquals("帮我买饭", dto.getDescription());
        assertEquals("午餐跑腿", dto.getTitle());
        assertEquals("rider010", dto.getRiderId());
        assertNotNull(dto.getCreatedAt());
        assertNotNull(dto.getCompletedAt());
    }

    @Test
    @DisplayName("正常场景 - 更新不同订单状态")
    void testUpdateErrandStatus_differentStatus() {
        when(errandOrderService.updateErrandStatus("errand002", 2)).thenReturn(true);

        Boolean result = errandInternalController.updateErrandStatus("errand002", 2);

        assertTrue(result);
        verify(errandOrderService).updateErrandStatus("errand002", 2);
    }
}
