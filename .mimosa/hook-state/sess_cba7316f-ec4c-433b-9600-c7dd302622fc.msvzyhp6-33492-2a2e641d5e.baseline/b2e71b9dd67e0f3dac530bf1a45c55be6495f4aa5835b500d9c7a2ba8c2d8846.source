package com.feige.web.controller.internal;

import com.feige.common.api.client.PaymentInternalClient;
import com.feige.common.api.dto.PaymentRecordDTO;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.feige.common.utils.IdUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Payment 服务内部 API — 供同应用内其他模块调用
 */
@Slf4j
@RestController
@RequestMapping("/api/internal")
@RequiredArgsConstructor
public class PaymentInternalController implements PaymentInternalClient {

    private final PaymentService paymentService;

    @Override
    @PostMapping("/payments/create")
    public PaymentRecordDTO createPayment(
            @RequestParam("userId") String userId,
            @RequestParam("amount") BigDecimal amount,
            @RequestParam("orderType") String orderType,
            @RequestParam("description") String description) {
        // 创建支付记录（内部调用，不调用微信支付API）
        String orderNum = IdUtils.generateId();
        PayRecord record = new PayRecord()
                .setUserId(userId)
                .setOrderNum(orderNum)
                .setAmount(amount)
                .setPayType("INTERNAL")
                .setPayState(0) // 待支付
                .setOrderType(orderType)
                .setCreateTime(LocalDateTime.now())
                .setUpdateTime(LocalDateTime.now());
        paymentService.save(record);
        log.info("内部创建支付记录: orderNum={}, userId={}, amount={}", orderNum, userId, amount);
        return toDTO(record);
    }

    @Override
    @GetMapping("/payments/{orderNum}")
    public PaymentRecordDTO getPaymentByOrderNum(@PathVariable("orderNum") String orderNum) {
        PayRecord record = paymentService.getOne(
                new LambdaQueryWrapper<PayRecord>()
                        .eq(PayRecord::getOrderNum, orderNum), false);
        if (record == null) return null;
        return toDTO(record);
    }

    @Override
    @PostMapping("/payments/{orderNum}/refund")
    public Boolean refund(@PathVariable("orderNum") String orderNum, @RequestParam("reason") String reason) {
        // 查询支付记录获取金额
        PayRecord record = paymentService.getOne(
                new LambdaQueryWrapper<PayRecord>()
                        .eq(PayRecord::getOrderNum, orderNum), false);
        if (record == null) {
            log.warn("退款失败: 订单不存在 orderNum={}", orderNum);
            return Boolean.FALSE;
        }
        int result = paymentService.refundWithOrderNum(record.getAmount(), orderNum);
        log.info("退款结果: orderNum={}, result={}, reason={}", orderNum, result, reason);
        return result > 0;
    }

    private PaymentRecordDTO toDTO(PayRecord record) {
        PaymentRecordDTO dto = new PaymentRecordDTO();
        dto.setId(String.valueOf(record.getId()));
        dto.setOrderNum(record.getOrderNum());
        dto.setUserId(record.getUserId());
        dto.setAmount(record.getAmount());
        dto.setStatus(record.getPayState());
        dto.setOrderType(record.getOrderType());
        dto.setPayMethod(record.getPayType());
        dto.setTransactionId(record.getTransactionId());
        return dto;
    }
}
