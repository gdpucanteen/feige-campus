package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 管理后台 - 跑腿订单管理
 * 路径: /v1/admin/errands/**
 */
@RestController
@RequestMapping("/v1/admin/errands")
@RequiredArgsConstructor
@Tag(name = "管理后台-跑腿管理", description = "跑腿订单管理接口")
public class AdminErrandController {

    private final ErrandOrderService errandOrderService;

    @Operation(summary = "跑腿订单列表(管理)")
    @GetMapping
    public CommonResult<?> getErrands(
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
}
