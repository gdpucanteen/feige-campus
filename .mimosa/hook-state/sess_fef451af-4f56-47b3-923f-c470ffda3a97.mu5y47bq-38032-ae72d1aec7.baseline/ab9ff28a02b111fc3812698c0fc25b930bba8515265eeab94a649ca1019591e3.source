package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.common.security.SecurityUtils;
import com.feige.service.domain.social.entity.ScoreRecord;
import com.feige.service.domain.social.service.ScoreRecordService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 管理后台 - 积分流水管理
 * 路径: /v1/admin/score/**
 *
 * 用户端 /v1/score/records 按 JWT 当前用户过滤，管理员只能看到自己的积分流水；
 * 本控制器提供跨用户分页查询。
 *
 * 租户过滤: 非超管强制按 JWT schoolId 过滤（bbs_score_record 无 school_id，
 * 由 ScoreRecordService 经 User 表解析该校用户集合）；超管可用 schoolId 参数过滤或查看全量。
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin/score")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-积分管理", description = "跨用户积分流水查询")
public class AdminScoreController {

    private final ScoreRecordService scoreRecordService;

    @Operation(summary = "积分流水列表(管理-跨用户)",
            description = "过滤: userId(精确)/actionType(事件类型)/schoolId(租户,仅超管可指定)")
    @GetMapping("/records")
    public CommonResult<PageResult<ScoreRecord>> records(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) Integer actionType,
            @RequestParam(required = false) Integer schoolId) {
        Integer effectiveSchoolId = resolveSchoolScope(schoolId);
        Page<ScoreRecord> p = scoreRecordService.pageAllRecords(page, pageSize, userId, actionType, effectiveSchoolId);
        return CommonResult.ok(PageResult.from(p));
    }

    /**
     * 学校租户范围解析: 超管按参数（null=全量）；普通管理员强制按 JWT schoolId
     */
    private Integer resolveSchoolScope(Integer schoolId) {
        if (SecurityUtils.isSuperAdmin()) {
            return schoolId;
        }
        Long jwtSchoolId = SecurityUtils.getCurrentSchoolId();
        // 保持 Integer 类型，避免三元提升为 int 时对 schoolId 拆箱 NPE（JWT 无 schoolId 且未传参）
        return jwtSchoolId != null ? Integer.valueOf(jwtSchoolId.intValue()) : schoolId;
    }
}
