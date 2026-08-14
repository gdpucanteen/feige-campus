package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.operation.entity.Advertisement;
import com.feige.service.domain.operation.service.OperationManagementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 管理后台 - 广告管理
 * 路径: /v1/admin/adv/**
 *
 * B-6: 补建管理后端Controller — 广告管理
 * 功能: 广告列表/新增/更新/删除
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin/adv")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-广告管理", description = "广告CRUD接口")
public class AdminAdvertisementController {

    private final OperationManagementService operationManagementService;

    @Operation(summary = "广告列表(管理)")
    @GetMapping("/list")
    public CommonResult<PageResult<Advertisement>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(required = false) Integer state) {
        Page<Advertisement> p = operationManagementService.adminPageAdv(page, pageSize, schoolId, state);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "新增广告")
    @PostMapping
    public CommonResult<Advertisement> create(@Valid @RequestBody Advertisement adv) {
        return CommonResult.ok(operationManagementService.adminCreateAdv(adv), "创建成功");
    }

    @Operation(summary = "更新广告")
    @PutMapping("/{advId}")
    public CommonResult<Void> update(@PathVariable String advId, @Valid @RequestBody Advertisement adv) {
        operationManagementService.adminUpdateAdv(advId, adv);
        return CommonResult.ok(null, "更新成功");
    }

    @Operation(summary = "删除广告")
    @DeleteMapping("/{advId}")
    public CommonResult<Void> delete(@PathVariable String advId) {
        operationManagementService.adminDeleteAdv(advId);
        return CommonResult.ok(null, "删除成功");
    }
}
