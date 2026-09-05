package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.web.dto.ErrandPublishDTO;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import com.feige.web.util.RequestAttributes;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * 跑腿订单控制器 — 迁移自原始 ErrandOrderController
 * 原始路径: /errandOrder/* → 新路径: /v1/errand/*
 */
@Slf4j
@RestController
@RequestMapping("/v1/errand")
@RequiredArgsConstructor
@Tag(name = "跑腿管理", description = "跑腿订单发布/接单/完成/申诉")
public class ErrandController {

    private final ErrandOrderService errandOrderService;

    @Operation(summary = "发布跑腿订单")
    @PostMapping("/publish")
    @RateLimit(key = "user", limit = 10, window = 60, name = "errand-publish")
    public CommonResult<ErrandOrder> publish(@Valid @RequestBody ErrandPublishDTO dto, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // S5修复: 使用DTO防止Mass Assignment，敏感字段服务端赋值
        ErrandOrder order = new ErrandOrder();
        order.setOrderTitle(dto.getOrderTitle());
        order.setOrderContent(dto.getOrderContent());
        order.setOrderKind(dto.getOrderKind());
        order.setOrderStartPlace(dto.getOrderStartPlace());
        order.setOrderEndPlace(dto.getOrderEndPlace());
        order.setOrderImg(dto.getOrderImg());
        order.setOrderRemark(dto.getOrderRemark());
        order.setOrderCost(dto.getOrderCost());
        order.setOrderContact(dto.getOrderContact());
        order.setIsPublic(dto.getIsPublic() != null ? dto.getIsPublic() : 1);
        // 服务端强制赋值，客户端不可控
        order.setPublisherId(userId);
        order.setOrderState(0); // 待接单
        // C1修复: schoolId 从JWT令牌获取并强制覆盖，防止跨校发布
        Object schoolIdObj = request.getAttribute("schoolId");
        if (schoolIdObj != null) {
            Integer currentSchoolId = RequestAttributes.schoolIdInt(schoolIdObj);
            if (currentSchoolId != null) order.setSchoolId(currentSchoolId);
        }
        return CommonResult.ok(errandOrderService.publishErrand(order), "发布成功");
    }

    @Operation(summary = "获取跑腿大厅列表")
    @GetMapping("/list")
    public CommonResult<PageResult<ErrandOrder>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam int schoolId,
            @RequestParam(required = false) String orderKind,
            HttpServletRequest request
    ) {
        // Bug修复: schoolId从JWT校验，防止跨校数据访问
        Object jwtSchoolId = request.getAttribute("schoolId");
        Integer currentSchoolId = RequestAttributes.schoolIdInt(jwtSchoolId);
        if (currentSchoolId != null && schoolId != currentSchoolId) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
        }
        var p = errandOrderService.pageErrandList(page, pageSize, schoolId, orderKind);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "获取订单详情")
    @GetMapping("/{id}")
    public CommonResult<ErrandOrder> detail(@PathVariable String id) {
        return CommonResult.ok(errandOrderService.getErrandDetail(id));
    }

    @Operation(summary = "接单")
    @PostMapping("/{id}/accept")
    public CommonResult<Void> accept(@PathVariable String id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        errandOrderService.acceptErrand(id, userId);
        return CommonResult.ok();
    }

    @Operation(summary = "确认完成")
    @PostMapping("/{id}/finish")
    public CommonResult<Void> finish(@PathVariable String id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        errandOrderService.confirmFinish(id, userId);
        return CommonResult.ok();
    }

    @Operation(summary = "取消订单")
    @PostMapping("/{id}/cancel")
    public CommonResult<Void> cancel(@PathVariable String id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        errandOrderService.cancelErrand(id, userId);
        return CommonResult.ok();
    }

    @Operation(summary = "我的订单(0=发布 1=接单)")
    @GetMapping("/my")
    public CommonResult<PageResult<ErrandOrder>> myOrders(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(defaultValue = "0") int role,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        var p = errandOrderService.pageMyErrand(page, pageSize, userId, role);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "申诉订单")
    @PostMapping("/{id}/appeal")
    public CommonResult<Void> appeal(
            @PathVariable String id,
            @RequestParam String reason,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        errandOrderService.appealErrand(id, userId, reason);
        return CommonResult.ok();
    }
}
