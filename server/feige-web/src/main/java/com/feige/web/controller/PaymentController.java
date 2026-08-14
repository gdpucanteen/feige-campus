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
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;

/**
 * 支付控制器
 *
 * P1-T1.1: 创建支付只收 bizType+bizId，金额服务端为准，订单号服务端生成
 * 安全修复: 使用 wechatpay-java SDK 的 NotificationParser 做平台证书真实验签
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

    /**
     * P1-T1.1: 统一创建支付入口
     * 金额服务端为准: SECONDHAND 类型从商品表查询金额，RECHARGE/ADMIRE 类型用户指定金额(服务端校验)
     * 订单号服务端生成，客户端不可指定
     */
    @Operation(summary = "创建支付(统一入口)")
    @PostMapping("/create")
    public CommonResult<PaymentService.PaymentResult> createPayment(
            @Valid @RequestBody CreatePaymentRequest req,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }

        PaymentService.PaymentResult result;
        if ("tianque".equalsIgnoreCase(dynamicPayConfigManager.getActivePayway())) {
            result = paymentService.createPaymentByTianQue(
                    req.getAppId(), userId, req.getBizType(), req.getBizId(),
                    req.getAmount(), req.getDescription());
        } else {
            result = paymentService.createPayment(
                    req.getAppId(), userId, req.getBizType(), req.getBizId(),
                    req.getAmount(), req.getDescription());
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
        // P1-T1.2: 退款三重校验 ① 调用人 == 订单 payerId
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

    // ============ 微信支付回调 ============

    @Operation(summary = "支付成功回调(微信调用)")
    @PostMapping("/paySuccess")
    public void paySuccessNotify(HttpServletRequest request, HttpServletResponse response) throws Exception {
        String body = payCallbackHelper.readBody(request);

        Transaction transaction = payCallbackHelper.verifyAndParseNotification(request, body, Transaction.class);
        if (transaction == null) {
            log.warn("支付回调验签失败: 拒收");
            response.setStatus(401);
            return;
        }

        String outTradeNo = transaction.getOutTradeNo();
        String transactionId = transaction.getTransactionId();

        log.info("支付回调验签通过: outTradeNo={}", outTradeNo);

        paymentService.handlePaySuccess(outTradeNo, transactionId);

        payCallbackHelper.responseToWeixin(response);
    }

    @Operation(summary = "退款成功回调(微信调用)")
    @PostMapping("/refundSuccess")
    public void refundSuccessNotify(HttpServletRequest request, HttpServletResponse response) throws Exception {
        String body = payCallbackHelper.readBody(request);

        RefundNotification refundNotification = payCallbackHelper.verifyAndParseNotification(request, body, RefundNotification.class);
        if (refundNotification == null) {
            log.warn("退款回调验签失败: 拒收");
            response.setStatus(401);
            return;
        }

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

        TransferNotification transferNotification = payCallbackHelper.verifyAndParseNotification(request, body, TransferNotification.class);
        if (transferNotification == null) {
            log.warn("提现回调验签失败: 拒收");
            response.setStatus(401);
            return;
        }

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

    /**
     * P1-T1.1: 统一创建支付请求
     * bizType + bizId 唯一标识业务，金额服务端为准
     * amount 仅 RECHARGE/ADMIRE 等用户指定金额类型使用
     */
    @Data
    public static class CreatePaymentRequest {
        @NotBlank(message = "appId不能为空")
        private String appId;
        @NotBlank(message = "业务类型不能为空")
        private String bizType;
        /** 业务ID: 二手商品ID/赞赏目标ID等 */
        private String bizId;
        /** 金额: 仅RECHARGE/ADMIRE等用户指定金额类型使用，SECONDHAND等类型忽略此值 */
        private BigDecimal amount;
        private String description;
    }

    @Data
    public static class RefundRequest {
        @jakarta.validation.constraints.NotNull(message = "退款金额不能为空")
        @jakarta.validation.constraints.DecimalMin(value = "0.01", message = "退款金额必须大于0")
        private BigDecimal amount;
        @NotBlank(message = "订单号不能为空")
        private String orderNum;
    }

    @Data
    @com.fasterxml.jackson.databind.annotation.JsonNaming(com.fasterxml.jackson.databind.PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class RefundNotification {
        private String outRefundNo;
        private String refundId;
        private String refundStatus;
    }

    @Data
    @com.fasterxml.jackson.databind.annotation.JsonNaming(com.fasterxml.jackson.databind.PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class TransferNotification {
        private String outBatchNo;
        private String outDetailNo;
        private String transferStatus;
    }
}
