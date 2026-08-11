package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.config.DynamicPayConfigManager;
import com.feige.service.domain.payment.service.PaymentService;
import com.wechat.pay.java.service.payments.model.Transaction;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;

/**
 * 支付控制器
 *
 * 安全修复（基于改善报告 S1）:
 * - 使用 wechatpay-java SDK 的 NotificationParser 做平台证书真实验签（委托 PayCallbackHandler）
 * - 验签失败一律 401 拒收
 * - payway 大小写统一
 */
@Slf4j
@RestController
@RequestMapping("/v1/payment")
@RequiredArgsConstructor
@Tag(name = "支付", description = "微信支付/退款/提现/回调")
public class PaymentController {

    private final PaymentService paymentService;
    private final DynamicPayConfigManager dynamicPayConfigManager;
    private final PayCallbackHelper payCallbackHelper;

    @Operation(summary = "小程序支付(跑腿/通用)")
    @PostMapping("/paymentByMiniApp")
    public CommonResult<PaymentService.PaymentResult> paymentByMiniApp(
            @Valid @RequestBody PaymentRequest req,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        PaymentService.PaymentResult result = paymentService.paymentByMiniApp(
                req.getAppId(), userId, req.getAmount(), req.getOrderNum(), req.getDescription(),
                req.getOrderType() != null ? req.getOrderType() : "ORDER");
        return CommonResult.ok(result);
    }

    @Operation(summary = "二手交易支付")
    @PostMapping("/paymentForSecondHand")
    public CommonResult<PaymentService.PaymentResult> paymentForSecondHand(
            @Valid @RequestBody SecondHandPaymentRequest req,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        PaymentService.PaymentResult result;
        // 修复: payway 大小写统一比较
        if ("tianque".equalsIgnoreCase(dynamicPayConfigManager.getActivePayway())) {
            result = paymentService.paymentByTianQue(req.getAppId(), userId, req.getAmount(), req.getOrderNum(), "闲置购买订单", "SECONDHAND");
        } else {
            result = paymentService.paymentByMiniApp(req.getAppId(), userId, req.getAmount(), req.getOrderNum(), "闲置购买订单", "SECONDHAND");
        }
        return CommonResult.ok(result);
    }

    @Operation(summary = "退款")
    @PostMapping("/refund")
    public CommonResult<Integer> refund(
            @Valid @RequestBody RefundRequest req,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        paymentService.validateOrderOwnership(req.getOrderNum(), userId);

        int result;
        if ("tianque".equalsIgnoreCase(dynamicPayConfigManager.getActivePayway())) {
            result = paymentService.refundByTianQue(req.getAmount(), req.getOrderNum());
        } else {
            result = paymentService.refundWithOrderNum(req.getAmount(), req.getOrderNum());
        }
        return CommonResult.ok(result);
    }

    @Operation(summary = "查询支付状态")
    @GetMapping("/paySearchStatus")
    public CommonResult<?> paySearchStatus(@RequestParam String orderNum, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        paymentService.validateOrderOwnership(orderNum, userId);
        return CommonResult.ok(paymentService.paySearchStatus(orderNum));
    }

    // ============ 微信支付回调（委托给 PayCallbackHelper 处理验签） ============

    @Operation(summary = "支付成功回调(微信调用)")
    @PostMapping("/paySuccess")
    public void paySuccessNotify(HttpServletRequest request, HttpServletResponse response) throws Exception {
        String body = payCallbackHelper.readBody(request);

        // S1修复: 使用 SDK NotificationParser 真实验签
        Transaction transaction = payCallbackHelper.verifyAndParseNotification(request, body, Transaction.class);
        if (transaction == null) {
            log.warn("支付回调验签失败: 拒收");
            response.setStatus(401);
            return;
        }

        String outTradeNo = transaction.getOutTradeNo();
        String transactionId = transaction.getTransactionId();

        log.info("支付回调验签通过: outTradeNo={}", outTradeNo);

        // 处理支付成功
        paymentService.handlePaySuccess(outTradeNo, transactionId);

        payCallbackHelper.responseToWeixin(response);
    }

    @Operation(summary = "退款成功回调(微信调用)")
    @PostMapping("/refundSuccess")
    public void refundSuccessNotify(HttpServletRequest request, HttpServletResponse response) throws Exception {
        String body = payCallbackHelper.readBody(request);

        // BUG-P3-11修复: 使用 SDK NotificationParser 解析退款回调，替代 ObjectMapper 手动解析
        RefundNotification refundNotification = payCallbackHelper.verifyAndParseNotification(request, body, RefundNotification.class);
        if (refundNotification == null) {
            log.warn("退款回调验签失败: 拒收");
            response.setStatus(401);
            return;
        }

        // 从 SDK 解析结果中提取退款信息
        String outRefundNo = refundNotification.getOutRefundNo();
        boolean success = "SUCCESS".equals(refundNotification.getRefundStatus());
        if (outRefundNo != null && !outRefundNo.isEmpty()) {
            paymentService.handleRefundSuccess(outRefundNo, success);
        } else {
            log.warn("退款回调: 未找到 out_refund_no");
        }

        log.info("退款回调验签通过");
        payCallbackHelper.responseToWeixin(response);
    }

    @Operation(summary = "提现回调(微信调用)")
    @PostMapping("/transferSuccess")
    public void transferSuccessNotify(HttpServletRequest request, HttpServletResponse response) throws Exception {
        String body = payCallbackHelper.readBody(request);

        // BUG-P3-12修复: 使用 SDK NotificationParser 解析提现回调，替代 ObjectMapper 手动解析
        TransferNotification transferNotification = payCallbackHelper.verifyAndParseNotification(request, body, TransferNotification.class);
        if (transferNotification == null) {
            log.warn("提现回调验签失败: 拒收");
            response.setStatus(401);
            return;
        }

        // 从 SDK 解析结果中提取提现信息
        String outBatchNo = transferNotification.getOutBatchNo();
        String outDetailNo = transferNotification.getOutDetailNo();
        boolean success = "SUCCESS".equals(transferNotification.getTransferStatus());
        if (outDetailNo != null && !outDetailNo.isEmpty()) {
            paymentService.handleTransferSuccess(outBatchNo, outDetailNo, success);
        } else {
            log.warn("提现回调: 未找到 out_detail_no");
        }

        log.info("提现回调验签通过");
        payCallbackHelper.responseToWeixin(response);
    }

    // ========== 请求DTO ==========

    @Data
    public static class PaymentRequest {
        @jakarta.validation.constraints.NotBlank(message = "appId不能为空")
        private String appId;
        @jakarta.validation.constraints.NotNull(message = "金额不能为空")
        @jakarta.validation.constraints.DecimalMin(value = "0.01", message = "金额必须大于0")
        private BigDecimal amount;
        @jakarta.validation.constraints.NotBlank(message = "订单号不能为空")
        private String orderNum;
        private String description;
        /** 订单类型: ORDER(跑腿) / SIGNUP(报名) / SEVEN_DAY(七日情侣) / VIP(会员) / RECHARGE(充值) */
        private String orderType;
    }

    @Data
    public static class SecondHandPaymentRequest {
        @jakarta.validation.constraints.NotBlank(message = "appId不能为空")
        private String appId;
        @jakarta.validation.constraints.NotNull(message = "金额不能为空")
        @jakarta.validation.constraints.DecimalMin(value = "0.01", message = "金额必须大于0")
        private BigDecimal amount;
        @jakarta.validation.constraints.NotBlank(message = "订单号不能为空")
        private String orderNum;
        private String secondHandId;
    }

    @Data
    public static class RefundRequest {
        @jakarta.validation.constraints.NotNull(message = "退款金额不能为空")
        @jakarta.validation.constraints.DecimalMin(value = "0.01", message = "退款金额必须大于0")
        private BigDecimal amount;
        @jakarta.validation.constraints.NotBlank(message = "订单号不能为空")
        private String orderNum;
    }

    // ===== BUG-P3-11: 退款回调通知DTO（使用微信SDK NotificationParser解析） =====

    /**
     * 退款回调通知DTO
     * BUG-P3-11: 使用微信SDK NotificationParser解析，替代ObjectMapper手动解析
     */
    @Data
    @com.fasterxml.jackson.databind.annotation.JsonNaming(com.fasterxml.jackson.databind.PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class RefundNotification {
        private String outRefundNo;
        private String refundId;
        private String refundStatus;
    }

    // ===== BUG-P3-12: 提现回调通知DTO（使用微信SDK NotificationParser解析） =====

    /**
     * 提现回调通知DTO
     * BUG-P3-12: 使用微信SDK NotificationParser解析，替代ObjectMapper手动解析
     */
    @Data
    @com.fasterxml.jackson.databind.annotation.JsonNaming(com.fasterxml.jackson.databind.PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class TransferNotification {
        private String outBatchNo;
        private String outDetailNo;
        private String transferStatus;
    }
}
