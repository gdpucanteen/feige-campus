package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.service.domain.operation.service.AdminAuditRecorder;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.math.BigDecimal;
import java.math.RoundingMode;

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
    // P2: 结算模式切换（平台代持/微信分账/电商收付通）
    private final com.feige.service.domain.payment.service.SecondhandSettlementService settlementService;

    /** 审计P1-18修复: 资金级操作落库审计（required=false 保持既有构造器/单测兼容） */
    @Autowired(required = false)
    private AdminAuditRecorder auditRecorder;

    @Operation(summary = "当前结算模式")
    @GetMapping("/settlement-mode")
    public CommonResult<String> getSettlementMode() {
        return CommonResult.ok(settlementService.getMode());
    }

    @Operation(summary = "切换结算模式(PLATFORM_ESCROW/PROFIT_SHARING/ECOMMERCE_PAY)")
    @PutMapping("/settlement-mode")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-settlement-mode")
    public CommonResult<String> setSettlementMode(@RequestParam String mode) {
        // 审计P1修复: 结算模式是全平台资金级开关且切换影响在途担保订单——仅平台管理员可操作并强制落审计
        if (!com.feige.common.security.SecurityUtils.isSuperAdmin()) {
            return CommonResult.fail(ErrorCode.FORBIDDEN, "结算模式切换仅平台管理员可操作");
        }
        String oldMode = settlementService.getMode();
        settlementService.setMode(mode);
        if (auditRecorder != null) {
            auditRecorder.record(com.feige.common.security.SecurityUtils.getCurrentUserId(), 0,
                    AdminAuditRecorder.KIND_SETTLEMENT_MODE, "global",
                    "settlementMode: " + oldMode + " -> " + mode, "admin-set-settlement-mode");
        }
        return CommonResult.ok(settlementService.getMode(), "结算模式已切换");
    }

    /**
     * 管理后台二手商品列表 — 全状态分页
     * status: -1=全部, 0=在售, 1=已预订, 2=已售, 3=已下架
     * DIM-A1: pageSize 为标准分页参数名，size 为历史兼容别名，同时传入时 pageSize 优先
     */
    @Operation(summary = "二手商品列表(管理-全状态)")
    @GetMapping
    public CommonResult<PageResult<Secondhand>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(defaultValue = "-1") int status,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String orderKind,
            @RequestParam(required = false) Integer schoolId
    ) {
        int effectiveSize = pageSize != null ? pageSize : size;
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        // P0-9修复: 不硬编码 orderState=0，管理员可见所有状态
        if (status >= 0) {
            wrapper.eq(Secondhand::getOrderState, status);
        }
        // 审计P1修复(租户隔离): 非平台管理员强制本校——请求参数 schoolId 仅平台管理员可指定
        if (!com.feige.common.security.SecurityUtils.isSuperAdmin()) {
            Long jwtSchoolId = com.feige.common.security.SecurityUtils.getCurrentSchoolId();
            wrapper.eq(Secondhand::getSchoolId, jwtSchoolId == null ? 0 : jwtSchoolId.intValue());
        } else if (schoolId != null && schoolId > 0) {
            wrapper.eq(Secondhand::getSchoolId, schoolId);
        }
        if (keyword != null && !keyword.isBlank()) {
            wrapper.like(Secondhand::getOrderTitle, keyword);
        }
        if (orderKind != null && !orderKind.isBlank()) {
            wrapper.eq(Secondhand::getOrderKind, orderKind);
        }
        wrapper.orderByDesc(Secondhand::getCreateTime);
        Page<Secondhand> p = secondhandService.page(new Page<>(page, effectiveSize), wrapper);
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
        // 审计P1修复(租户隔离+审计): 先取单校验本校归属；对在途担保单(escrow=0/3/4)禁止强制改状态
        // ——此前可直接把托管中订单打回在售，制造"一物双卖+资金错位"（审计P2-3）
        Secondhand item = secondhandService.getById(id);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "二手商品不存在");
        }
        if (!com.feige.common.security.SecurityUtils.isSuperAdmin()) {
            Long jwtSchoolId = com.feige.common.security.SecurityUtils.getCurrentSchoolId();
            if (item.getSchoolId() != null && jwtSchoolId != null
                    && item.getSchoolId() != jwtSchoolId.intValue()) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作其他学校的商品");
            }
        }
        Integer escrow = item.getEscrowState();
        if (status == 0 && escrow != null && (escrow == 0 || escrow == 3 || escrow == 4)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "该商品存在在途担保资金，请先完成仲裁放款/退款后再操作上架");
        }
        // SEC修复: 移除 getById read-modify-write 竞态窗口，直接 CAS 更新
        int affected = secondhandService.getBaseMapper().update(null,
                new LambdaUpdateWrapper<Secondhand>()
                        .eq(Secondhand::getId, id)
                        .set(Secondhand::getOrderState, status)
                        .set(Secondhand::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "二手商品不存在");
        }
        if (auditRecorder != null) {
            auditRecorder.record(com.feige.common.security.SecurityUtils.getCurrentUserId(),
                    item.getSchoolId() == null ? 0 : item.getSchoolId(),
                    AdminAuditRecorder.KIND_SECONDHAND, id,
                    "orderState: " + item.getOrderState() + " -> " + status, "admin-force-status");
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

    /**
     * 管理端真删除二手商品（软删 + 清理 ES 索引）
     * 在途担保交易（escrowState 0/3/4）拒绝删除。
     */
    @Operation(summary = "删除商品(管理)", description = "软删并清理ES索引；在途担保交易(托管中/退款中/纠纷中)拒绝删除")
    @DeleteMapping("/{id}")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-secondhand-delete")
    public CommonResult<Void> delete(@PathVariable String id) {
        secondhandService.adminDeleteItem(id, com.feige.common.security.SecurityUtils.getCurrentUserId());
        return CommonResult.ok(null, "已删除");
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

        // Aggregate monetary metrics in SQL. Loading every transaction into the
        // application made the dashboard O(n) in heap and converted currency
        // through double, which is both slow and lossy at scale.
        QueryWrapper<Secondhand> summaryWrapper = new QueryWrapper<>();
        if (schoolId != null && schoolId > 0) summaryWrapper.eq("school_id", schoolId);
        summaryWrapper.select(
                "COALESCE(SUM(CASE WHEN escrow_state = 1 THEN order_cost ELSE 0 END), 0) AS gmv",
                "SUM(CASE WHEN escrow_state = 1 THEN 1 ELSE 0 END) AS total_deals",
                "COALESCE(SUM(CASE WHEN escrow_state = 0 THEN order_cost ELSE 0 END), 0) AS escrow_amount",
                "SUM(CASE WHEN escrow_state = 0 THEN 1 ELSE 0 END) AS escrow_count",
                "SUM(CASE WHEN escrow_state = 3 THEN 1 ELSE 0 END) AS refund_pending");
        java.util.Map<String, Object> summary = secondhandService.getBaseMapper().selectMaps(summaryWrapper)
                .stream().findFirst().orElse(java.util.Collections.emptyMap());

        BigDecimal gmv = decimalMetric(metric(summary, "gmv"));
        BigDecimal escrowAmount = decimalMetric(metric(summary, "escrow_amount"));
        long totalDeals = longMetric(metric(summary, "total_deals"));
        long escrowCount = longMetric(metric(summary, "escrow_count"));
        long refundPending = longMetric(metric(summary, "refund_pending"));
        BigDecimal disputeRate = totalDeals > 0
                ? BigDecimal.valueOf(refundPending).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(totalDeals), 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        java.util.Map<String, Object> stats = new java.util.LinkedHashMap<>();
        stats.put("todayPublished", todayPublished);
        stats.put("weekPublished", weekPublished);
        stats.put("totalDeals", totalDeals);
        stats.put("gmv", gmv.setScale(2, RoundingMode.HALF_UP));
        stats.put("escrowAmount", escrowAmount.setScale(2, RoundingMode.HALF_UP));
        // Preserve the historical JSON shape (an integer count) while keeping
        // the internal aggregate type wide enough for database results.
        stats.put("escrowCount", Math.toIntExact(escrowCount));
        stats.put("refundPending", refundPending);
        stats.put("disputeRate", disputeRate);
        return CommonResult.ok(stats);
    }

    private static BigDecimal decimalMetric(Object value) {
        if (value instanceof BigDecimal decimal) return decimal;
        if (value instanceof Number number) {
            try { return new BigDecimal(number.toString()); } catch (NumberFormatException ignored) { }
        }
        if (value != null) {
            try { return new BigDecimal(value.toString()); } catch (NumberFormatException ignored) { }
        }
        return BigDecimal.ZERO;
    }

    private static Object metric(java.util.Map<String, Object> summary, String name) {
        Object direct = summary.get(name);
        if (direct != null) return direct;
        return summary.entrySet().stream()
                .filter(entry -> name.equalsIgnoreCase(entry.getKey()))
                .map(java.util.Map.Entry::getValue)
                .findFirst().orElse(null);
    }

    private static long longMetric(Object value) {
        if (value instanceof Number number) return number.longValue();
        if (value != null) {
            try { return Long.parseLong(value.toString()); } catch (NumberFormatException ignored) { }
        }
        return 0L;
    }

    // ==================== P2: 纠纷仲裁工作台 ====================

    @Operation(summary = "P2: 仲裁列表-退款申请中商品")
    @GetMapping("/arbitration")
    public CommonResult<PageResult<Secondhand>> arbitrationList(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(required = false) Integer schoolId
    ) {
        // DIM-A1: pageSize 为标准分页参数名，size 为历史兼容别名，同时传入时 pageSize 优先
        int effectiveSize = pageSize != null ? pageSize : size;
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        wrapper.in(Secondhand::getEscrowState, 3, 4);
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(Secondhand::getSchoolId, schoolId);
        }
        wrapper.orderByDesc(Secondhand::getAppealTime);
        Page<Secondhand> p = secondhandService.page(new Page<>(page, effectiveSize), wrapper);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "P2: 强制放款给卖家")
    @PutMapping("/arbitration/{id}/release")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-secondhand-force-release")
    public CommonResult<Void> forceRelease(@PathVariable String id) {
        // 审计P1修复(租户隔离): 资金级裁决仅本校（平台管理员放行）
        Secondhand item = secondhandService.getById(id);
        CommonResult<Void> denied = ensureSameSchool(item);
        if (denied != null) {
            return denied;
        }
        // E2-1修复: 资金级裁决透传操作者 — service 落 operator 定责日志
        secondhandService.adminForceRelease(id, com.feige.common.security.SecurityUtils.getCurrentUserId());
        if (auditRecorder != null && item != null) {
            auditRecorder.record(com.feige.common.security.SecurityUtils.getCurrentUserId(),
                    item.getSchoolId() == null ? 0 : item.getSchoolId(),
                    AdminAuditRecorder.KIND_SECONDHAND, id,
                    "escrow force-release to seller, amount=" + item.getOrderCost(), "admin-force-release");
        }
        return CommonResult.ok(null, "已强制放款给卖家");
    }

    @Operation(summary = "P2: 强制退款给买家")
    @PutMapping("/arbitration/{id}/refund")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-secondhand-force-refund")
    public CommonResult<Void> forceRefund(@PathVariable String id) {
        // 审计P1修复(租户隔离): 资金级裁决仅本校（平台管理员放行）
        Secondhand item = secondhandService.getById(id);
        CommonResult<Void> denied = ensureSameSchool(item);
        if (denied != null) {
            return denied;
        }
        // E2-1修复: 资金级裁决透传操作者 — service 落 operator 定责日志
        secondhandService.adminForceRefund(id, com.feige.common.security.SecurityUtils.getCurrentUserId());
        if (auditRecorder != null && item != null) {
            auditRecorder.record(com.feige.common.security.SecurityUtils.getCurrentUserId(),
                    item.getSchoolId() == null ? 0 : item.getSchoolId(),
                    AdminAuditRecorder.KIND_SECONDHAND, id,
                    "escrow force-refund to buyer, amount=" + item.getOrderCost(), "admin-force-refund");
        }
        return CommonResult.ok(null, "已强制退款给买家");
    }

    /** 审计P1修复: 非平台管理员仅能裁决本校商品（null/0 学校视为平台侧） */
    private CommonResult<Void> ensureSameSchool(Secondhand item) {
        if (item == null) {
            return CommonResult.fail(ErrorCode.NOT_FOUND, "二手商品不存在");
        }
        if (com.feige.common.security.SecurityUtils.isSuperAdmin()) {
            return null;
        }
        Long jwtSchoolId = com.feige.common.security.SecurityUtils.getCurrentSchoolId();
        if (item.getSchoolId() != null && item.getSchoolId() > 0
                && jwtSchoolId != null && item.getSchoolId() != jwtSchoolId.intValue()) {
            return CommonResult.fail(ErrorCode.FORBIDDEN, "无权操作其他学校的商品");
        }
        return null;
    }
}
