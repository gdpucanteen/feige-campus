package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.errand.entity.RiderBalanceRecord;
import com.feige.service.domain.payment.service.WalletService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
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
            @RequestParam BigDecimal amount,
            @RequestParam(required = false) String description,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // 修复Bug#34: 控制器层增加金额校验（防御深度）
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new com.feige.common.exception.BusinessException(com.feige.common.result.ErrorCode.VALIDATION_ERROR, "提现金额必须大于0");
        }
        // 修复Bug#35: 限制最大单次提现金额，防止大额提现风险
        if (amount.compareTo(new BigDecimal("10000")) > 0) {
            throw new com.feige.common.exception.BusinessException(com.feige.common.result.ErrorCode.VALIDATION_ERROR, "单次提现金额不能超过10000元");
        }
        return CommonResult.ok(walletService.withdraw(userId, amount, description), "提现申请成功");
    }

    @Operation(summary = "余额流水")
    @GetMapping("/records")
    public CommonResult<PageResult<RiderBalanceRecord>> getRecords(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Page<RiderBalanceRecord> p = walletService.pageRecords(page, pageSize, userId);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "管理员调整余额")
    @PutMapping("/adjust")
    @PreAuthorize("hasRole('ADMIN')")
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
        if (jwtSchoolId != null && schoolId != null && schoolId != ((Number) jwtSchoolId).intValue()) {
            return CommonResult.fail(com.feige.common.result.ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
        }
        var result = walletService.getProfitRanking(schoolId, page, pageSize);
        return CommonResult.ok(PageResult.from(result));
    }
}
