package com.feige.api.client;

import com.feige.api.dto.ErrandOrderDTO;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Errand 服务 Feign 客户端 — 供其他微服务调用
 */
@FeignClient(name = "feige-errand-service", path = "/api/internal")
public interface ErrandInternalClient {

    /**
     * 根据 ID 获取跑腿订单
     */
    @GetMapping("/errands/{orderId}")
    ErrandOrderDTO getErrandById(@PathVariable("orderId") String orderId);

    /**
     * 更新订单状态
     */
    @PutMapping("/errands/{orderId}/status")
    Boolean updateErrandStatus(
        @PathVariable("orderId") String orderId,
        @RequestParam("status") Integer status
    );

    /**
     * 分配骑手
     */
    @PutMapping("/errands/{orderId}/assign")
    Boolean assignRider(
        @PathVariable("orderId") String orderId,
        @RequestParam("riderId") String riderId
    );
}
