package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.errand.entity.RiderBalanceRecord;
import com.feige.service.domain.payment.service.WalletService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import com.feige.web.util.RequestAttributes;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;

/**
 * 钱包控制器 — 骑手余额/提现管理
 * 路径: /v1/wallet
 */
@Slf4j
@RestController
@RequestMapping("/v1/wallet")
@RequiredArgsConstructor
@Tag(name = "钱包", description = "骑手余额/提现/流水")
public class WalletController {

    private final WalletService walletService;

    @Operation(summary = "获取余额")
    @GetMapping("/balance")
    public CommonResult<BigDecimal> getBalance(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(walletService.getBalance(userId));
    }

    @Operation(summary = "提现")
    @PostMapping("/withdraw")
    @com.feige.web.security.RateLimit(key = "user", limit = 3, window = 3600, name = "wallet-withdraw")
    public CommonResult<RiderBalanceRecord> withdraw(
            @Valid @RequestBody WithdrawRequest req,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        BigDecimal amount = req.getAmount();
        // 修复Bug#34: 控制器层增加金额校验（防御深度）
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new com.feige.common.exception.BusinessException(com.feige.common.result.ErrorCode.VALIDATION_ERROR, "提现金额必须大于0");
        }
        // 修复Bug#35: 限制最大单次提现金额，防止大额提现风险
        if (amount.compareTo(new BigDecimal("10000")) > 0) {
            throw new com.feige.common.exception.BusinessException(com.feige.common.result.ErrorCode.VALIDATION_ERROR, "单次提现金额不能超过10000元");
        }
        // FE-003修复: 金额通过 POST body 传递，不再暴露在 URL 中
        return CommonResult.ok(walletService.withdraw(userId, amount, req.getDescription()), "提现申请成功");
    }

    @Operation(summary = "余额流水")
    @GetMapping("/records")
    public CommonResult<PageResult<RiderBalanceRecord>> getRecords(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String targetUserId,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // B3修复: 管理员可通过targetUserId查看指定骑手流水
        if (targetUserId != null && !targetUserId.isEmpty()) {
            // 安全校验: 仅管理员可查看他人流水
            var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            boolean isAdmin = auth != null && auth.getAuthorities() != null &&
                    auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
            if (!isAdmin && !targetUserId.equals(userId)) {
                return CommonResult.fail(com.feige.common.result.ErrorCode.FORBIDDEN, "无权查看他人流水");
            }
            userId = targetUserId;
        }
        Page<RiderBalanceRecord> p = walletService.pageRecords(page, pageSize, userId);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "鑾峰彇绱鏀剁泭")
    @GetMapping("/income-total")
    public CommonResult<BigDecimal> getIncomeTotal(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(walletService.getIncomeTotal(userId));
    }

    @Operation(summary = "管理员调整余额")
    @PutMapping("/adjust")
    @PreAuthorize("hasRole('ADMIN')")
    @com.feige.web.security.RateLimit(key = "user", limit = 5, window = 300, name = "wallet-adjust")
    public CommonResult<Void> adjustBalance(
            @RequestParam String targetUserId,
            @RequestParam BigDecimal amount,
            @RequestParam(required = false) String description,
            HttpServletRequest request) {
        String operatorId = (String) request.getAttribute("userId");
        walletService.adjustBalance(targetUserId, amount, description, operatorId);
        return CommonResult.ok();
    }

    // ============ 任务#19: 收益排行 ============

    @Operation(summary = "骑手收益排行榜")
    @GetMapping("/profit-ranking")
    public CommonResult<PageResult<com.feige.service.domain.errand.entity.ErrandRider>> profitRanking(
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            HttpServletRequest request) {
        // Bug修复: schoolId从JWT校验，防止跨校数据访问
        Object jwtSchoolId = request.getAttribute("schoolId");
        Integer currentSchoolId = RequestAttributes.schoolIdInt(jwtSchoolId);
        if (currentSchoolId != null && schoolId != null && !schoolId.equals(currentSchoolId)) {
            return CommonResult.fail(com.feige.common.result.ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
        }
        if (currentSchoolId != null) schoolId = currentSchoolId;
        var result = walletService.getProfitRanking(schoolId, page, pageSize);
        return CommonResult.ok(PageResult.from(result));
    }

    // ============ 请求DTO ============

    /**
     * FE-003修复: 提现请求 DTO — 金额通过 POST body 传递，不暴露在 URL 中
     */
    @Data
    public static class WithdrawRequest {
        // DIM-I18N: 高曝光提现链路校验文案 messageKey 化（ValidationMessages bundle，四语言）
        @NotNull(message = "{wallet.withdraw_amount.not_null}")
        @DecimalMin(value = "0.01", message = "{wallet.withdraw_amount.decimal_min}")
        private BigDecimal amount;
        private String description;
    }
}
