package com.feige.web.controller.admin;

import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.user.entity.School;
import com.feige.service.domain.user.service.SchoolService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

/**
 * 学校管理控制器 — 管理端 CRUD
 * 路径: /v1/admin/schools
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin/schools")
@RequiredArgsConstructor
@Tag(name = "学校管理", description = "学校列表/创建/编辑/删除")
@PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
public class AdminSchoolController {

    private final SchoolService schoolService;

    @Operation(summary = "获取学校列表（分页）")
    @GetMapping
    public CommonResult<PageResult<School>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String keyword
    ) {
        Page<School> p = new Page<>(page, pageSize);
        if (keyword != null && !keyword.isBlank()) {
            schoolService.lambdaQuery()
                    .like(School::getSchoolName, keyword)
                    .or()
                    .like(School::getAppId, keyword)
                    .page(p);
        } else {
            schoolService.page(p);
        }
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "获取所有学校（不分页）")
    @GetMapping("/all")
    public CommonResult<?> all() {
        return CommonResult.ok(schoolService.list());
    }

    @Operation(summary = "创建学校")
    @PostMapping
    public CommonResult<School> create(@RequestBody School school) {
        if (school.getSchoolName() == null || school.getSchoolName().isBlank()) {
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "学校名称不能为空");
        }
        schoolService.save(school);
        log.info("管理员创建学校: {}", school.getSchoolName());
        return CommonResult.ok(school, "创建成功");
    }

    @Operation(summary = "更新学校信息")
    @PutMapping("/{schoolId}")
    public CommonResult<Void> update(@PathVariable Integer schoolId, @RequestBody School school) {
        School existing = schoolService.getById(schoolId);
        if (existing == null) {
            return CommonResult.fail(ErrorCode.NOT_FOUND, "学校不存在");
        }
        school.setSchoolId(schoolId);
        schoolService.updateById(school);
        log.info("管理员更新学校: {} -> {}", schoolId, school.getSchoolName());
        return CommonResult.ok(null, "更新成功");
    }

    @Operation(summary = "删除学校")
    @DeleteMapping("/{schoolId}")
    public CommonResult<Void> delete(@PathVariable Integer schoolId) {
        School existing = schoolService.getById(schoolId);
        if (existing == null) {
            return CommonResult.fail(ErrorCode.NOT_FOUND, "学校不存在");
        }
        schoolService.removeById(schoolId);
        log.info("管理员删除学校: {} ({})", schoolId, existing.getSchoolName());
        return CommonResult.ok(null, "删除成功");
    }
}
