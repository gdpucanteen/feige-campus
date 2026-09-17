package com.feige.web.controller.admin;

import com.feige.common.result.CommonResult;
import com.feige.common.security.SecurityUtils;
import com.feige.service.domain.errand.service.TaskOrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 管理后台 - 任务订单管理
 * 路径: /v1/admin/task-order/**
 *
 * 管理端状态操作绕过发布者限制（TaskOrderServiceImpl.cancelOrder/finishOrder 校验
 * order.publisherId == JWT userId，管理员操作他人订单会 403），但保留状态机合法性校验。
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin/task-order")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-任务订单管理", description = "任务订单状态操作（完成/取消）")
public class AdminTaskOrderController {

    private final TaskOrderService taskOrderService;

    @Operation(summary = "修改任务订单状态(管理)", description = "state: 3=已完成, 10=已取消；保留状态机合法性校验，幂等")
    @PutMapping("/{id}/state")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-task-order-state")
    public CommonResult<Void> updateOrderState(
            @PathVariable String id,
            @RequestParam int state) {
        taskOrderService.adminUpdateState(id, state, SecurityUtils.getCurrentUserId());
        return CommonResult.ok(null, "状态已更新");
    }
}
