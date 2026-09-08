package com.feige.web.controller.admin;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.user.entity.UserSchool;
import com.feige.service.domain.user.service.UserSchoolService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * T4.6: 管理后台 — 学生/校友认证审核控制器
 *
 * 状态机: 0=待审核 → 1=已通过 / 2=已拒绝
 *
 * 路径: /v1/admin/certification
 * 权限: 仅 ROLE_ADMIN 可访问
 *
 * 契约（写入 api-contracts.md）:
 *   GET  /v1/admin/certification/list          — 分页查询认证申请列表
 *   GET  /v1/admin/certification/{id}          — 查看认证详情
 *   POST /v1/admin/certification/{id}/approve  — 审核通过
 *   POST /v1/admin/certification/{id}/reject   — 审核驳回（含驳回原因）
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin/certification")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-认证审核", description = "学生/校友认证审核接口")
public class AdminCertificationController {

    private final UserSchoolService userSchoolService;

    @Operation(summary = "认证申请列表（分页）")
    @GetMapping("/list")
    public CommonResult<PageResult<com.feige.web.vo.AdminCertificationVO>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(required = false) Integer state) {
        // V2复审修复(V2-2): 复用用户侧脱敏口径的 pageVerifications 会导致管理端只能看到
        // 姓名掩码、idCardUrl 恒为 null，管理员无法审核。改用管理端专用查询：
        // realName/idCardUrl 解密为明文返回（本控制器整体 @PreAuthorize("hasRole('ADMIN')")），
        // 用户侧接口脱敏行为不受影响。
        var p = userSchoolService.pageVerificationsForAdmin(page, pageSize, schoolId, state);
        // 收尾修复: 实体 idCardUrl 带 @JsonIgnore(用户侧脱敏)，管理端审核需查验证件照，
        // 改用管理端专用 VO 返回（实体到 VO 映射，含 idCardUrl）
        var voPage = p.convert(com.feige.web.vo.AdminCertificationVO::from);
        return CommonResult.ok(PageResult.of(voPage.getRecords(), voPage.getTotal(),
                voPage.getCurrent(), voPage.getSize()));
    }

    @Operation(summary = "认证申请详情")
    @GetMapping("/{id}")
    public CommonResult<com.feige.web.vo.AdminCertificationVO> detail(@PathVariable String id) {
        // V2复审修复(V2-2): getById 直取实体返回的是 AES-GCM 加密密文（realName/idCardUrl
        // 写入时已加密），管理端渲染为乱码且构成密文泄露面。改走管理端专用解密查询。
        UserSchool record = userSchoolService.getVerificationDetailForAdmin(id);
        if (record == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "认证记录不存在");
        }
        return CommonResult.ok(com.feige.web.vo.AdminCertificationVO.from(record));
    }

    @Operation(summary = "审核通过")
    @PostMapping("/{id}/approve")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-cert-approve")
    public CommonResult<Void> approve(@PathVariable String id) {
        userSchoolService.reviewVerification(id, true, null);
        log.info("认证审核通过: id={}", id);
        return CommonResult.ok(null, "审核已通过");
    }

    @Operation(summary = "审核驳回")
    @PostMapping("/{id}/reject")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-cert-reject")
    public CommonResult<Void> reject(
            @PathVariable String id,
            @RequestParam(required = false) String reason) {
        String rejectReason = reason != null && !reason.isBlank() ? reason : "不符合认证条件";
        userSchoolService.reviewVerification(id, false, rejectReason);
        log.info("认证审核驳回: id={}, reason={}", id, rejectReason);
        return CommonResult.ok(null, "审核已驳回");
    }

}
