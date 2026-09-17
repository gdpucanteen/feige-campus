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
import org.springframework.util.StringUtils;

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

    /** 保留旧的 Java 调用签名，供内部调用方与既有测试使用。 */
    public CommonResult<PageResult<Advertisement>> list(int page, int pageSize,
                                                         Integer schoolId, Integer state) {
        Page<Advertisement> p = operationManagementService.adminPageAdv(page, pageSize, schoolId, state);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "广告列表(管理)")
    @GetMapping("/list")
    public CommonResult<PageResult<Advertisement>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(required = false) Integer state,
            @RequestParam(required = false) String showPosition) {
        Page<Advertisement> p = StringUtils.hasText(showPosition)
                ? operationManagementService.adminPageAdv(page, pageSize, schoolId, state, showPosition)
                : operationManagementService.adminPageAdv(page, pageSize, schoolId, state);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "新增广告")
    @PostMapping
    public CommonResult<Advertisement> create(@Valid @RequestBody AdvDTO dto) {
        // SEC-ADV-01修复: 使用DTO防止Mass Assignment，id/advState由服务端控制
        Advertisement adv = new Advertisement();
        applyDto(adv, dto);
        return CommonResult.ok(operationManagementService.adminCreateAdv(adv), "创建成功");
    }

    @Operation(summary = "更新广告")
    @PutMapping("/{advId}")
    public CommonResult<Void> update(@PathVariable String advId, @Valid @RequestBody AdvDTO dto) {
        // SEC-ADV-01修复: 使用DTO防止Mass Assignment，id由路径参数提供
        Advertisement adv = new Advertisement();
        adv.setId(advId);
        applyDto(adv, dto);
        operationManagementService.adminUpdateAdv(advId, adv);
        return CommonResult.ok(null, "更新成功");
    }

    /**
     * 收尾18修复: DTO → 实体字段映射统一收口。
     * 1. 补齐管理端 ad-manage.vue 实际提交的别名字段 imageUrl/linkUrl/sort/state；
     * 2. 去掉原 update/create 对 null 的 ?: 0/1 兜底 — adminUpdateAdv 为"null 不覆盖"语义，
     *    控制器兜底会把 null 强转 0/1，导致编辑保存不携带状态字段时广告被强制下架（R07-BUG-4）。
     *    新增场景的默认值由 adminCreateAdv 负责（null → 上线/显示/序0）。
     */
    private void applyDto(Advertisement adv, AdvDTO dto) {
        adv.setKind(dto.getKind());
        adv.setShowPosition(dto.getShowPosition());
        adv.setTitle(dto.getTitle());
        adv.setContent(dto.getContent());
        adv.setSchoolId(dto.getSchoolId());
        // 多图(旧字段, 逗号分隔)优先，单图别名(前端契约)兜底
        if (dto.getImageUrls() != null) {
            adv.setImageUrls(dto.getImageUrls());
        }
        if (dto.getImageUrl() != null) {
            adv.setImageUrl(dto.getImageUrl());
        }
        if (dto.getSort() != null) {
            adv.setSort(dto.getSort());
        }
        if (dto.getAdvOrder() != null) {
            adv.setAdvOrder(dto.getAdvOrder());
        }
        if (dto.getIsShow() != null) {
            adv.setIsShow(dto.getIsShow());
        }
        if (dto.getAdvState() != null) {
            adv.setAdvState(dto.getAdvState());
        }
        if (dto.getState() != null) {
            adv.setState(dto.getState());
        }
        // linkUrl: 表中暂无对应列（Advertisement.linkUrl 为 @TableField(exist=false)），
        // DDL 落列前仅透传不持久化（待主控处理）
        adv.setLinkUrl(dto.getLinkUrl());
    }

    // SEC-ADV-01修复: 广告DTO，防止Mass Assignment
    // 收尾18修复: 补齐管理端前端契约字段 imageUrl/linkUrl/sort/state（ad-manage.vue 提交载荷）
    @lombok.Data
    public static class AdvDTO {
        private int kind;
        private String showPosition;
        /** 旧字段: 多图逗号分隔存储（与 imageUrl 二选一） */
        private String imageUrls;
        /** 前端契约: 单图 URL（映射到 imageUrls 存储） */
        private String imageUrl;
        /** 前端契约: 跳转链接（表列待 DDL，落列前不持久化） */
        private String linkUrl;
        @jakarta.validation.constraints.NotBlank(message = "标题不能为空")
        private String title;
        private String content;
        private int schoolId;
        /** 旧字段: 排序 */
        private Integer advOrder;
        /** 前端契约: 排序（advOrder 别名） */
        private Integer sort;
        /** 旧字段: 是否展示 */
        private Integer isShow;
        /** 旧字段: 上下架状态 1=正常 0=下架 */
        private Integer advState;
        /** 前端契约: 状态（advState 别名） */
        private Integer state;
    }

    @Operation(summary = "删除广告")
    @DeleteMapping("/{advId}")
    public CommonResult<Void> delete(@PathVariable String advId) {
        operationManagementService.adminDeleteAdv(advId);
        return CommonResult.ok(null, "删除成功");
    }
}
