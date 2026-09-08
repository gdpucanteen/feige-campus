package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.common.security.SecurityUtils;
import com.feige.service.domain.social.entity.SevenDayCouple;
import com.feige.service.domain.social.service.SocialFeatureService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 管理后台 - 七日情侣管理
 * 路径: /v1/admin/seven-day/**
 *
 * 用户端 socialFeatureApi 仅支持按批次查询个人报名信息，无法作为全量数据源；
 * 本控制器分页返回已成对的 couple 名单（含双方 userId/昵称、批次、配对时间）。
 *
 * 租户过滤: 非超管强制按 JWT schoolId 过滤（bbs_seven_day_couple 含 school_id 字段）；
 * 超管可用 schoolId 参数过滤或查看全量。
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin/seven-day")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-七日情侣", description = "已成对情侣名单查询")
public class AdminSevenDayController {

    private final SocialFeatureService socialFeatureService;

    @Operation(summary = "七日情侣配对名单(管理)", description = "分页返回已成对 couple（双方 userId/昵称/批次/配对时间）")
    @GetMapping("/couples")
    public CommonResult<PageResult<SevenDayCouple>> couples(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String batchNum,
            @RequestParam(required = false) Integer schoolId) {
        Integer effectiveSchoolId;
        if (SecurityUtils.isSuperAdmin()) {
            effectiveSchoolId = schoolId;
        } else {
            Long jwtSchoolId = SecurityUtils.getCurrentSchoolId();
            // 保持 Integer 类型，避免三元提升为 int 时对 schoolId 拆箱 NPE（JWT 无 schoolId 且未传参）
            effectiveSchoolId = jwtSchoolId != null ? Integer.valueOf(jwtSchoolId.intValue()) : schoolId;
        }
        Page<SevenDayCouple> p = socialFeatureService.pageSevenDayCouples(page, pageSize, effectiveSchoolId, batchNum);
        return CommonResult.ok(PageResult.from(p));
    }
}
