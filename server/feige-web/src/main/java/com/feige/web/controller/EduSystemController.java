package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.course.service.EduSystemService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 教务系统导入控制器
 * 路径: /v1/edu-system
 * 功能: 获取登录验证码 / 登录并导入课表
 */
@Slf4j
@RestController
@RequestMapping("/v1/edu-system")
@RequiredArgsConstructor
@Tag(name = "教务系统导入", description = "正方教务系统账号登录导入课表")
public class EduSystemController {

    private final EduSystemService eduSystemService;

    @Operation(summary = "获取教务系统登录验证码")
    @GetMapping("/captcha")
    public CommonResult<EduSystemService.CaptchaResult> getCaptcha() {
        return CommonResult.ok(eduSystemService.getCaptcha());
    }

    @Operation(summary = "登录教务系统并导入课表")
    @PostMapping("/login-import")
    public CommonResult<List<Map<String, Object>>> loginImport(
            @RequestBody EduSystemService.LoginRequest req,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            return CommonResult.fail(ErrorCode.UNAUTHORIZED, "未登录");
        }
        Object schoolIdObj = request.getAttribute("schoolId");
        Integer schoolId = schoolIdObj != null ? ((Number) schoolIdObj).intValue() : null;
        List<Map<String, Object>> courses = eduSystemService.loginAndImport(req, userId, schoolId);
        return CommonResult.ok(courses, "课表导入成功");
    }
}
