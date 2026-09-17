package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.content.entity.BlockRecord;
import com.feige.service.domain.content.service.BlockRecordService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 管理后台 - 拉黑管理
 * 路径: /v1/admin/block/**
 *
 * B-6: 补建管理后端Controller — 拉黑管理
 * 功能: 拉黑列表/解除拉黑
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin/block")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-拉黑管理", description = "拉黑记录列表/解除拉黑")
public class AdminBlockController {

    private final BlockRecordService blockRecordService;

    @Operation(summary = "拉黑记录列表(管理)")
    @GetMapping("/list")
    public CommonResult<PageResult<BlockRecord>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String targetId) {
        LambdaQueryWrapper<BlockRecord> wrapper = new LambdaQueryWrapper<>();
        if (userId != null && !userId.isEmpty()) {
            wrapper.eq(BlockRecord::getUserId, userId);
        }
        if (targetId != null && !targetId.isEmpty()) {
            wrapper.eq(BlockRecord::getTargetId, targetId);
        }
        wrapper.orderByDesc(BlockRecord::getCreateTime);
        Page<BlockRecord> p = blockRecordService.page(new Page<>(page, pageSize), wrapper);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "解除拉黑(管理)")
    @DeleteMapping("/{recordId}")
    public CommonResult<Void> delete(@PathVariable String recordId) {
        blockRecordService.removeById(recordId);
        log.info("管理员解除拉黑: recordId={}", recordId);
        return CommonResult.ok(null, "已解除拉黑");
    }
}
