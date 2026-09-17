package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.user.entity.Vip;
import com.feige.service.domain.user.service.VipService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Administrative VIP record management. VIP has no school column, so schoolId filters are rejected by the API contract. */
@Slf4j
@RestController
@RequestMapping("/v1/admin/vip")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AdminVipController {
    private final VipService vipService;

    @GetMapping("/list")
    public CommonResult<PageResult<Vip>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) Integer state,
            @RequestParam(required = false) Integer vipType,
            @RequestParam(required = false) String userId) {
        Page<Vip> query = new Page<>(Math.max(page, 1), Math.min(Math.max(pageSize, 1), 100));
        LambdaQueryWrapper<Vip> wrapper = new LambdaQueryWrapper<Vip>()
                .eq(state != null, Vip::getState, state)
                .eq(vipType != null, Vip::getVipType, vipType)
                .eq(userId != null && !userId.isBlank(), Vip::getUserId, userId)
                .orderByDesc(Vip::getCreateTime);
        return CommonResult.ok(PageResult.from(vipService.page(query, wrapper)));
    }

    @PostMapping
    public CommonResult<Vip> create(@Valid @RequestBody VipRequest request) {
        Vip vip = toEntity(request, null);
        vipService.save(vip);
        // E2-5修复: 会员权益变更必须可追溯 — 记录操作者+目标
        log.info("管理员创建VIP记录: targetUserId={}, vipType={}, operator={}",
                vip.getUserId(), vip.getVipType(),
                com.feige.common.security.SecurityUtils.getCurrentUserId());
        return CommonResult.ok(vip, "创建成功");
    }

    @PutMapping("/{id}")
    public CommonResult<Void> update(@PathVariable String id, @Valid @RequestBody VipRequest request) {
        Vip vip = toEntity(request, id);
        if (!vipService.updateById(vip)) {
            return CommonResult.fail(com.feige.common.result.ErrorCode.NOT_FOUND, "VIP记录不存在");
        }
        log.info("管理员更新VIP记录: id={}, targetUserId={}, vipType={}, operator={}",
                id, vip.getUserId(), vip.getVipType(),
                com.feige.common.security.SecurityUtils.getCurrentUserId());
        return CommonResult.ok(null, "更新成功");
    }

    @DeleteMapping("/{id}")
    public CommonResult<Void> delete(@PathVariable String id) {
        if (!vipService.removeById(id)) {
            return CommonResult.fail(com.feige.common.result.ErrorCode.NOT_FOUND, "VIP记录不存在");
        }
        log.info("管理员删除VIP记录: id={}, operator={}", id,
                com.feige.common.security.SecurityUtils.getCurrentUserId());
        return CommonResult.ok(null, "删除成功");
    }

    private Vip toEntity(VipRequest request, String id) {
        return new Vip().setId(id).setUserId(request.getUserId()).setVipType(request.getVipType())
                .setStartTime(request.getStartTime()).setExpireTime(request.getExpireTime()).setState(request.getState());
    }

    @Data
    public static class VipRequest {
        @NotBlank private String userId;
        @NotNull private Integer vipType;
        private java.time.LocalDateTime startTime;
        private java.time.LocalDateTime expireTime;
        private Integer state;
    }
}
