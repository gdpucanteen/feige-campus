package com.feige.api.client;

import com.feige.api.dto.PaymentRecordDTO;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.math.BigDecimal;

/**
 * Payment 服务 Feign 客户端 — 供其他微服务调用
 */
@FeignClient(name = "feige-payment-service", path = "/api/internal")
public interface PaymentInternalClient {

    /**
     * 创建支付订单
     */
    @PostMapping("/payments/create")
    PaymentRecordDTO createPayment(
        @RequestParam("userId") String userId,
        @RequestParam("amount") BigDecimal amount,
        @RequestParam("orderType") String orderType,
        @RequestParam("description") String description
    );

    /**
     * 查询支付状态
     */
    @GetMapping("/payments/{orderNum}")
    PaymentRecordDTO getPaymentByOrderNum(@PathVariable("orderNum") String orderNum);

    /**
     * 退款
     */
    @PostMapping("/payments/{orderNum}/refund")
    Boolean refund(@PathVariable("orderNum") String orderNum, @RequestParam("reason") String reason);
}
