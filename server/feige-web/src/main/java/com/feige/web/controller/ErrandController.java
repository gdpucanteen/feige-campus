package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.web.dto.ErrandPublishDTO;
import com.feige.web.dto.ErrandRateDTO;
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

    @Operation(summary = "获取跑腿大厅列表", description = "P1-2: 支持 sort 排序白名单(latest/price_desc/price_asc，其他值回退最新)与 minCost/maxCost 金额区间过滤")
    @GetMapping("/list")
    public CommonResult<PageResult<ErrandOrder>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam int schoolId,
            @RequestParam(required = false) String orderKind,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) java.math.BigDecimal minCost,
            @RequestParam(required = false) java.math.BigDecimal maxCost,
            HttpServletRequest request
    ) {
        // Bug修复: schoolId从JWT校验，防止跨校数据访问
        Object jwtSchoolId = request.getAttribute("schoolId");
        Integer currentSchoolId = RequestAttributes.schoolIdInt(jwtSchoolId);
        if (currentSchoolId != null && schoolId != currentSchoolId) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
        }
        var p = errandOrderService.pageErrandList(page, pageSize, schoolId, orderKind, sort, minCost, maxCost);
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

    // ==================== P1-1: 双向评价暴露（复用既有 rateErrand 服务校验） ====================

    /**
     * P1-1: 评价跑腿订单 — 暴露 BUG-P2-24 已实现的 rateErrand（此前无 Controller 入口）。
     * 权限/状态前置均由 Service 层既有校验兜底：
     * - 仅订单发布者可评价（"仅发布者可评价骑手"）；当前服务语义为发布者评骑手单向
     * - 订单必须已完成（FINISHED=5）才可评价
     * - 评分范围 1-5 + Redis SETNX + DB 查重幂等（重复评价报"已评价过此订单"）
     */
    @Operation(summary = "评价跑腿订单(发布者评已完成订单的骑手)", description = "score 1-5星；tags/content 可选；仅发布者可评价 FINISHED 订单")
    @PostMapping("/{id}/rate")
    @RateLimit(key = "user", limit = 10, window = 60, name = "errand-rate")
    public CommonResult<com.feige.service.domain.errand.entity.ErrandRating> rate(
            @PathVariable String id,
            @Valid @RequestBody ErrandRateDTO dto,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(errandOrderService.rateErrand(
                id, userId, dto.getScore(), dto.getTags(), dto.getContent()));
    }

    /**
     * P1-1: 获取订单评价列表（按评价时间倒序）
     */
    @Operation(summary = "获取订单评价列表")
    @GetMapping("/{id}/ratings")
    public CommonResult<java.util.List<com.feige.service.domain.errand.entity.ErrandRating>> ratings(
            @PathVariable String id
    ) {
        return CommonResult.ok(errandOrderService.getRatingsByOrderId(id));
    }
}
