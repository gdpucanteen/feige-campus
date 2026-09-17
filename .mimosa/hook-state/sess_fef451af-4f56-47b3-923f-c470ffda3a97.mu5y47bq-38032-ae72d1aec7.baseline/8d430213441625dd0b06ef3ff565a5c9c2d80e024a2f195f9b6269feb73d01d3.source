package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.service.AdmireService;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;

/**
 * 点赞/赞赏控制器
 *
 * P1-T1.7: 新增打赏（赞赏）接口，资金结算到作者用户钱包
 * 打赏流程: 用户调用 /tip 创建支付订单(bizType=ADMIRE) → 微信支付 → 回调履约结算到作者钱包
 */
@Slf4j
@RestController
@RequestMapping("/v1/admire")
@RequiredArgsConstructor
@Tag(name = "点赞管理", description = "点赞/点踩/打赏/查询状态")
public class AdmireController {

    private final AdmireService admireService;
    private final PaymentService paymentService;

    @Operation(summary = "点赞/取消点赞")
    @PostMapping("/like")
    @RateLimit(key = "user", limit = 30, window = 60, name = "admire-like")
    public CommonResult<Void> like(
            @RequestParam String targetId,
            @RequestParam(defaultValue = "1") int isContent,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        admireService.toggleLike(targetId, userId, isContent);
        return CommonResult.ok();
    }

    @Operation(summary = "点踩/取消点踩")
    @PostMapping("/dislike")
    @RateLimit(key = "user", limit = 30, window = 60, name = "admire-dislike")
    public CommonResult<Void> dislike(
            @RequestParam String targetId,
            @RequestParam(defaultValue = "1") int isContent,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        admireService.toggleDislike(targetId, userId, isContent);
        return CommonResult.ok();
    }

    @Operation(summary = "检查点赞状态")
    @GetMapping("/check")
    public CommonResult<Boolean> check(
            @RequestParam String targetId,
            @RequestParam(defaultValue = "1") int isContent,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(admireService.isLiked(targetId, userId, isContent));
    }

    /**
     * P1-T1.7: 打赏作者（创建赞赏支付订单）
     * 流程: 用户指定打赏金额 → 创建微信支付订单(bizType=ADMIRE, bizId=作者ID) → 支付成功回调结算到作者钱包
     *
     * @param req 打赏请求: targetId=内容ID, authorId=作者ID, amount=打赏金额, appId=小程序appId
     */
    @Operation(summary = "打赏作者(创建赞赏支付)")
    @PostMapping("/tip")
    @RateLimit(key = "user", limit = 10, window = 3600, name = "admire-tip")
    public CommonResult<PaymentService.PaymentResult> tip(
            @Valid @RequestBody TipRequest req,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }

        // 不能给自己打赏
        if (userId.equals(req.getAuthorId())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "不能给自己打赏");
        }

        // 创建赞赏支付订单，bizId=authorId 用于回调时结算到作者钱包
        PaymentService.PaymentResult result = paymentService.createPayment(
                req.getAppId(), userId, "ADMIRE", req.getAuthorId(),
                req.getAmount(), "打赏作者(内容: " + req.getTargetId() + ")");

        log.info("打赏订单创建: fromUserId={}, toAuthorId={}, targetId={}, amount={}",
                userId, req.getAuthorId(), req.getTargetId(), req.getAmount());
        return CommonResult.ok(result, "打赏订单创建成功");
    }

    // ============ 请求DTO ============

    @Data
    public static class TipRequest {
        // DIM-I18N: 高曝光打赏链路校验文案 messageKey 化（ValidationMessages bundle，四语言）
        @NotBlank(message = "{admire.app_id.not_blank}")
        private String appId;
        @NotBlank(message = "{admire.target_id.not_blank}")
        private String targetId;
        @NotBlank(message = "{admire.author_id.not_blank}")
        private String authorId;
        @NotNull(message = "{admire.amount.not_null}")
        @DecimalMin(value = "0.01", message = "{admire.amount.decimal_min}")
        private BigDecimal amount;
    }
}
