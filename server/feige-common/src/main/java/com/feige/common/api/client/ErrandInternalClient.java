package com.feige.common.api.client;

import com.feige.common.api.dto.ErrandOrderDTO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Errand 服务内部接口 — 供同应用内其他模块调用
 *
 * 架构瘦身: 从 feige-api Feign 客户端迁移为普通接口，
 * 单体架构下 Controller 直接实现此接口，无需 Feign 远程调用。
 */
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
