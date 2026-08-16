package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.security.JwtUtils;
import com.feige.common.security.RsaUtils;
import com.feige.common.security.SecurityUtils;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import com.feige.web.security.PublicApi;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletRequest;

import java.util.Arrays;

/**
 * 认证控制器
 * 替代旧系统 ApiUserController 中的登录逻辑
 *
 * BUG-009修复: 合并两层userType检查为单条件
 * COMPAT-002/004修复: 移除MD5迁移逻辑和import（迁移截止期已过）
 * SEC-RISK-003修复: 管理员白名单改为配置化管理，支持环境变量和Nacos动态配置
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

    // SEC-RISK-003修复: 管理员白名单改为配置化，支持环境变量和Nacos动态配置
    // 格式: "admin1,admin2,admin3" — 生产环境通过Nacos配置中心管理
    @Value("${feige.admin.user-ids:}")
    private String adminUserIds;

    @jakarta.annotation.PostConstruct
    void validateHmacSecret() {
        // S8修复: 使用 SecurityUtils.validateSecret 提取公共逻辑
        SecurityUtils.validateSecret(phoneHmacSecret, "phone.hmac-secret");
    }

    @Operation(summary = "获取RSA公钥")
    @GetMapping("/public-key")
    @PublicApi
    public CommonResult<String> getPublicKey() {
        return CommonResult.ok(rsaUtils.getPublicKeyBase64());
    }

    @Operation(summary = "微信登录")
    @PostMapping("/wx-login")
    @PublicApi
    @RateLimit(key = "ip", limit = 10, window = 60, name = "wx-login")
    public CommonResult<LoginResponse> wxLogin(@Valid @RequestBody WxLoginRequest req) {
        UserService.LoginResult result = userService.loginByWechat(req.getCode(), req.getSchoolAppId());
        return CommonResult.ok(LoginResponse.from(result));
    }

    @Operation(summary = "发送手机验证码")
    @PostMapping("/sms/send")
    @PublicApi
    @RateLimit(key = "ip", limit = 5, window = 60, name = "sms-send")
    public CommonResult<Void> sendSmsCode(@Valid @RequestBody SmsCodeRequest req,
                                           HttpServletRequest httpRequest) {
        String clientIp = httpRequest.getRemoteAddr();
        userService.sendSmsCode(req.getEncryptedPhone(), clientIp);
        return CommonResult.ok(null, "验证码已发送");
    }

    @Operation(summary = "手机号登录(验证码)")
    @PostMapping("/phone-login")
    @PublicApi
    @RateLimit(key = "ip", limit = 10, window = 60, name = "phone-login")
    public CommonResult<LoginResponse> phoneLogin(@Valid @RequestBody PhoneLoginRequest req) {
        UserService.LoginResult result = userService.loginByPhone(req.getEncryptedPhone(), req.getCode());
        return CommonResult.ok(LoginResponse.from(result));
    }

    @Operation(summary = "刷新Token")
    @PostMapping("/refresh")
    @PublicApi
    @RateLimit(key = "ip", limit = 5, window = 60, name = "refresh")
    public CommonResult<RefreshResponse> refresh(@Valid @RequestBody RefreshRequest req) {
        UserService.RefreshResult result = userService.refreshToken(req.getRefreshToken());
        return CommonResult.ok(new RefreshResponse(result.accessToken(), result.refreshToken()));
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

        // 3. 验证密码 — 使用BCrypt安全比较
        if (!StringUtils.hasText(user.getPassword())) {
            log.warn("管理员登录失败: 密码为空 username={}", maskedUsername);
            return CommonResult.fail(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
        }

        if (!passwordEncoder.matches(password, user.getPassword())) {
            // COMPAT-002修复: MD5迁移截止期已过，不再支持MD5旧密码验证
            log.warn("管理员登录失败: 密码错误 username={}", maskedUsername);
            return CommonResult.fail(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
        }

        // 4. 验证是否管理员
        // BUG-009修复: 合并两层userType检查为单条件
        // SEC-RISK-003修复: 管理员白名单从System.getProperty改为@Value配置
        boolean isSuperAdmin = StringUtils.hasText(adminUserIds)
                && Arrays.stream(adminUserIds.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .toList()
                    .contains(user.getUserId());

        // 管理员条件: userType == 9（系统内置管理员）或 (userType >= 3 且 在管理员白名单中)
        if (user.getUserType() != 9 && (user.getUserType() < 3 || !isSuperAdmin)) {
            log.warn("管理员登录失败: 非管理员用户 username={}, userType={}", maskedUsername, user.getUserType());
            return CommonResult.fail(ErrorCode.FORBIDDEN, "无管理员权限");
        }

        // 5. 生成带admin角色的Token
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

    public record RefreshResponse(String accessToken, String refreshToken) {}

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
