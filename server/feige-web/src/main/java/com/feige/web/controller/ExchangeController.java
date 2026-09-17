package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.trade.entity.ExchangeItem;
import com.feige.service.domain.trade.entity.ExchangeRecord;
import com.feige.service.domain.trade.service.ExchangeService;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 积分兑换商城控制器
 * 重构: 业务逻辑全部下沉到 ExchangeService，Controller 仅负责路由和参数接收
 */
@Slf4j
@RestController
@RequestMapping("/v1/exchange")
@RequiredArgsConstructor
@Tag(name = "积分兑换", description = "商品列表/兑换/记录")
public class ExchangeController {

    private final ExchangeService exchangeService;

    @Operation(summary = "商品列表")
    @GetMapping("/items")
    public CommonResult<PageResult<ExchangeItem>> items(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize) {
        Page<ExchangeItem> p = exchangeService.pageActiveItems(page, pageSize, null);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "兑换商品")
    @PostMapping("/{itemId}/redeem")
    // A2-4修复: 积分支出端点补限流（服务端有库存/上限校验，限流防高频刷积分扣减请求）
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "exchange-redeem")
    public CommonResult<ExchangeRecord> redeem(
            @PathVariable Long itemId,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        ExchangeRecord record = exchangeService.redeem(userId, itemId);
        return CommonResult.ok(record, "兑换成功");
    }

    @Operation(summary = "我的兑换记录")
    @GetMapping("/records")
    public CommonResult<PageResult<ExchangeRecord>> records(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Page<ExchangeRecord> p = exchangeService.pageUserRecords(page, pageSize, userId);
        return CommonResult.ok(PageResult.from(p));
    }

    // ============ Admin CRUD ============

    @Operation(summary = "[Admin] 商品列表(含下架)")
    @GetMapping("/admin/items")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<PageResult<ExchangeItem>> adminItems(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize) {
        Page<ExchangeItem> p = exchangeService.adminPageItems(page, pageSize);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "[Admin] 创建商品")
    @PostMapping("/admin/items")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<ExchangeItem> adminCreate(@Valid @RequestBody ExchangeItemDTO dto) {
        // SEC修复: 使用DTO防止Mass Assignment，敏感字段服务端赋值
        ExchangeItem item = new ExchangeItem();
        item.setName(dto.getItemName());
        item.setDescription(dto.getItemDesc());
        item.setImageUrl(dto.getItemImg());
        item.setPointsRequired(dto.getPointsCost());
        item.setStock(dto.getStock());
        item.setIsActive(dto.getIsActive() != null ? dto.getIsActive() : 1);
        return CommonResult.ok(exchangeService.adminCreateItem(item), "创建成功");
    }

    @Operation(summary = "[Admin] 更新商品")
    @PutMapping("/admin/items/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Void> adminUpdate(@PathVariable Long id, @Valid @RequestBody ExchangeItemDTO dto) {
        // SEC修复: 使用DTO防止Mass Assignment，id由路径参数提供
        ExchangeItem item = new ExchangeItem();
        item.setId(id);
        item.setName(dto.getItemName());
        item.setDescription(dto.getItemDesc());
        item.setImageUrl(dto.getItemImg());
        item.setPointsRequired(dto.getPointsCost());
        item.setStock(dto.getStock());
        item.setIsActive(dto.getIsActive());
        exchangeService.adminUpdateItem(id, item);
        return CommonResult.ok(null, "更新成功");
    }

    @Operation(summary = "[Admin] 上架/下架商品")
    @PutMapping("/admin/items/{id}/toggle")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Void> adminToggle(@PathVariable Long id) {
        String msg = exchangeService.adminToggleItem(id);
        return CommonResult.ok(null, msg);
    }

    @Operation(summary = "[Admin] 删除商品")
    @DeleteMapping("/admin/items/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Void> adminDelete(@PathVariable Long id) {
        exchangeService.adminDeleteItem(id);
        return CommonResult.ok(null, "删除成功");
    }

    @Operation(summary = "[Admin] 兑换记录列表")
    @GetMapping("/admin/records")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<PageResult<ExchangeRecord>> adminRecords(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize) {
        Page<ExchangeRecord> p = exchangeService.adminPageRecords(page, pageSize);
        return CommonResult.ok(PageResult.from(p));
    }

    // ============ DTO ============

    /**
     * SEC修复: 积分商城商品DTO，防止Mass Assignment
     */
    @Data
    public static class ExchangeItemDTO {
        @NotBlank(message = "商品名称不能为空")
        private String itemName;
        private String itemDesc;
        private String itemImg;
        @NotNull(message = "兑换积分不能为空")
        private Integer pointsCost;
        private Integer stock;
        private Integer isActive;
    }
}
