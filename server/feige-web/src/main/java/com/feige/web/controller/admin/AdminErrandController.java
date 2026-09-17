package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.enums.ErrandOrderState;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * 管理后台 - 跑腿订单管理
 * 路径: /v1/admin/errands/**
 * B8修复: 补全管理操作接口（状态修改/分配骑手/取消订单）
 * A-2/A-6修复: CAS原子更新 + @PreAuthorize("hasRole('ADMIN')")
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin/errands")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-跑腿管理", description = "跑腿订单列表/状态修改/分配骑手")
public class AdminErrandController {

    private final ErrandOrderService errandOrderService;

    /** 管理员可设置的合法订单状态白名单 */
    private static final Set<Integer> VALID_STATES = Set.of(
            ErrandOrderState.PENDING.getCode(),      // 0
            ErrandOrderState.PAID.getCode(),         // 1
            ErrandOrderState.ACCEPTED.getCode(),     // 2
            ErrandOrderState.FINISHED.getCode(),    // 5
            ErrandOrderState.APPEALING.getCode(),   // 7
            ErrandOrderState.CANCELLED.getCode()    // 10
    );

    @Operation(summary = "跑腿订单列表(管理)")
    @GetMapping
    public CommonResult<PageResult<ErrandOrder>> getErrands(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer state) {
        LambdaQueryWrapper<ErrandOrder> wrapper = new LambdaQueryWrapper<ErrandOrder>()
                .orderByDesc(ErrandOrder::getCreateTime);
        if (state != null) {
            wrapper.eq(ErrandOrder::getOrderState, state);
        }
        if (keyword != null && !keyword.isEmpty()) {
            wrapper.and(w -> w.like(ErrandOrder::getOrderTitle, keyword)
                    .or().like(ErrandOrder::getOrderContent, keyword)
                    .or().like(ErrandOrder::getId, keyword));
        }
        Page<ErrandOrder> p = errandOrderService.page(new Page<>(page, pageSize), wrapper);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "修改跑腿订单状态(管理)")
    @PutMapping("/{id}/state")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-errand-state")
    public CommonResult<Void> updateOrderState(
            @PathVariable String id,
            @RequestParam int state) {
        // A-2修复: 校验state合法性，防止传入非法状态值
        if (!VALID_STATES.contains(state)) {
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "订单状态不合法: " + state);
        }
        // A-2修复: CAS原子更新，不允许修改已取消的订单
        // P0配套修复(审计V9-R0-4): FINISHED 为终态禁止回退——回退(如 5→2)会重开"再次确认完成→
        // 骑手再次入账"路径；骑手收入已按订单幂等，但履约事实不应被管理端改写，完成后争议一律走申诉仲裁
        boolean success = errandOrderService.update(
                new LambdaUpdateWrapper<ErrandOrder>()
                        .eq(ErrandOrder::getId, id)
                        .ne(ErrandOrder::getOrderState, ErrandOrderState.CANCELLED.getCode())
                        .ne(ErrandOrder::getOrderState, ErrandOrderState.FINISHED.getCode())
                        .set(ErrandOrder::getOrderState, state)
                        .set(ErrandOrder::getUpdateTime, LocalDateTime.now())
        );
        if (!success) {
            return CommonResult.fail(ErrorCode.NOT_FOUND, "订单不存在或已取消/已完成，无法修改状态");
        }
        log.info("管理员修改跑腿订单状态: id={}, state={}", id, state);
        return CommonResult.ok(null, "状态已更新");
    }

    @Operation(summary = "分配骑手(管理)")
    @PutMapping("/{id}/assign")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-errand-assign")
    public CommonResult<Void> assignRider(
            @PathVariable String id,
            @RequestParam String riderId) {
        // A-2修复: CAS原子更新，只有待接单状态(PENDING=0)才能分配骑手，分配后变为已接单(ACCEPTED=2)
        // 与 ErrandOrderServiceImpl.acceptErrand/assignRider 保持一致
        boolean success = errandOrderService.update(
                new LambdaUpdateWrapper<ErrandOrder>()
                        .eq(ErrandOrder::getId, id)
                        .eq(ErrandOrder::getOrderState, ErrandOrderState.PENDING.getCode())
                        .set(ErrandOrder::getApplicantId, riderId)
                        .set(ErrandOrder::getOrderState, ErrandOrderState.ACCEPTED.getCode())
                        .set(ErrandOrder::getStartTime, LocalDateTime.now())
                        .set(ErrandOrder::getUpdateTime, LocalDateTime.now())
        );
        if (!success) {
            return CommonResult.fail(ErrorCode.NOT_FOUND, "订单不存在或已被接单，无法分配骑手");
        }
        log.info("管理员分配骑手: id={}, riderId={}", id, riderId);
        return CommonResult.ok(null, "已分配骑手");
    }

    @Operation(summary = "申诉仲裁(管理) — 客服判责: finish=继续履行并结算骑手 / refund=取消并原路退款")
    @PutMapping("/{id}/arbitrate")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-errand-arbitrate")
    public CommonResult<Void> arbitrate(
            @PathVariable String id,
            @RequestParam String result,
            @RequestParam(required = false) String remark,
            HttpServletRequest request) {
        boolean refund;
        if ("refund".equalsIgnoreCase(result)) {
            refund = true;
        } else if ("finish".equalsIgnoreCase(result)) {
            refund = false;
        } else {
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "result 仅支持 finish(继续履行) 或 refund(取消退款)");
        }
        String operatorId = String.valueOf(request.getAttribute("userId"));
        boolean success = errandOrderService.arbitrateErrand(id, refund, operatorId, remark);
        if (!success) {
            return CommonResult.fail(ErrorCode.NOT_FOUND, "订单不存在或状态已变更，无法仲裁");
        }
        log.info("管理员申诉仲裁: id={}, result={}, operator={}, remark={}", id, result, operatorId, remark);
        return CommonResult.ok(null, refund ? "已判取消退款" : "已判继续履行");
    }

    @Operation(summary = "取消跑腿订单(管理)")
    @PutMapping("/{id}/cancel")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-errand-cancel")
    public CommonResult<Void> cancelOrder(@PathVariable String id, HttpServletRequest request) {
        // V4-R1-1修复: 不再做裸 UPDATE（原 ne(CANCELLED) 可把 APPEALING(7)/FINISHED(5)/EXCEPTION(99)
        // 无差别打成 CANCELLED 且不退款不通知，仲裁案被永久吞掉）— 收敛到 ErrandOrderService.adminCancelErrand:
        // a) APPEALING 显式拒绝（"申诉处理中，请先仲裁"，唯一出口是 /arbitrate 裁决）；
        // b) 其余可取消状态(PENDING/PAID/ACCEPTED)复用与用户取消相同的退款语义（通知骑手 + 已支付单 afterCommit 原路退款）。
        // 状态冲突/不存在以 BusinessException 传播，由 GlobalExceptionHandler 统一映射
        String operatorId = String.valueOf(request.getAttribute("userId"));
        errandOrderService.adminCancelErrand(id, operatorId);
        log.info("管理员取消跑腿订单: id={}, operator={}", id, operatorId);
        return CommonResult.ok(null, "已取消");
    }

    @Operation(summary = "删除跑腿订单(管理)")
    @DeleteMapping("/{id}")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-errand-delete")
    public CommonResult<Void> deleteErrand(@PathVariable String id) {
        // A-7修复: CAS原子删除（逻辑删除），只有已取消状态才能删除
        boolean success = errandOrderService.remove(
                new LambdaQueryWrapper<ErrandOrder>()
                        .eq(ErrandOrder::getId, id)
                        .eq(ErrandOrder::getOrderState, ErrandOrderState.CANCELLED.getCode())
        );
        if (!success) {
            return CommonResult.fail(ErrorCode.NOT_FOUND, "订单不存在或状态不允许删除");
        }
        log.info("管理员删除跑腿订单: id={}", id);
        return CommonResult.ok(null, "已删除");
    }
}
