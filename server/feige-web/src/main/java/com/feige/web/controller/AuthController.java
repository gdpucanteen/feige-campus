package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.security.JwtUtils;
import com.feige.common.security.RsaUtils;
import com.feige.common.security.SecurityUtils;
import com.feige.common.utils.PasswordUtils;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.feige.web.security.RateLimit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletRequest;

import java.security.MessageDigest;

/**
 * 认证控制器
 * 替代旧系统 ApiUserController 中的登录逻辑
 */
@Slf4j
@RestController
@RequestMapping("/v1/auth")
@RequiredArgsConstructor
@Tag(name = "认证", description = "登录/注册/Token刷新")
public class AuthController {

    private final UserService userService;
    private final RsaUtils rsaUtils;
    private final JwtUtils jwtUtils;
    private final PasswordEncoder passwordEncoder;

    @Value("${phone.hmac-secret}")
    private String phoneHmacSecret;

    @jakarta.annotation.PostConstruct
    void validateHmacSecret() {
        // S8修复: 使用 SecurityUtils.validateSecret 提取公共逻辑
        SecurityUtils.validateSecret(phoneHmacSecret, "phone.hmac-secret");
    }

    @Operation(summary = "获取RSA公钥")
    @GetMapping("/public-key")
    public CommonResult<String> getPublicKey() {
        return CommonResult.ok(rsaUtils.getPublicKeyBase64());
    }

    @Operation(summary = "微信登录")
    @PostMapping("/wx-login")
    @RateLimit(key = "ip", limit = 10, window = 60, name = "wx-login")
    public CommonResult<LoginResponse> wxLogin(@Valid @RequestBody WxLoginRequest req) {
        UserService.LoginResult result = userService.loginByWechat(req.getCode(), req.getSchoolAppId());
        return CommonResult.ok(LoginResponse.from(result));
    }

    @Operation(summary = "发送手机验证码")
    @PostMapping("/sms/send")
    @RateLimit(key = "ip", limit = 5, window = 60, name = "sms-send")
    public CommonResult<Void> sendSmsCode(@Valid @RequestBody SmsCodeRequest req,
                                           HttpServletRequest httpRequest) {
        String clientIp = httpRequest.getRemoteAddr();
        userService.sendSmsCode(req.getEncryptedPhone(), clientIp);
        return CommonResult.ok(null, "验证码已发送");
    }

    @Operation(summary = "手机号登录(验证码)")
    @PostMapping("/phone-login")
    @RateLimit(key = "ip", limit = 10, window = 60, name = "phone-login")
    public CommonResult<LoginResponse> phoneLogin(@Valid @RequestBody PhoneLoginRequest req) {
        UserService.LoginResult result = userService.loginByPhone(req.getEncryptedPhone(), req.getCode());
        return CommonResult.ok(LoginResponse.from(result));
    }

    @Operation(summary = "刷新Token")
    @PostMapping("/refresh")
    @RateLimit(key = "ip", limit = 5, window = 60, name = "refresh")
    public CommonResult<RefreshResponse> refresh(@Valid @RequestBody RefreshRequest req) {
        String accessToken = userService.refreshToken(req.getRefreshToken());
        return CommonResult.ok(new RefreshResponse(accessToken));
    }

    @Operation(summary = "管理员登录")
    @PostMapping("/admin/login")
    @RateLimit(key = "ip", limit = 5, window = 60, name = "admin-login")
    public CommonResult<AdminLoginResponse> adminLogin(@Valid @RequestBody AdminLoginRequest req) {
        // 安全修复: 日志脱敏，不记录完整用户名（可能含手机号）
        String maskedUsername = req.getUsername().length() > 4
                ? req.getUsername().substring(0, 3) + "****" + req.getUsername().substring(req.getUsername().length() - 1)
                : "****";
        log.info("管理员登录请求: username={}", maskedUsername);

        // 1. RSA解密密码 — 不允许回退到明文（安全修复）
        String password;
        try {
            password = rsaUtils.decrypt(req.getEncryptedPassword());
        } catch (Exception e) {
            log.warn("管理员登录失败: RSA解密失败 username={}", maskedUsername);
            return CommonResult.fail(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
        }

        // 2. 查询用户 — 安全修复: 使用phoneHash而非明文phone查询
        // 先按userId查询，未找到则按手机号HMAC哈希查询
        // 安全修复: 使用MyBatis-Plus Wrapper条件构建，不使用SQL拼接
        User user = userService.getOne(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<User>()
                .eq(User::getUserId, req.getUsername()), false);

        if (user == null) {
            // 尝试按手机号查询 — 计算HMAC哈希
            String phoneHash = RsaUtils.hmacSha256(req.getUsername(), phoneHmacSecret);
            user = userService.getOne(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<User>()
                    .eq(User::getPhoneHash, phoneHash), false);
        }

        if (user == null) {
            log.warn("管理员登录失败: 用户不存在 username={}", maskedUsername);
            return CommonResult.fail(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
        }

        // 3. 验证密码 — 使用BCrypt安全比较（安全修复：不再使用明文比较）
        if (!StringUtils.hasText(user.getPassword())) {
            log.warn("管理员登录失败: 密码为空 username={}", maskedUsername);
            return CommonResult.fail(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
        }
        
        if (!passwordEncoder.matches(password, user.getPassword())) {
            // Bug Fix: 支持MD5旧密码渐进式迁移
            // 如果存储的密码是MD5格式（32位十六进制），尝试MD5验证
            if (PasswordUtils.isMd5Hash(user.getPassword()) && PasswordUtils.md5Hex(password).equalsIgnoreCase(user.getPassword())) {
                // MD5验证通过，渐进式迁移为BCrypt
                String bcryptHash = passwordEncoder.encode(password);
                user.setPassword(bcryptHash);
                user.setUpdateTime(java.time.LocalDateTime.now());
                userService.updateById(user);
                log.info("管理员密码已从MD5迁移为BCrypt: userId={}", user.getUserId());
            } else {
                log.warn("管理员登录失败: 密码错误 username={}", maskedUsername);
                return CommonResult.fail(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
            }
        }

        // 4. 验证是否管理员
        // 修复 Sec-H7: userType>=3 不等于管理员，需额外检查管理员白名单或 isAdmin 标记
        // 管理员条件: (userType >= 3 且 userId 在管理员列表中) 或者 userId 在超级管理员白名单中
        // 超级管理员白名单（可在配置文件中扩展）
        if (user.getUserType() < 3) {
            log.warn("管理员登录失败: 权限不足 username={}, userType={}", maskedUsername, user.getUserType());
            return CommonResult.fail(ErrorCode.FORBIDDEN, "无管理员权限");
        }
        // 二次验证: userType>=3 仅代表已认证用户，还需检查是否被标记为管理员
        // 这里通过 userId 是否在管理员配置列表中来判断（生产环境建议用独立的角色表）
        String adminUserIds = System.getProperty("feige.admin.userIds", 
                System.getenv().getOrDefault("FEIGE_ADMIN_USER_IDS", ""));
        // 修复Bug#16: split后trim空白字符，防止配置 "admin1, admin2" 中 admin2 匹配失败
        boolean isSuperAdmin = StringUtils.hasText(adminUserIds) 
                && java.util.Arrays.stream(adminUserIds.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .toList()
                    .contains(user.getUserId());
        // userType == 9 为系统内置管理员标记
        if (user.getUserType() != 9 && !isSuperAdmin) {
            log.warn("管理员登录失败: 非管理员用户 username={}, userType={}", maskedUsername, user.getUserType());
            return CommonResult.fail(ErrorCode.FORBIDDEN, "无管理员权限");
        }

        // 5. 生成带admin角色的Token
        // Bug#89修复: schoolId可能为null，防止自动拆箱NPE
        long adminSchoolId = user.getSchoolId() != null ? user.getSchoolId() : 0;
        String accessToken = jwtUtils.generateAccessToken(user.getUserId(), "admin", adminSchoolId);
        String refreshToken = jwtUtils.generateRefreshToken(user.getUserId());

        log.info("管理员登录成功: userId={}", user.getUserId());

        return CommonResult.ok(new AdminLoginResponse(
                accessToken,
                refreshToken,
                user.getUserId(),
                user.getNickName(),
                user.getHeadimgUrl(),
                adminSchoolId
        ));
    }

    // ========== DTO ==========
    @Data
    public static class WxLoginRequest {
        @NotBlank private String code;
        private String schoolAppId;
    }

    @Data
    public static class PhoneLoginRequest {
        @NotBlank private String encryptedPhone;
        @NotBlank private String code;
    }

    @Data
    public static class SmsCodeRequest {
        @NotBlank private String encryptedPhone;
    }

    @Data
    public static class RefreshRequest {
        @NotBlank private String refreshToken;
    }

    public record LoginResponse(String accessToken, String refreshToken,
                                 String userId, String nickname, String avatarUrl,
                                 long schoolId) {
        static LoginResponse from(UserService.LoginResult r) {
            return new LoginResponse(
                    r.accessToken(), r.refreshToken(),
                    r.user().getUserId(), r.user().getNickName(), r.user().getHeadimgUrl(),
                    r.user().getSchoolId() != null ? r.user().getSchoolId() : 0
            );
        }
    }

    public record RefreshResponse(String accessToken) {}

    @Data
    public static class AdminLoginRequest {
        @NotBlank private String username;
        @NotBlank private String encryptedPassword;
    }

public record AdminLoginResponse(
String accessToken,
String refreshToken,
String userId,
String nickname,
String avatarUrl,
long schoolId
) {}

}
