package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.common.enums.PayState;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理后台 - 支付管理
 * 路径: /v1/admin/payments/**
 */
@RestController
@RequestMapping("/v1/admin/payments")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-支付管理", description = "支付记录与统计接口")
public class AdminPaymentController {

    private final PaymentService paymentService;

    @Operation(summary = "支付记录列表(管理)")
    @GetMapping
    public CommonResult<?> getPayments(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer state) {
        LambdaQueryWrapper<PayRecord> wrapper = new LambdaQueryWrapper<PayRecord>()
                .orderByDesc(PayRecord::getCreateTime);
        // 审计P1修复(租户隔离): 非平台管理员仅见本校支付流水——此前任何校级管理员可查看全平台资金记录
        if (!com.feige.common.security.SecurityUtils.isSuperAdmin()) {
            Long jwtSchoolId = com.feige.common.security.SecurityUtils.getCurrentSchoolId();
            wrapper.eq(PayRecord::getSchoolId, jwtSchoolId == null ? 0 : jwtSchoolId.intValue());
        }
        if (state != null) {
            wrapper.eq(PayRecord::getPayState, state);
        }
        if (keyword != null && !keyword.isEmpty()) {
            wrapper.and(w -> w.like(PayRecord::getOrderNum, keyword)
                    .or().like(PayRecord::getUserId, keyword)
                    .or().like(PayRecord::getTransactionId, keyword));
        }
        Page<PayRecord> p = paymentService.page(new Page<>(page, pageSize), wrapper);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "支付统计")
    @GetMapping("/stats")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-payment-stats")
    public CommonResult<Map<String, Object>> getPaymentStats() {
        // M7修复: 统计逻辑下沉到 Service 层，不再在 Controller 中调用 getBaseMapper()
        return CommonResult.ok(paymentService.getPaymentStats());
    }
}
