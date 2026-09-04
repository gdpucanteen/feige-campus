package com.feige.web.controller.internal;

import com.feige.common.api.client.PaymentInternalClient;
import com.feige.common.api.dto.PaymentRecordDTO;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.common.utils.IdUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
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

    // CURR-P1-4修复: 内部API鉴权 — 校验 X-Internal-Token 请求头
    @Value("${internal.api.token:}")
    private String internalApiToken;

    @Override
    @PostMapping("/payments/create")
    public PaymentRecordDTO createPayment(
            @RequestParam("userId") String userId,
            @RequestParam("amount") BigDecimal amount,
            @RequestParam("orderType") String orderType,
            @RequestParam("description") String description) {
        // CURR-P1-4修复: 内部API鉴权校验
        validateInternalToken();
        // 创建支付记录（内部调用，不调用微信支付API）
        String orderNum = IdUtils.generateOrderedId();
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
        // CURR-P1-4修复: 内部API鉴权校验
        validateInternalToken();
        // P1修复: 查询逻辑下沉到PaymentService，不再直接使用LambdaQueryWrapper
        PayRecord record = paymentService.paySearchStatus(orderNum);
        if (record == null) return null;
        return toDTO(record);
    }

    @Override
    @PostMapping("/payments/{orderNum}/refund")
    public Boolean refund(@PathVariable("orderNum") String orderNum, @RequestParam("reason") String reason) {
        // CURR-P1-4修复: 内部API鉴权校验
        validateInternalToken();
        // P1修复: 查询逻辑下沉到PaymentService，不再直接使用LambdaQueryWrapper
        PayRecord record = paymentService.paySearchStatus(orderNum);
        if (record == null) {
            log.warn("退款失败: 订单不存在 orderNum={}", orderNum);
            return Boolean.FALSE;
        }
        int result = paymentService.refundWithOrderNum(record.getAmount(), orderNum);
        log.info("退款结果: orderNum={}, result={}, reason={}", orderNum, result, reason);
        return result > 0;
    }

    /**
     * CURR-P1-4修复: 校验内部API调用令牌
     * 安全铁律: 未配置token时拒绝请求而非跳过校验，防止生产环境忘记配置导致裸奔
     */
    private void validateInternalToken() {
        if (internalApiToken == null || internalApiToken.isEmpty()) {
            // 未配置token时拒绝请求，不跳过校验
            log.error("内部API令牌未配置，拒绝访问。生产环境必须配置 internal.api.token");
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.UNAUTHORIZED, "内部API鉴权未配置");
        }
        var requestAttrs = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        if (requestAttrs == null) {
            // 非Web环境（如单元测试），token已配置即放行
            return;
        }
        jakarta.servlet.http.HttpServletRequest request =
                ((org.springframework.web.context.request.ServletRequestAttributes) requestAttrs).getRequest();
        String token = request.getHeader("X-Internal-Token");
        if (token == null || !token.equals(internalApiToken)) {
            log.warn("内部API鉴权失败: token无效或缺失");
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.UNAUTHORIZED, "内部API鉴权失败");
        }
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
