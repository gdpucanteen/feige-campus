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

        // S1修复: 真实验签
        if (!payCallbackHelper.verifyNotification(request, body)) {
            log.warn("退款回调验签失败: 拒收");
            response.setStatus(401);
            return;
        }

        // 修复V9: 解析退款回调体，更新支付记录状态
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            com.fasterxml.jackson.databind.JsonNode node = mapper.readTree(body);
            // 微信退款回调: 解析 out_refund_no 和 refund_status
            String outRefundNo = node.path("out_refund_no").asText("");
            String refundStatus = node.path("refund_status").asText("");
            boolean success = "SUCCESS".equals(refundStatus);
            if (!outRefundNo.isEmpty()) {
                paymentService.handleRefundSuccess(outRefundNo, success);
            } else {
                // Bug修复: 不记录完整回调体，防止敏感支付信息泄露
                log.warn("退款回调: 未找到 out_refund_no");
            }
        } catch (Exception e) {
            log.error("退款回调解析失败: {}", e.getMessage(), e);
        }

        log.info("退款回调验签通过");
        payCallbackHelper.responseToWeixin(response);
    }

    @Operation(summary = "提现回调(微信调用)")
    @PostMapping("/transferSuccess")
    public void transferSuccessNotify(HttpServletRequest request, HttpServletResponse response) throws Exception {
        String body = payCallbackHelper.readBody(request);

        if (!payCallbackHelper.verifyNotification(request, body)) {
            log.warn("提现回调验签失败: 拒收");
            response.setStatus(401);
            return;
        }

        // 修复V9: 解析提现回调体，更新状态
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            com.fasterxml.jackson.databind.JsonNode node = mapper.readTree(body);
            // 微信商家转账回调: 解析 out_batch_no 和 out_detail_no
            String outBatchNo = node.path("out_batch_no").asText("");
            String outDetailNo = node.path("out_detail_no").asText("");
            String transferState = node.path("transfer_status").asText("");
            boolean success = "SUCCESS".equals(transferState);
            if (!outDetailNo.isEmpty()) {
                paymentService.handleTransferSuccess(outBatchNo, outDetailNo, success);
            } else {
                // Bug修复: 不记录完整回调体，防止敏感支付信息泄露
                log.warn("提现回调: 未找到 out_detail_no");
            }
        } catch (Exception e) {
            log.error("提现回调解析失败: {}", e.getMessage(), e);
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
}
