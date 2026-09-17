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
import com.feige.web.security.PublicApi;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.Objects;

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
    private final com.feige.service.domain.user.service.VirtualPaymentComplianceService virtualPaymentComplianceService;

    /**
     * P1-T1.1 + T2.2: 统一创建支付入口
     * 金额服务端为准: SECONDHAND 类型从商品表查询金额，RECHARGE/ADMIRE 类型用户指定金额(服务端校验)
     * 订单号服务端生成，客户端不可指定。
     *
     * T2.2: 虚拟商品（vip/ai_token/admire）自动路由到微信虚拟支付合规通道，
     * 实物商品（secondhand/errand/party）走普通微信JSAPI支付。
     * 铁律 — 不留双轨，虚拟商品走合规通道，普通支付路径中虚拟商品零残留。
     */
    @Operation(summary = "创建支付(统一入口, 自动路由虚拟/实物通道)")
    @PostMapping("/create")
    @com.feige.web.security.RateLimit(key = "user", limit = 5, window = 60)  // P1修复: 支付接口限流
    public CommonResult<?> createPayment(
            @Valid @RequestBody CreatePaymentRequest req,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }

        // T2.2: 按 bizType 路由到虚拟支付合规通道或普通微信支付
        String normalizedBizType = req.getBizType().toLowerCase();
        if (virtualPaymentComplianceService.isVirtual(normalizedBizType)) {
            // 虚拟商品 → 微信虚拟支付合规通道
            log.info("T2.2: 虚拟商品路由到合规通道: bizType={}", req.getBizType());
            PaymentService.VirtualPaymentResult virtualResult = paymentService.createVirtualPayment(
                    req.getAppId(), userId, req.getBizType(), req.getBizId(),
                    req.getAmount(), req.getDescription());
            return CommonResult.ok(virtualResult);
        }

        // 实物商品 → 普通微信支付（原逻辑不变）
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
    // V8-R1/C表加固(dim-offensive): 3次/300s 收紧 — 防滥用退款通道高频试探（原 3/60）
    @com.feige.web.security.RateLimit(key = "user", limit = 3, window = 300)  // P1修复: 退款接口限流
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
@PublicApi  // BUG-J修复: 与 SecurityConfig permitAll("/v1/payment/paySuccess") 保持一致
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

        if (transaction.getTradeState() != Transaction.TradeStateEnum.SUCCESS
                || transaction.getAmount() == null || transaction.getAmount().getTotal() == null) {
            log.warn("支付回调状态或金额无效: outTradeNo={}, state={}", outTradeNo, transaction.getTradeState());
            response.setStatus(400);
            return;
        }
        if (!isTrustedPaymentTransaction(transaction)) {
            log.warn("支付回调商户、应用或币种不匹配: outTradeNo={}, mchid={}, appid={}, currency={}",
                    outTradeNo, transaction.getMchid(), transaction.getAppid(),
                    transaction.getAmount().getCurrency());
            response.setStatus(400);
            return;
        }
        BigDecimal notifiedAmount = BigDecimal.valueOf(transaction.getAmount().getTotal(), 2);

        log.info("支付回调验签通过: outTradeNo={}", outTradeNo);

        paymentService.handlePaySuccess(outTradeNo, transactionId, null, notifiedAmount);

        payCallbackHelper.responseToWeixin(response);
    }

@Operation(summary = "退款成功回调(微信调用)")
@PublicApi  // BUG-J修复: 与 SecurityConfig permitAll("/v1/payment/refundSuccess") 保持一致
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
            BigDecimal notifiedRefundAmount = null;
            if (refundNotification.getAmount() != null
                    && refundNotification.getAmount().getRefund() != null) {
                if (!"CNY".equals(refundNotification.getAmount().getCurrency())) {
                    response.setStatus(400);
                    return;
                }
                notifiedRefundAmount = BigDecimal.valueOf(refundNotification.getAmount().getRefund(), 2);
            }
            if (notifiedRefundAmount != null || hasText(refundNotification.getOriginalTradeNo())) {
                paymentService.handleRefundSuccess(outRefundNo, success,
                        notifiedRefundAmount, refundNotification.getOriginalTradeNo());
            } else {
                paymentService.handleRefundSuccess(outRefundNo, success);
            }
        } else {
            log.warn("退款回调: 未找到 out_refund_no");
        }

        log.info("退款回调验签通过");
        payCallbackHelper.responseToWeixin(response);
    }

@Operation(summary = "提现回调(微信调用)")
@PublicApi  // BUG-J修复: 与 SecurityConfig permitAll("/v1/payment/transferSuccess") 保持一致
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
        if (hasText(outBatchNo) && hasText(outDetailNo)) {
            paymentService.handleTransferSuccess(outBatchNo, outDetailNo, success);
        } else {
            log.warn("提现回调缺少 out_batch_no 或 out_detail_no");
            response.setStatus(400);
            return;
        }

        log.info("提现回调验签通过");
        payCallbackHelper.responseToWeixin(response);
    }

    // ============ T2.2: 虚拟支付回调 ============

    /**
     * T2.2: 虚拟支付成功回调(微信调用)
     * 虚拟支付回调签名/格式与普通支付不同，使用独立回调端点。
     * 验签使用 PayCallbackHelper（复用 SDK NotificationParser）。
     */
@Operation(summary = "虚拟支付成功回调(微信调用)")
@PublicApi  // BUG-J修复: 与 SecurityConfig permitAll("/v1/payment/virtual/callback") 保持一致
@PostMapping("/virtual/callback")
    public void virtualPaySuccessNotify(HttpServletRequest request, HttpServletResponse response) throws Exception {
        String body = payCallbackHelper.readBody(request);

        Transaction transaction = payCallbackHelper.verifyAndParseNotification(request, body, Transaction.class);
        if (transaction == null) {
            log.warn("T2.2: 虚拟支付回调验签失败: 拒收");
            response.setStatus(401);
            return;
        }

        String outTradeNo = transaction.getOutTradeNo();
        String transactionId = transaction.getTransactionId();

        if (transaction.getTradeState() != Transaction.TradeStateEnum.SUCCESS
                || transaction.getAmount() == null || transaction.getAmount().getTotal() == null
                || !isTrustedPaymentTransaction(transaction)) {
            log.warn("虚拟支付回调元数据无效: outTradeNo={}", outTradeNo);
            response.setStatus(400);
            return;
        }

        log.info("T2.2: 虚拟支付回调验签通过: outTradeNo={}", outTradeNo);

        // 虚拟支付回调走独立的处理逻辑（handleVirtualPaySuccess）
        // orderType 从 PayRecord 中获取，无需从回调体推断
        paymentService.handleVirtualPaySuccess(outTradeNo, transactionId, null);

        payCallbackHelper.responseToWeixin(response);
    }

    private boolean isTrustedPaymentTransaction(Transaction transaction) {
        String merchantId = dynamicPayConfigManager.getMerchantId();
        String appId = dynamicPayConfigManager.getAppId();
        String currency = transaction.getAmount().getCurrency();
        return hasText(merchantId) && hasText(appId)
                && Objects.equals(merchantId, transaction.getMchid())
                && Objects.equals(appId, transaction.getAppid())
                && "CNY".equals(currency)
                && hasText(transaction.getOutTradeNo())
                && hasText(transaction.getTransactionId());
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    // ========== 请求DTO ==========

    /**
     * P1-T1.1: 统一创建支付请求
     * bizType + bizId 唯一标识业务，金额服务端为准
     * amount 仅 RECHARGE/ADMIRE 等用户指定金额类型使用
     */
    @Data
    public static class CreatePaymentRequest {
        // DIM-I18N: 高曝光支付链路校验文案 messageKey 化（ValidationMessages bundle，四语言）
        @NotBlank(message = "{payment.appid.not_blank}")
        private String appId;
        @NotBlank(message = "{payment.biz_type.not_blank}")
        private String bizType;
        /** 业务ID: 二手商品ID/赞赏目标ID等 */
        private String bizId;
        /** 金额: 仅RECHARGE/ADMIRE等用户指定金额类型使用，SECONDHAND等类型忽略此值 */
        private BigDecimal amount;
        private String description;
    }

    @Data
    public static class RefundRequest {
        @jakarta.validation.constraints.NotNull(message = "{payment.refund_amount.not_null}")
        @jakarta.validation.constraints.DecimalMin(value = "0.01", message = "{payment.refund_amount.decimal_min}")
        private BigDecimal amount;
        @NotBlank(message = "{payment.refund_order_num.not_blank}")
        private String orderNum;
    }

    @Data
    @com.fasterxml.jackson.databind.annotation.JsonNaming(com.fasterxml.jackson.databind.PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class RefundNotification {
        private String outRefundNo;
        private String refundId;
        private String refundStatus;
        private String originalTradeNo;
        private RefundAmount amount;
    }

    @Data
    public static class RefundAmount {
        private Long refund;
        private Long total;
        private String currency;
    }

    @Data
    @com.fasterxml.jackson.databind.annotation.JsonNaming(com.fasterxml.jackson.databind.PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class TransferNotification {
        private String outBatchNo;
        private String outDetailNo;
        private String transferStatus;
    }
}
