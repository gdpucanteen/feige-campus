package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.service.SecondhandService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;

/**
 * P0-9修复: 管理后台 - 二手交易管理
 * 路径: /v1/admin/secondhand/**
 *
 * 修复内容:
 * 1. 全状态分页查询（不硬编码 orderState=0，管理员可见所有状态）
 * 2. 强制下架/上架（不校验 publisherId，管理员可操作任意商品）
 * 3. 表格列使用正确字段名 readNum（非 viewCount）
 */
@RestController
@RequestMapping("/v1/admin/secondhand")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-二手交易管理", description = "二手商品全状态管理接口")
public class AdminSecondhandController {

    private final SecondhandService secondhandService;

    /**
     * 管理后台二手商品列表 — 全状态分页
     * status: -1=全部, 0=在售, 1=已预订, 2=已售, 3=已下架
     */
    @Operation(summary = "二手商品列表(管理-全状态)")
    @GetMapping
    public CommonResult<PageResult<Secondhand>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(defaultValue = "-1") int status,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String orderKind,
            @RequestParam(required = false) Integer schoolId
    ) {
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        // P0-9修复: 不硬编码 orderState=0，管理员可见所有状态
        if (status >= 0) {
            wrapper.eq(Secondhand::getOrderState, status);
        }
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(Secondhand::getSchoolId, schoolId);
        }
        if (keyword != null && !keyword.isBlank()) {
            wrapper.like(Secondhand::getOrderTitle, keyword);
        }
        if (orderKind != null && !orderKind.isBlank()) {
            wrapper.eq(Secondhand::getOrderKind, orderKind);
        }
        wrapper.orderByDesc(Secondhand::getCreateTime);
        Page<Secondhand> p = secondhandService.page(new Page<>(page, size), wrapper);
        return CommonResult.ok(PageResult.from(p));
    }

    /**
     * P0-9修复: 管理员强制下架/上架 — 不校验 publisherId
     */
    @Operation(summary = "强制下架/上架商品")
    @PutMapping("/{id}/status")
    public CommonResult<Void> updateStatus(
            @PathVariable String id,
            @RequestParam int status
    ) {
        // 合法状态校验
        if (status < 0 || status > 3) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "无效状态码: " + status);
        }
        Secondhand item = secondhandService.getById(id);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "二手商品不存在");
        }
        // CAS原子更新 — 管理员不校验 publisherId
        int affected = secondhandService.getBaseMapper().update(null,
                new LambdaUpdateWrapper<Secondhand>()
                        .eq(Secondhand::getId, id)
                        .set(Secondhand::getOrderState, status)
                        .set(Secondhand::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "状态更新失败，请重试");
        }
        return CommonResult.ok(null, "操作成功");
    }

    /**
     * 管理员查看商品详情 — 含买卖双方与资金状态
     */
    @Operation(summary = "商品详情(管理)")
    @GetMapping("/{id}")
    public CommonResult<Secondhand> detail(@PathVariable String id) {
        return CommonResult.ok(secondhandService.getSecondhandDetail(id));
    }

    // ==================== P2: 运营看板 ====================

    @Operation(summary = "P3: 在途资金监控")
    @GetMapping("/escrow-fund")
    public CommonResult<java.util.Map<String, Object>> escrowFundSummary() {
        return CommonResult.ok(secondhandService.getEscrowFundSummary());
    }

    @Operation(summary = "P2: 运营看板-数据概览")
    @GetMapping("/dashboard")
    public CommonResult<java.util.Map<String, Object>> dashboard(
            @RequestParam(required = false) Integer schoolId
    ) {
        LocalDateTime todayStart = LocalDateTime.now().toLocalDate().atStartOfDay();
        LocalDateTime weekStart = todayStart.minusDays(7);

        LambdaQueryWrapper<Secondhand> todayWrapper = new LambdaQueryWrapper<>();
        if (schoolId != null && schoolId > 0) todayWrapper.eq(Secondhand::getSchoolId, schoolId);
        todayWrapper.ge(Secondhand::getCreateTime, todayStart);
        long todayPublished = secondhandService.count(todayWrapper);

        LambdaQueryWrapper<Secondhand> weekWrapper = new LambdaQueryWrapper<>();
        if (schoolId != null && schoolId > 0) weekWrapper.eq(Secondhand::getSchoolId, schoolId);
        weekWrapper.ge(Secondhand::getCreateTime, weekStart);
        long weekPublished = secondhandService.count(weekWrapper);

        LambdaQueryWrapper<Secondhand> dealtWrapper = new LambdaQueryWrapper<>();
        if (schoolId != null && schoolId > 0) dealtWrapper.eq(Secondhand::getSchoolId, schoolId);
        dealtWrapper.eq(Secondhand::getEscrowState, 1);
        java.util.List<Secondhand> dealtItems = secondhandService.list(dealtWrapper);
        double gmv = dealtItems.stream()
                .mapToDouble(i -> i.getOrderCost() != null ? i.getOrderCost().doubleValue() : 0)
                .sum();

        LambdaQueryWrapper<Secondhand> escrowWrapper = new LambdaQueryWrapper<>();
        if (schoolId != null && schoolId > 0) escrowWrapper.eq(Secondhand::getSchoolId, schoolId);
        escrowWrapper.eq(Secondhand::getEscrowState, 0);
        java.util.List<Secondhand> escrowItems = secondhandService.list(escrowWrapper);
        double escrowAmount = escrowItems.stream()
                .mapToDouble(i -> i.getOrderCost() != null ? i.getOrderCost().doubleValue() : 0)
                .sum();

        LambdaQueryWrapper<Secondhand> refundWrapper = new LambdaQueryWrapper<>();
        if (schoolId != null && schoolId > 0) refundWrapper.eq(Secondhand::getSchoolId, schoolId);
        refundWrapper.eq(Secondhand::getEscrowState, 3);
        long refundPending = secondhandService.count(refundWrapper);

        long totalDeals = dealtItems.size();
        double disputeRate = totalDeals > 0 ? (double) refundPending / totalDeals * 100 : 0;

        java.util.Map<String, Object> stats = new java.util.LinkedHashMap<>();
        stats.put("todayPublished", todayPublished);
        stats.put("weekPublished", weekPublished);
        stats.put("totalDeals", totalDeals);
        stats.put("gmv", Math.round(gmv * 100) / 100.0);
        stats.put("escrowAmount", Math.round(escrowAmount * 100) / 100.0);
        stats.put("escrowCount", escrowItems.size());
        stats.put("refundPending", refundPending);
        stats.put("disputeRate", Math.round(disputeRate * 100) / 100.0);
        return CommonResult.ok(stats);
    }

    // ==================== P2: 纠纷仲裁工作台 ====================

    @Operation(summary = "P2: 仲裁列表-退款申请中商品")
    @GetMapping("/arbitration")
    public CommonResult<PageResult<Secondhand>> arbitrationList(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Integer schoolId
    ) {
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        wrapper.in(Secondhand::getEscrowState, 3, 4);
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(Secondhand::getSchoolId, schoolId);
        }
        wrapper.orderByDesc(Secondhand::getAppealTime);
        Page<Secondhand> p = secondhandService.page(new Page<>(page, size), wrapper);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "P2: 强制放款给卖家")
    @PutMapping("/arbitration/{id}/release")
    public CommonResult<Void> forceRelease(@PathVariable String id) {
        secondhandService.adminForceRelease(id);
        return CommonResult.ok(null, "已强制放款给卖家");
    }

    @Operation(summary = "P2: 强制退款给买家")
    @PutMapping("/arbitration/{id}/refund")
    public CommonResult<Void> forceRefund(@PathVariable String id) {
        secondhandService.adminForceRefund(id);
        return CommonResult.ok(null, "已强制退款给买家");
    }
}
