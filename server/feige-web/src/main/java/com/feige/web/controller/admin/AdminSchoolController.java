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

import java.util.List;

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
            p = schoolService.lambdaQuery()
                    .like(School::getSchoolName, keyword)
                    .or()
                    .like(School::getAppId, keyword)
                    .page(p);
        } else {
            p = schoolService.page(p);
        }
        // 安全修复: 管理端列表脱敏 appSecret，避免明文返回
        if (p.getRecords() != null) {
            p.getRecords().forEach(s -> s.setAppSecret(maskAppSecret(s.getAppSecret())));
        }
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "获取所有学校（不分页）")
    @GetMapping("/all")
    public CommonResult<?> all() {
        List<School> schools = schoolService.list();
        // 安全修复: 脱敏 appSecret
        if (schools != null) {
            schools.forEach(s -> s.setAppSecret(maskAppSecret(s.getAppSecret())));
        }
        return CommonResult.ok(schools);
    }

    @Operation(summary = "创建学校")
    @PostMapping
    @com.feige.web.security.RateLimit(key = "user", limit = 5, window = 300, name = "admin-school-create")
    public CommonResult<School> create(@RequestBody School school) {
        // 学校注册表是平台级事实：登录只签发 ROLE_ADMIN（校级管理员同样是它），类级
        // hasAnyRole('ADMIN','SUPER_ADMIN') 对校级管理员恒真 ⇒ 他可以建/改/删**别校**记录，
        // 包括覆写他校的 appSecret。同仓 AdminSecondhandController 的结算模式开关已有这道
        // 平台管理员断言，这里补齐（读接口不动：校级页面要能看自己学校的档案）。
        if (!com.feige.common.security.SecurityUtils.isSuperAdmin()) {
            return CommonResult.fail(ErrorCode.FORBIDDEN, "学校注册表仅平台管理员可维护");
        }
        if (school.getSchoolName() == null || school.getSchoolName().isBlank()) {
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "学校名称不能为空");
        }
        // 安全修复: 保存前对 appSecret 加密（SchoolServiceImpl.save 已覆写加密逻辑）
        // C表#20修复: 显式字段白名单 — 客户端仅能设置业务字段，
        // 主键(schoolId)与审计时间(createTime)一律服务端管理
        School toSave = whitelist(school);
        schoolService.save(toSave);
        // 返回时脱敏
        toSave.setAppSecret(maskAppSecret(toSave.getAppSecret()));
        // E2-5修复: 学校增删必须可追溯 — 记录操作者+目标
        log.info("管理员创建学校: {}, operator={}", toSave.getSchoolName(),
                com.feige.common.security.SecurityUtils.getCurrentUserId());
        return CommonResult.ok(toSave, "创建成功");
    }

    @Operation(summary = "更新学校信息")
    @PutMapping("/{schoolId}")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-school-update")
    public CommonResult<Void> update(@PathVariable Integer schoolId, @RequestBody School school) {
        if (!com.feige.common.security.SecurityUtils.isSuperAdmin()) {
            return CommonResult.fail(ErrorCode.FORBIDDEN, "学校注册表仅平台管理员可维护");
        }
        School existing = schoolService.getById(schoolId);
        if (existing == null) {
            return CommonResult.fail(ErrorCode.NOT_FOUND, "学校不存在");
        }
        // C表#20修复: 显式字段白名单 — 路径拥有身份，主键/审计时间不可由客户端设定
        School toUpdate = whitelist(school);
        toUpdate.setSchoolId(schoolId);
        schoolService.updateById(toUpdate);
        // E2-5修复: 学校变更必须可追溯 — 记录操作者+目标
        log.info("管理员更新学校: {} -> {}, operator={}", schoolId, school.getSchoolName(),
                com.feige.common.security.SecurityUtils.getCurrentUserId());
        return CommonResult.ok(null, "更新成功");
    }

    /**
     * C表#20修复: Mass Assignment 白名单拷贝 — 仅允许客户端设置以下业务字段:
     * schoolName / appId / appSecret / schoolLogo / state；
     * schoolId（主键）与 createTime（审计时间）不在拷贝范围内。
     */
    private static School whitelist(School input) {
        School clean = new School();
        clean.setSchoolName(input.getSchoolName());
        clean.setAppId(input.getAppId());
        clean.setAppSecret(input.getAppSecret());
        clean.setSchoolLogo(input.getSchoolLogo());
        clean.setState(input.getState());
        return clean;
    }

    @Operation(summary = "删除学校")
    @DeleteMapping("/{schoolId}")
    @com.feige.web.security.RateLimit(key = "user", limit = 5, window = 300, name = "admin-school-delete")
    public CommonResult<Void> delete(@PathVariable Integer schoolId) {
        if (!com.feige.common.security.SecurityUtils.isSuperAdmin()) {
            return CommonResult.fail(ErrorCode.FORBIDDEN, "学校注册表仅平台管理员可维护");
        }
        School existing = schoolService.getById(schoolId);
        if (existing == null) {
            return CommonResult.fail(ErrorCode.NOT_FOUND, "学校不存在");
        }
        schoolService.removeById(schoolId);
        // E2-5修复: 学校删除必须可追溯 — 记录操作者+目标
        log.info("管理员删除学校: {} ({}), operator={}", schoolId, existing.getSchoolName(),
                com.feige.common.security.SecurityUtils.getCurrentUserId());
        return CommonResult.ok(null, "删除成功");
    }

    /**
     * 安全修复: 对 appSecret 进行脱敏处理
     * 管理端列表/创建返回时，仅显示前4位+****，避免完整密钥泄露
     */
    private String maskAppSecret(String appSecret) {
        if (appSecret == null || appSecret.isEmpty()) {
            return appSecret;
        }
        if (appSecret.length() <= 8) {
            return "****";
        }
        return appSecret.substring(0, 4) + "****" + appSecret.substring(appSecret.length() - 4);
    }
}
