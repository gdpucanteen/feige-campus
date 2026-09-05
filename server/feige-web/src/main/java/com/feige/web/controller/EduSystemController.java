package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.security.RsaUtils;
import com.feige.service.domain.course.service.EduSystemService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import com.feige.web.util.RequestAttributes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * B13/S1修复: 教务系统密码安全加固
 * 1. 限制密码长度，防止超长密码攻击
 * 2. 日志中不记录密码明文
 * 3. 强制HTTPS传输（生产环境）
 */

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
    private final RsaUtils rsaUtils;

    @Operation(summary = "获取教务系统登录验证码")
    @GetMapping("/captcha")
    public CommonResult<EduSystemService.CaptchaResult> getCaptcha() {
        return CommonResult.ok(eduSystemService.getCaptcha());
    }

    @Operation(summary = "登录教务系统并导入课表")
    @PostMapping("/login-import")
    @com.feige.web.security.RateLimit(key = "user", limit = 3, window = 300, name = "edu-login-import")
    public CommonResult<List<Map<String, Object>>> loginImport(
            @RequestBody EduSystemService.LoginRequest req,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            return CommonResult.fail(ErrorCode.UNAUTHORIZED, "未登录");
        }
        // B13/S1修复: 入参校验 — 防止空密码或超长密码
        // P2-1修复: 前端 RSA 加密密码后传输，后端先解密再使用
        if (req.getPassword() == null || req.getPassword().isEmpty()) {
            return CommonResult.fail(ErrorCode.BAD_REQUEST, "教务系统密码不能为空");
        }
        // RSA 加密后的 Base64 密文约 344 字符（2048位密钥），放宽上限
        if (req.getPassword().length() > 512) {
            return CommonResult.fail(ErrorCode.BAD_REQUEST, "密码长度异常，请检查输入");
        }
        // P2-1: 解密 RSA 加密的密码
        String plainPassword;
        try {
            plainPassword = rsaUtils.decrypt(req.getPassword());
        } catch (Exception e) {
            log.warn("教务系统密码 RSA 解密失败: userId={}, error={}", userId, e.getMessage());
            return CommonResult.fail(ErrorCode.BAD_REQUEST, "密码解密失败，请刷新页面重试");
        }
        if (plainPassword.isEmpty()) {
            return CommonResult.fail(ErrorCode.BAD_REQUEST, "教务系统密码不能为空");
        }
        if (plainPassword.length() > 64) {
            return CommonResult.fail(ErrorCode.BAD_REQUEST, "密码长度异常，请检查输入");
        }
        // 覆盖为解密后的明文密码，后续 Service 层直接使用
        req.setPassword(plainPassword);
        if (req.getUsername() == null || req.getUsername().isEmpty()) {
            return CommonResult.fail(ErrorCode.BAD_REQUEST, "教务系统账号不能为空");
        }
        // B13/S1修复: 日志中绝不记录密码明文，只记录用户名和导入结果
        log.info("教务系统课表导入请求: userId={}, username={}, schoolId={}",
                userId, req.getUsername(), request.getAttribute("schoolId"));
        Object schoolIdObj = request.getAttribute("schoolId");
        Integer schoolId = RequestAttributes.schoolIdInt(schoolIdObj);
        List<Map<String, Object>> courses = eduSystemService.loginAndImport(req, userId, schoolId);
        log.info("教务系统课表导入成功: userId={}, 课程数量={}", userId, courses.size());
        return CommonResult.ok(courses, "课表导入成功");
    }
}
