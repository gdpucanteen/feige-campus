package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.errand.entity.TaskOrder;
import com.feige.service.domain.errand.service.TaskOrderService;
import com.feige.web.dto.TaskOrderCreateDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import com.feige.web.util.RequestAttributes;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * 任务订单控制器 — 迁移自旧系统 TaskOrderController
 * 路径: /v1/task-order
 *
 * 重构: Controller 不再直注 Mapper，全部经 Service 层调用
 * Bug修复:
 * 1. applyOrder 竞态: 改为原子UPDATE WHERE order_state=0
 * 2. finishOrder/cancelOrder 状态机校验
 * 3. createOrder schoolId 从JWT注入, 防止客户端篡改
 */
@Slf4j
@RestController
@RequestMapping("/v1/task-order")
@RequiredArgsConstructor
@Tag(name = "任务订单", description = "任务订单创建/列表/详情/接取/完成")
public class TaskOrderController {

    private final TaskOrderService taskOrderService;

    @Operation(summary = "创建任务订单")
    @PostMapping("/create")
    @com.feige.web.security.RateLimit(key = "user", limit = 5, window = 300, name = "task-create")
    public CommonResult<TaskOrder> createOrder(@Valid @RequestBody TaskOrderCreateDTO dto, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Long schoolId = RequestAttributes.schoolId(request.getAttribute("schoolId"));
        // S5修复: 使用DTO防止Mass Assignment，敏感字段服务端赋值
        TaskOrder order = new TaskOrder();
        order.setOrderContent(dto.getOrderContent());
        order.setOrderKind(dto.getOrderKind() != null ? dto.getOrderKind() : 0);
        order.setOrderImg(dto.getOrderImg());
        order.setOrderStartPlace(dto.getOrderStartPlace());
        order.setOrderEndPlace(dto.getOrderEndPlace());
        order.setOrderRemark(dto.getOrderRemark());
        order.setOrderCost(dto.getOrderCost());
        order.setOrderDeadline(dto.getOrderDeadline());
        order.setApplicantMajor(dto.getApplicantMajor());
        order.setApplicantQualification(dto.getApplicantQualification());
        TaskOrder created = taskOrderService.createOrder(order, userId, schoolId);
        return CommonResult.ok(created, "创建成功");
    }

    @Operation(summary = "获取任务订单列表")
    @GetMapping("/list")
    public CommonResult<PageResult<TaskOrder>> getOrderList(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(required = false) Integer orderKind,
            @RequestParam(required = false) Integer orderState,
            @RequestParam(required = false) String publisherId,
            HttpServletRequest request) {
        // BUG-7(P2)修复: schoolId 以 JWT 为准，防止跨校浏览任务订单（与 ErrandController 对齐）。
        // 原实现接受客户端任意 schoolId 且不校验，可绕过校区数据隔离策略。
        Integer jwtSchoolId = RequestAttributes.schoolIdInt(request.getAttribute("schoolId"));
        if (jwtSchoolId != null) {
            if (schoolId != null && !schoolId.equals(jwtSchoolId)) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
            }
            schoolId = jwtSchoolId;
        }
        Page<TaskOrder> p = taskOrderService.getOrderList(page, pageSize, schoolId, orderKind, orderState, publisherId);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "获取任务订单详情")
    @GetMapping("/{orderId}")
    public CommonResult<TaskOrder> getOrderDetail(@PathVariable String orderId) {
        // B4修复: 校验orderId格式，防止注入异常
        if (orderId == null || orderId.trim().isEmpty() || orderId.length() > 64) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单ID格式不合法");
        }
        TaskOrder order = taskOrderService.getById(orderId);
        if (order == null) throw new BusinessException(ErrorCode.NOT_FOUND, "订单不存在");
        return CommonResult.ok(order);
    }

    @Operation(summary = "接取任务")
    @PostMapping("/{orderId}/apply")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "task-apply")
    public CommonResult<Void> applyOrder(@PathVariable String orderId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        taskOrderService.applyOrder(orderId, userId);
        return CommonResult.ok(null, "接取成功");
    }

    @Operation(summary = "完成任务")
    @PostMapping("/{orderId}/finish")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "task-finish")
    public CommonResult<Void> finishOrder(@PathVariable String orderId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        taskOrderService.finishOrder(orderId, userId);
        return CommonResult.ok(null, "完成成功");
    }

    @Operation(summary = "取消任务")
    @PostMapping("/{orderId}/cancel")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "task-cancel")
    public CommonResult<Void> cancelOrder(@PathVariable String orderId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        taskOrderService.cancelOrder(orderId, userId);
        return CommonResult.ok(null, "取消成功");
    }
}
