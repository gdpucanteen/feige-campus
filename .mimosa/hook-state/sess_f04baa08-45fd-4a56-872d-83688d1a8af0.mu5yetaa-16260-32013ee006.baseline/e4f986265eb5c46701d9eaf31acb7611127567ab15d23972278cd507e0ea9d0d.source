package com.feige.common.api.client;

import com.feige.common.api.dto.PaymentRecordDTO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.math.BigDecimal;

/**
 * Payment 服务内部接口 — 供同应用内其他模块调用
 *
 * 架构瘦身: 从 feige-api Feign 客户端迁移为普通接口，
 * 单体架构下 Controller 直接实现此接口，无需 Feign 远程调用。
 */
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
