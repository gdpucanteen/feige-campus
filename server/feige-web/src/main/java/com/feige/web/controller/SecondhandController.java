package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 二手交易控制器 — 对齐旧系统 SecondHandController
 * 路径: /v1/secondhand
 *
 * Bug Fix: 完全重写PublishRequest和API参数以适配 bbs_second_hand_order 表结构
 */
@RestController
@RequestMapping("/v1/secondhand")
@RequiredArgsConstructor
@Tag(name = "二手交易", description = "二手订单CRUD/搜索/状态管理")
public class SecondhandController {

    private final SecondhandService secondhandService;

    @Operation(summary = "二手订单列表")
    @GetMapping
    public CommonResult<PageResult<Secondhand>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String orderKind,
            @RequestParam(defaultValue = "latest") String sort,
            HttpServletRequest request
    ) {
        // BUG-006/DATA-001: schoolId 从 JWT 获取，防止 NPE 和跨校访问
        Object schoolIdObj = request.getAttribute("schoolId");
        if (schoolIdObj != null) {
            schoolId = ((Number) schoolIdObj).intValue();
        }
        var p = secondhandService.pageSecondhand(page, size, schoolId, keyword, orderKind, sort);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "二手订单详情")
    @GetMapping("/{id}")
    public CommonResult<Secondhand> detail(@PathVariable String id) {
        secondhandService.incrementViewCount(id);
        return CommonResult.ok(secondhandService.getSecondhandDetail(id));
    }

    @Operation(summary = "发布二手订单")
    @PostMapping
    @RateLimit(key = "user", limit = 10, window = 60, name = "secondhand-publish")
    public CommonResult<Secondhand> publish(@Valid @RequestBody PublishRequest req, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // C1修复: schoolId 从JWT令牌获取并强制覆盖，防止跨校发布
        Object schoolIdObj = request.getAttribute("schoolId");
        Integer schoolId = schoolIdObj != null ? ((Number) schoolIdObj).intValue() : req.getSchoolId();
        var cmd = new SecondhandService.PublishCommand(
                userId, schoolId, req.getOrderTitle(), req.getOrderContent(),
                req.getOrderStartPlace(), req.getOrderEndPlace(), req.getOrderCode(),
                req.getOrderContact(), req.getOrderImg(), req.getOrderRemark(),
                req.getOrderCost(), req.getOrderKind(), req.getOrderDeadline()
        );
        return CommonResult.ok(secondhandService.publishSecondhand(cmd), "发布成功");
    }

    @Operation(summary = "更新订单状态")
    @PutMapping("/{id}/status")
    public CommonResult<Void> updateStatus(
            @PathVariable String id,
            @RequestParam int status,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        secondhandService.updateStatus(id, status, userId);
        return CommonResult.ok();
    }

    /**
     * T3.6: 二手商品下单（创建订单）
     * 入参仅 itemId，金额服务端取 Secondhand.orderCost，与 P1-T1.1 支付契约一致。
     * 下单后 orderState=1(待支付)，支付成功后由支付回调置 escrowState=0。
     */
    @Operation(summary = "二手商品下单")
    @PostMapping("/order")
    @RateLimit(key = "user", limit = 5, window = 60, name = "secondhand-order")
    public CommonResult<Secondhand> createOrder(@Valid @RequestBody CreateOrderRequest req, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new com.feige.common.exception.BusinessException(ErrorCode.UNAUTHORIZED);
        }
        Secondhand order = secondhandService.createOrder(req.getItemId(), userId);
        return CommonResult.ok(order, "下单成功");
    }

    @Operation(summary = "我的二手订单")
    @GetMapping("/my")
    public CommonResult<PageResult<Secondhand>> mySecondhand(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(defaultValue = "-1") int status,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        var p = secondhandService.pageUserSecondhand(page, size, userId, status);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "获取订单类型列表")
    @GetMapping("/categories")
    public CommonResult<List<CategoryVO>> categories() {
        return CommonResult.ok(List.of(
                new CategoryVO("数码电子", "📱"),
                new CategoryVO("图书教材", "📚"),
                new CategoryVO("服装鞋帽", "👕"),
                new CategoryVO("生活用品", "🛋️"),
                new CategoryVO("运动健身", "⚽"),
                new CategoryVO("其他", "📦")
        ));
    }

    // ========== DTO ==========
    @Data
    public static class PublishRequest {
        @NotBlank private String orderTitle;
        private String orderContent;
        private String orderStartPlace;
        private String orderEndPlace;
        private String orderCode;
        private String orderContact;
        private String orderImg;
        private String orderRemark;
        @NotNull private BigDecimal orderCost;
        private String orderKind;
        @NotNull private Integer schoolId;
        private LocalDateTime orderDeadline;
    }

    public record CategoryVO(String name, String icon) {}

    /**
     * T3.6: 下单请求 DTO — 仅接受 itemId，金额由服务端控制
     */
    @Data
    public static class CreateOrderRequest {
        @NotBlank(message = "商品ID不能为空")
        private String itemId;
    }
}
