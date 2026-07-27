package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.common.enums.PayState;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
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
    public CommonResult<Map<String, Object>> getPaymentStats() {
        Map<String, Object> stats = new HashMap<>();
        LocalDateTime todayStart = LocalDate.now().atStartOfDay();
        LocalDateTime todayEnd = todayStart.plusDays(1);
        LocalDateTime monthStart = LocalDate.now().withDayOfMonth(1).atStartOfDay();

        // 性能优化: 使用SQL聚合查询替代全表拉取+内存stream

        // 今日收入 — SUM聚合
        List<Map<String, Object>> todayIncomeRows = paymentService.getBaseMapper().selectMaps(
                new QueryWrapper<PayRecord>()
                        .select("COALESCE(SUM(amount), 0) as total")
                        .eq("pay_state", PayState.PAID.getCode())
                        .ge("create_time", todayStart)
                        .lt("create_time", todayEnd));
        double todayIncome = todayIncomeRows.isEmpty() || todayIncomeRows.get(0).get("total") == null
                ? 0 : ((Number) todayIncomeRows.get(0).get("total")).doubleValue();
        stats.put("todayIncome", Math.round(todayIncome * 100) / 100.0);

        // 今日退款 — SUM聚合
        List<Map<String, Object>> todayRefundRows = paymentService.getBaseMapper().selectMaps(
                new QueryWrapper<PayRecord>()
                        .select("COALESCE(SUM(refund_amount), 0) as total")
                        .isNotNull("refund_amount")
                        .gt("refund_amount", 0)
                        .ge("update_time", todayStart)
                        .lt("update_time", todayEnd));
        double todayExpense = todayRefundRows.isEmpty() || todayRefundRows.get(0).get("total") == null
                ? 0 : ((Number) todayRefundRows.get(0).get("total")).doubleValue();
        stats.put("todayExpense", Math.round(todayExpense * 100) / 100.0);

        // 待处理退款数 — COUNT
        long pendingRefunds = paymentService.count(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getPayState, PayState.REFUNDING.getCode()));
        stats.put("pendingRefunds", pendingRefunds);

        // 本月总收入 — SUM聚合
        List<Map<String, Object>> monthRows = paymentService.getBaseMapper().selectMaps(
                new QueryWrapper<PayRecord>()
                        .select("COALESCE(SUM(amount), 0) as total")
                        .eq("pay_state", PayState.PAID.getCode())
                        .ge("create_time", monthStart));
        double monthTotal = monthRows.isEmpty() || monthRows.get(0).get("total") == null
                ? 0 : ((Number) monthRows.get(0).get("total")).doubleValue();
        stats.put("monthTotal", Math.round(monthTotal * 100) / 100.0);

        return CommonResult.ok(stats);
    }
}
