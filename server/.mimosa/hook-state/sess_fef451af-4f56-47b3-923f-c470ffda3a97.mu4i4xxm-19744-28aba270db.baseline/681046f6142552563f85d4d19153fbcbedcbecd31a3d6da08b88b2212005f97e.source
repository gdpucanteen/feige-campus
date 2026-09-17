package com.feige.web.controller.internal;

import com.feige.common.api.client.ErrandInternalClient;
import com.feige.common.api.dto.ErrandOrderDTO;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * Errand 服务内部 API — 供同应用内其他模块调用
 */
@Slf4j
@RestController
@RequestMapping("/api/internal")
@RequiredArgsConstructor
public class ErrandInternalController implements ErrandInternalClient {

    private final ErrandOrderService errandOrderService;

    @Override
    @GetMapping("/errands/{orderId}")
    public ErrandOrderDTO getErrandById(@PathVariable("orderId") String orderId) {
        ErrandOrder order = errandOrderService.getById(orderId);
        if (order == null) return null;
        return toDTO(order);
    }

    @Override
    @PutMapping("/errands/{orderId}/status")
    public Boolean updateErrandStatus(
            @PathVariable("orderId") String orderId,
            @RequestParam("status") Integer status) {
        return errandOrderService.updateErrandStatus(orderId, status);
    }

    @Override
    @PutMapping("/errands/{orderId}/assign")
    public Boolean assignRider(
            @PathVariable("orderId") String orderId,
            @RequestParam("riderId") String riderId) {
        return errandOrderService.assignRider(orderId, riderId);
    }

    private ErrandOrderDTO toDTO(ErrandOrder order) {
        ErrandOrderDTO dto = new ErrandOrderDTO();
        dto.setId(order.getId());
        dto.setOrderNum(order.getOrderCode());
        dto.setUserId(order.getPublisherId());
        dto.setSchoolId(order.getSchoolId());
        dto.setReward(order.getOrderCost());
        dto.setStatus(order.getOrderState());
        dto.setDescription(order.getOrderContent());
        dto.setTitle(order.getOrderTitle());
        dto.setRiderId(order.getApplicantId());
        dto.setCreatedAt(order.getCreateTime());
        dto.setCompletedAt(order.getFinishTime());
        return dto;
    }
}
