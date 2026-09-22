package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.constant.CommonConstants;
import com.feige.common.security.JwtUtils;
import com.feige.common.security.RsaUtils;
import com.feige.common.security.SecurityUtils;
import com.feige.common.security.TotpUtils;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import com.feige.web.security.CaptchaService;
import com.feige.web.security.PublicApi;
import com.feige.web.security.RateLimit;
// BUG-J修复: adminLogin 需要标注 @PublicApi，与 SecurityConfig permitAll 保持一致
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletRequest;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 认证控制器
 * 替代旧系统 ApiUserController 中的登录逻辑
 *
 * BUG-009修复: 合并两层userType检查为单条件
 * COMPAT-002/004修复: 移除MD5迁移逻辑和import（迁移截止期已过）
 * SEC-RISK-003修复: 管理员白名单改为配置化管理，支持环境变量和Nacos动态配置
 *
 * Bug #45修复: 管理员2FA（双因素认证）
 * - 管理员首次登录后可设置 TOTP 2FA
 * - 设置后，后续登录需要两步：密码验证 + TOTP验证码
 * - TOTP密钥存储在 Redis 中，无需新增数据库表
 * - 支持备用码（单次使用，防止丢失手机无法登录）
 */
@Slf4j
@RestController
@RequestMapping("/v1/auth")
@RequiredArgsConstructor
@Tag(name = "认证", description = "登录/注册/Token刷新/2FA")
public class AuthController {

    private final UserService userService;
    private final RsaUtils rsaUtils;
    private final JwtUtils jwtUtils;
    private final PasswordEncoder passwordEncoder;
    private final TotpUtils totpUtils;
    private final StringRedisTemplate redisTemplate;
    // E1修复: 登出接线 — blacklistToken 此前为零调用死代码
    private final com.feige.web.security.JwtBlacklistService jwtBlacklistService;
    // 收尾14修复: 管理员登录成功写 bbs_loginrecord（原全链路管理员登录无写入方）
    private final com.feige.service.domain.user.service.LoginRecordService loginRecordService;
    // V58: 管理员登录图形验证码 + 忘记密码
    private final CaptchaService captchaService;

    @Value("${phone.hmac-secret}")
    private String phoneHmacSecret;

    // SEC-RISK-003修复: 管理员白名单改为配置化，支持环境变量和Nacos动态配置
    // 格式: "admin1,admin2,admin3" — 生产环境通过Nacos配置中心管理
    @Value("${feige.admin.user-ids:}")
    private String adminUserIds;

    // Bug #45修复: Redis Key 前缀（命名含 SECRET_KEY 为历史遗留——这是 Redis 键前缀而非凭据）
    private static final String TOTP_SECRET_KEY_PREFIX = "admin:totp:secret:";      // 管理员TOTP密钥的Redis键前缀
    private static final String TOTP_ENABLED_KEY = "admin:totp:enabled:";    // 管理员是否已启用2FA
    private static final String TOTP_BACKUP_CODES_KEY = "admin:totp:backup:"; // 备用码
    private static final String ADMIN_LOGIN_PENDING_KEY = "admin:login:pending:"; // 登录待验证(密码已通过，待TOTP)
    private static final long LOGIN_PENDING_TTL = 300; // 5分钟内完成TOTP验证
    private static final SecureRandom BACKUP_CODE_RANDOM = new SecureRandom();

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
        // P2-7: 邀请绑定 — 失败不影响登录主流程
        if (req.getInviteCode() != null && !req.getInviteCode().isBlank()) {
            try { userService.bindInviter(result.user().getUserId(), req.getInviteCode().trim()); }
            catch (Exception e) { log.warn("邀请绑定失败: invitee={}, err={}", result.user().getUserId(), e.getMessage()); }
        }
        return CommonResult.ok(LoginResponse.from(result));
    }

    @Operation(summary = "发送手机验证码")
    @PostMapping("/sms/send")
    @PublicApi
    @RateLimit(key = "ip", limit = 5, window = 60, name = "sms-send")
    public CommonResult<Void> sendSmsCode(@Valid @RequestBody SmsCodeRequest req,
                                           HttpServletRequest httpRequest) {
        // 收尾15修复: 经可信代理解析真实客户端IP（原 getRemoteAddr 在 Nginx 后恒为代理IP，
        // 短信限频对全部来源共用一个桶，攻击者可无限触发短信）
        String clientIp = com.feige.common.utils.ClientIpUtils.getClientIp(httpRequest);
        userService.sendSmsCode(req.getEncryptedPhone(), clientIp);
        return CommonResult.ok(null, "验证码已发送");
    }

    @Operation(summary = "手机号登录(验证码)")
    @PostMapping("/phone-login")
    @PublicApi
    @RateLimit(key = "ip", limit = 10, window = 60, name = "phone-login")
    public CommonResult<LoginResponse> phoneLogin(@Valid @RequestBody PhoneLoginRequest req) {
        UserService.LoginResult result = userService.loginByPhone(req.getEncryptedPhone(), req.getCode());
        // P2-7: 邀请绑定 — 失败不影响登录主流程
        if (req.getInviteCode() != null && !req.getInviteCode().isBlank()) {
            try { userService.bindInviter(result.user().getUserId(), req.getInviteCode().trim()); }
            catch (Exception e) { log.warn("邀请绑定失败: invitee={}, err={}", result.user().getUserId(), e.getMessage()); }
        }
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

    /**
     * E1修复: 登出 — 吊销当前 access token + 删除服务端 refresh token。
     *
     * 安全语义:
     * - 不标注 @PublicApi: SecurityConfig 的 PublicApiAuthorizationManager 对未标注接口要求认证，
     *   匿名调用直接 401（绝不能 permitAll，否则等于开放免费DoS/他人吊销面）
     * - access token 加入 JwtBlacklistService（TTL = 剩余有效期），JwtAuthenticationFilter
     *   的 isTokenValid 消费黑名单 → 原 token 立即失效
     * - 删除 Redis 中的 refresh token（CommonConstants.REFRESH_TOKEN_KEY + userId）→ 无法继续换发
     * - 黑名单写入失败不阻塞登出响应（refresh 已删，access 最多存活至自然过期；记 error 人工可查）
     */
    @Operation(summary = "退出登录", description = "吊销当前访问令牌并删除刷新令牌；需携带有效的 Bearer Token")
    @PostMapping("/logout")
    @RateLimit(key = "user", limit = 10, window = 60, name = "logout")
    public CommonResult<Void> logout(jakarta.servlet.http.HttpServletRequest httpRequest) {
        String token = extractBearerToken(httpRequest);
        String userId = (String) httpRequest.getAttribute("userId");
        if (!org.springframework.util.StringUtils.hasText(token) || userId == null) {
            // 理论上到不了这里（未认证已被 Security 层拦截），防御性返回成功避免信息泄露
            return CommonResult.ok(null, "已退出登录");
        }
        try {
            com.auth0.jwt.interfaces.DecodedJWT jwt = jwtUtils.verify(token);
            long remainingSeconds = jwt.getExpiresAt() != null
                    ? (jwt.getExpiresAt().getTime() - System.currentTimeMillis()) / 1000
                    : 0;
            if (remainingSeconds > 0) {
                // 接线 JwtBlacklistService.blacklistToken（原死代码）
                jwtBlacklistService.blacklistToken(token, remainingSeconds);
            }
        } catch (Exception e) {
            // 验签失败（已过期/伪造）无需入黑名单；不阻断登出
            log.warn("登出时 access token 验证失败，跳过黑名单: userId={}, err={}", userId, e.getMessage());
        }
        // 删除服务端 refresh token — 阻断 token 续期通道
        redisTemplate.delete(CommonConstants.REFRESH_TOKEN_KEY + userId);
        log.info("用户登出成功: userId={}", userId);
        return CommonResult.ok(null, "已退出登录");
    }

    /** 从 Authorization 头提取 Bearer Token（与 JwtAuthenticationFilter 同口径） */
    private String extractBearerToken(jakarta.servlet.http.HttpServletRequest request) {
        String bearer = request.getHeader("Authorization");
        if (org.springframework.util.StringUtils.hasText(bearer) && bearer.startsWith("Bearer ")) {
            return bearer.substring(7);
        }
        return null;
    }

    /**
     * 管理员登录（第一步：密码验证）
     *
     * Bug #45修复: 如果管理员已启用2FA，密码验证通过后返回 pendingToken，
     * 客户端需用 pendingToken + TOTP验证码调用 /admin/2fa/verify 完成登录。
     * 如果未启用2FA，直接返回Token（兼容原有流程）。
     */
@PublicApi  // BUG-J修复: 与 SecurityConfig permitAll("/v1/auth/admin/login") 保持一致
@GetMapping("/admin/captcha")
@RateLimit(key = "ip", limit = 20, window = 60, name = "admin-captcha")
@Operation(summary = "获取管理员登录图形验证码", description = "返回 captchaKey 与 SVG 图片(data URI)，3分钟有效，一次性消费")
public CommonResult<CaptchaService.CaptchaIssue> getAdminCaptcha() {
    return CommonResult.ok(captchaService.issue());
}

    @PublicApi
    @PostMapping("/admin/forgot-password/verify")
    @RateLimit(key = "ip", limit = 5, window = 300, name = "admin-forgot-verify")
    @Operation(summary = "忘记密码-校验账号并返回密保问题", description = "图形验证码校验通过后返回该账号的密保问题；未设置密保时返回空数组（前端引导联系管理员）")
    public CommonResult<ForgotPasswordVerifyResponse> verifyForgotPassword(@Valid @RequestBody ForgotPasswordSendRequest req) {
        String maskedUsername = maskUsername(req.getUsername());
        // 1. 图形验证码一次性校验（错误不细分原因，防探测）
        if (!captchaService.verifyAndConsume(req.getCaptchaKey(), req.getCaptchaCode())) {
            log.warn("忘记密码校验失败: 图形验证码错误 username={}", maskedUsername);
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "图形验证码错误或已过期，请刷新后重试");
        }
        // 2. 定位账号 + 管理员资格 + 密保已设置 三重校验；不满足时返回空问题列表（前端引导联系管理员）
        User user = findAdminLoginUser(req.getUsername());
        if (user != null && isEligibleAdmin(user)
                && StringUtils.hasText(user.getSecQuestion1()) && StringUtils.hasText(user.getSecQuestion2())) {
            return CommonResult.ok(new ForgotPasswordVerifyResponse(user.getSecQuestion1(), user.getSecQuestion2()));
        }
        log.warn("忘记密码校验: 账号不存在/非管理员/未设置密保 username={}", maskedUsername);
        return CommonResult.ok(new ForgotPasswordVerifyResponse("", ""));
    }

    @PublicApi
    @PostMapping("/admin/forgot-password/reset")
    @RateLimit(key = "ip", limit = 5, window = 300, name = "admin-forgot-reset")
    @Operation(summary = "忘记密码-重置密码", description = "密保答案校验通过后重置密码；新密码需 RSA 加密传输；答案错误累计 5 次锁定 30 分钟")
    public CommonResult<Void> resetForgotPassword(@Valid @RequestBody ForgotPasswordResetRequest req) {
        String maskedUsername = maskUsername(req.getUsername());
        // 1. 定位账号 + 管理员资格校验（重置步骤可给出明确失败原因，此时不存在枚举问题）
        User user = findAdminLoginUser(req.getUsername());
        if (user == null) {
            return CommonResult.fail(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
        }
        if (!isEligibleAdmin(user)) {
            log.warn("忘记密码重置拒绝: 非管理员账号 username={}", maskedUsername);
            return CommonResult.fail(ErrorCode.FORBIDDEN, "该账号无管理员权限");
        }
        // 2. 密保答案防爆破: 按账号计数，30 分钟窗口内错 5 次即锁定
        String attemptKey = "forgot-pwd:attempt:" + user.getUserId();
        Long attempts = redisTemplate.opsForValue().increment(attemptKey);
        if (attempts != null && attempts == 1) {
            redisTemplate.expire(attemptKey, Duration.ofMinutes(30));
        }
        if (attempts != null && attempts > 5) {
            log.warn("忘记密码重置拒绝: 答案错误次数过多 username={}", maskedUsername);
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "错误次数过多，请30分钟后重试");
        }
        // 3. 密保答案校验（BCrypt 常量时间比较；两题都必须正确）
        String answer1 = req.getAnswer1() == null ? "" : req.getAnswer1().trim();
        String answer2 = req.getAnswer2() == null ? "" : req.getAnswer2().trim();
        boolean ok1 = StringUtils.hasText(user.getSecAnswer1())
                && passwordEncoder.matches(answer1, user.getSecAnswer1());
        boolean ok2 = StringUtils.hasText(user.getSecAnswer2())
                && passwordEncoder.matches(answer2, user.getSecAnswer2());
        if (!ok1 || !ok2) {
            log.warn("忘记密码重置失败: 密保答案错误 username={}, attempts={}", maskedUsername, attempts);
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "密保答案不正确");
        }
        redisTemplate.delete(attemptKey);
        // 4. RSA解密新密码 + 强度校验（8~64位）+ BCrypt 编码落库
        String newPassword;
        try {
            newPassword = rsaUtils.decrypt(req.getEncryptedNewPassword());
        } catch (Exception e) {
            log.warn("忘记密码重置失败: 新密码RSA解密错误 username={}", maskedUsername);
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "密码解密失败，请重新操作");
        }
        if (newPassword.length() < 8 || newPassword.length() > 64) {
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "新密码长度需在8~64位之间");
        }
        User update = new User().setUserId(user.getUserId())
                .setPassword(passwordEncoder.encode(newPassword))
                .setUpdateTime(java.time.LocalDateTime.now());
        if (!userService.updateById(update)) {
            return CommonResult.fail(ErrorCode.SYSTEM_ERROR, "重置失败，请稍后重试");
        }
        // 5. 清除该账号可能存在的登录中间态（TOTP 待验证）
        redisTemplate.delete(ADMIN_LOGIN_PENDING_KEY + user.getUserId());
        log.info("忘记密码重置成功: username={}", maskedUsername);
        return CommonResult.ok();
    }

    /** 用户名脱敏（忘记密码日志用） */
    private String maskUsername(String username) {
        if (username == null) return "****";
        return username.length() > 4
                ? username.substring(0, 3) + "****" + username.substring(username.length() - 1)
                : "****";
    }

    /**
     * 按用户名定位登录账号 — 与 adminLogin 同一查询口径：
     * 11位纯数字按手机号 HMAC 哈希查询（回退 userId），其余按 userId 查询
     */
    private User findAdminLoginUser(String username) {
        boolean isPhoneFormat = username.matches("\\d{11}");
        if (isPhoneFormat) {
            String phoneHash = RsaUtils.hmacSha256(username, phoneHmacSecret);
            User user = userService.getOne(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<User>()
                    .eq(User::getPhoneHash, phoneHash), false);
            if (user == null) {
                user = userService.getOne(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<User>()
                        .eq(User::getUserId, username), false);
            }
            return user;
        }
        return userService.getOne(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<User>()
                .eq(User::getUserId, username), false);
    }

    /** 管理员资格: userType == 9（系统内置）或 (userType >= 3 且 在管理员白名单中) */
    private boolean isEligibleAdmin(User user) {
        int userType = user.getUserType() != null ? user.getUserType() : 0;
        boolean isSuperAdmin = StringUtils.hasText(adminUserIds)
                && Arrays.stream(adminUserIds.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .toList()
                    .contains(user.getUserId());
        return userType == 9 || (userType >= 3 && isSuperAdmin);
    }

    @Operation(summary = "管理员登录(第一步:密码验证)")
    @PublicApi  // BUG-J修复: 与 SecurityConfig permitAll("/v1/auth/admin/login") 保持一致
    @PostMapping("/admin/login")
    @RateLimit(key = "ip", limit = 5, window = 60, name = "admin-login")
    public CommonResult<?> adminLogin(@Valid @RequestBody AdminLoginRequest req,
                                      HttpServletRequest httpRequest) {
        // V58: 图形验证码一次性校验 — 前置于密码解密/账号查询（廉价检查先走，抬高爆破成本）
        if (!captchaService.verifyAndConsume(req.getCaptchaKey(), req.getCaptchaCode())) {
            log.warn("管理员登录失败: 图形验证码错误或已过期");
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "图形验证码错误或已过期，请刷新后重试");
        }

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
        // SEC-AUTH-01修复: 根据用户名格式决定查询方式，避免无效的第一次查询
        User user;
        boolean isPhoneFormat = req.getUsername().matches("\\d{11}");
        if (isPhoneFormat) {
            // 用户名是11位数字，按手机号查询 — 计算HMAC哈希
            String phoneHash = RsaUtils.hmacSha256(req.getUsername(), phoneHmacSecret);
            user = userService.getOne(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<User>()
                    .eq(User::getPhoneHash, phoneHash), false);
            // 手机号查询失败时再尝试 userId 查询（兼容场景）
            if (user == null) {
                user = userService.getOne(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<User>()
                        .eq(User::getUserId, req.getUsername()), false);
            }
        } else {
            // 用户名非手机号格式，直接按 userId 查询
            user = userService.getOne(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<User>()
                    .eq(User::getUserId, req.getUsername()), false);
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

        // 收尾14修复: 封禁/注销账号拒绝管理员登录 — 密码已验证通过，
        // 此处可给出具体原因（对齐 UserServiceImpl 的 userState 口径: 0正常/1禁言/2封禁/3注销冷静期/4已注销）
        int userState = user.getUserState() != null ? user.getUserState() : 0;
        if (userState == 2) {
            log.warn("管理员登录失败: 账号被封禁 userId={}", user.getUserId());
            return CommonResult.fail(ErrorCode.USER_BANNED, "账号已被封禁，请联系管理员");
        }
        if (userState == 3 || userState == 4) {
            log.warn("管理员登录失败: 账号已注销 userId={}", user.getUserId());
            return CommonResult.fail(ErrorCode.USER_BANNED, "该账号已注销");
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
        // 收尾14修复: userType 为 Integer，DB 存 null 时原 `!= 9` 拆箱抛 NPE（500而非401）
        int userType = user.getUserType() != null ? user.getUserType() : 0;
        if (userType != 9 && (userType < 3 || !isSuperAdmin)) {
            // SEC-AUTH-02修复: 统一返回 UNAUTHORIZED + "用户名或密码错误"，防止攻击者通过不同返回码判断用户是否存在
            log.warn("管理员登录失败: 非管理员用户 username={}, userType={}", maskedUsername, user.getUserType());
            return CommonResult.fail(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
        }

        // 5. Bug #45修复: 检查是否已启用2FA
        Boolean twoFactorEnabled = redisTemplate.hasKey(TOTP_ENABLED_KEY + user.getUserId());
        if (Boolean.TRUE.equals(twoFactorEnabled)) {
            // 已启用2FA：生成 pendingToken，客户端需继续调用 /admin/2fa/verify
            String pendingToken = UUID.randomUUID().toString().replace("-", "");
            redisTemplate.opsForValue().set(
                    ADMIN_LOGIN_PENDING_KEY + pendingToken,
                    user.getUserId(),
                    LOGIN_PENDING_TTL,
                    TimeUnit.SECONDS
            );
            log.info("管理员登录第一步通过(等待2FA验证): userId={}", user.getUserId());
            return CommonResult.ok(new AdminLoginPendingResponse(pendingToken, true));
        }

        // 6. 未启用2FA：直接返回Token（兼容原有流程）
        return generateAndReturnTokens(user, httpRequest);
    }

    /**
     * Bug #45修复: 管理员2FA设置
     * 生成 TOTP 密钥和 otpauth URL，管理员用 Google Authenticator 扫描绑定
     */
    @Operation(summary = "管理员2FA设置(生成TOTP密钥)")
    @PostMapping("/admin/2fa/setup")
    @RateLimit(key = "user", limit = 3, window = 300, name = "2fa-setup")
    public CommonResult<TwoFactorSetupResponse> setup2FA() {
        String userId = SecurityUtils.getCurrentUserId();
        if (userId == null) {
            return CommonResult.fail(ErrorCode.UNAUTHORIZED, "请先登录");
        }
        if (!SecurityUtils.isAdmin()) {
            return CommonResult.fail(ErrorCode.FORBIDDEN, "仅管理员可设置二次验证");
        }

        // 检查是否已设置
        String existingSecret = redisTemplate.opsForValue().get(TOTP_SECRET_KEY_PREFIX + userId);
        if (existingSecret != null) {
            // 已有密钥，返回现有的（允许重新扫描）
            String otpAuthUrl = totpUtils.generateOtpAuthUrl(existingSecret, userId, "肥哥校园");
            return CommonResult.ok(new TwoFactorSetupResponse(existingSecret, otpAuthUrl, false));
        }

        // 生成新密钥
        String secret = totpUtils.generateSecret();
        String otpAuthUrl = totpUtils.generateOtpAuthUrl(secret, userId, "肥哥校园");

        // 临时存储密钥（验证后正式启用），TTL=10分钟
        redisTemplate.opsForValue().set(
                TOTP_SECRET_KEY_PREFIX + userId,
                secret,
                600,
                TimeUnit.SECONDS
        );

        log.info("管理员2FA设置: userId={}", userId);
        return CommonResult.ok(new TwoFactorSetupResponse(secret, otpAuthUrl, true));
    }

    /**
     * Bug #45修复: 管理员2FA验证
     * - 设置阶段：验证TOTP码，验证通过后正式启用2FA，生成备用码
     * - 登录阶段：用 pendingToken + TOTP码完成登录
     */
    @Operation(summary = "管理员2FA验证")
    @PostMapping("/admin/2fa/verify")
    @PublicApi
    @RateLimit(key = "ip", limit = 5, window = 60, name = "2fa-verify")
    public CommonResult<?> verify2FA(@Valid @RequestBody TwoFactorVerifyRequest req,
                                      HttpServletRequest httpRequest) {
        // 场景1: 登录验证（有 pendingToken）
        if (StringUtils.hasText(req.getPendingToken())) {
            String userId = redisTemplate.opsForValue().get(ADMIN_LOGIN_PENDING_KEY + req.getPendingToken());
            if (userId == null) {
                return CommonResult.fail(ErrorCode.UNAUTHORIZED, "登录凭证已过期，请重新登录");
            }

            String secret = redisTemplate.opsForValue().get(TOTP_SECRET_KEY_PREFIX + userId);
            if (secret == null) {
                return CommonResult.fail(ErrorCode.SYSTEM_ERROR, "2FA未设置，请联系管理员");
            }

            if (!totpUtils.verifyCode(secret, req.getCode())) {
                // 检查备用码
                if (!verifyBackupCode(userId, req.getCode())) {
                    log.warn("管理员2FA验证失败: userId={}", userId);
                    return CommonResult.fail(ErrorCode.UNAUTHORIZED, "验证码错误");
                }
            }

            // 验证通过：清除 pendingToken，返回Token
            redisTemplate.delete(ADMIN_LOGIN_PENDING_KEY + req.getPendingToken());

            User user = userService.getById(userId);
            if (user == null) {
                return CommonResult.fail(ErrorCode.UNAUTHORIZED, "用户不存在");
            }

            log.info("管理员2FA登录成功: userId={}", userId);
            return generateAndReturnTokens(user, httpRequest);
        }

        // 场景2: 首次设置验证（无 pendingToken，需已登录）
        String userId = SecurityUtils.getCurrentUserId();
        if (userId == null) {
            return CommonResult.fail(ErrorCode.UNAUTHORIZED, "请先登录");
        }

        String secret = redisTemplate.opsForValue().get(TOTP_SECRET_KEY_PREFIX + userId);
        if (secret == null) {
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "请先调用 /admin/2fa/setup 生成密钥");
        }

        if (!totpUtils.verifyCode(secret, req.getCode())) {
            log.warn("管理员2FA设置验证失败: userId={}", userId);
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "验证码错误");
        }

        // 验证通过：正式启用2FA，延长密钥TTL为永久，生成备用码
        redisTemplate.opsForValue().set(TOTP_ENABLED_KEY + userId, "1");
        redisTemplate.opsForValue().set(TOTP_SECRET_KEY_PREFIX + userId, secret); // 覆盖，无TTL

        // 生成10个备用码（单次使用）
        String[] backupCodes = generateBackupCodes();
        for (String code : backupCodes) {
            redisTemplate.opsForValue().set(
                    TOTP_BACKUP_CODES_KEY + userId + ":" + code,
                    "1"
            );
        }

        log.info("管理员2FA设置完成: userId={}", userId);
        return CommonResult.ok(new TwoFactorSetupConfirmResponse(java.util.Arrays.asList(backupCodes)));
    }

    // ============ 私有辅助方法 ============

    private CommonResult<AdminLoginResponse> generateAndReturnTokens(User user, HttpServletRequest request) {
        long adminSchoolId = user.getSchoolId() != null ? user.getSchoolId() : 0;
        // V3-R1-6: 平台超管显式标记 — isPlatformAdmin 优先，schoolId=0/null 哨兵兜底。
        // 仅管理员登录链路可达本方法（adminLogin / 2FA verify），普通用户登录不受影响。
        boolean platformAdmin = Boolean.TRUE.equals(user.getIsPlatformAdmin())
                || user.getSchoolId() == null
                || user.getSchoolId() == 0;
        String role = platformAdmin ? "super_admin" : "admin";
        // 哨兵推断命中但显式标记缺失 → 补写 users.isPlatformAdmin=1（自愈回填，与 V55 存量回填同口径）；
        // 写回失败仅记日志，不阻断登录主流程
        if (platformAdmin && !Boolean.TRUE.equals(user.getIsPlatformAdmin())) {
            try {
                userService.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<User>()
                        .eq(User::getUserId, user.getUserId())
                        .set(User::getIsPlatformAdmin, true));
                log.info("平台超管标记补写成功: userId={}", user.getUserId());
            } catch (Exception e) {
                log.warn("平台超管标记补写失败(不影响登录): userId={}", user.getUserId(), e);
            }
        }
        String accessToken = jwtUtils.generateAccessToken(user.getUserId(), role, adminSchoolId);
        String refreshToken = jwtUtils.generateRefreshToken(user.getUserId());

        log.info("管理员登录成功: userId={}, role={}, schoolId={}", user.getUserId(), role, adminSchoolId);

        // 收尾14修复: 登录成功写登录记录（loginType: 3=管理员，口径与 LoginRecordService 注释一致）
        // recordLogin 内部已自捕获异常，不影响登录主流程
        loginRecordService.recordLogin(
                user.getUserId(),
                3,
                request != null ? com.feige.common.utils.ClientIpUtils.getClientIp(request) : null,
                request != null ? request.getHeader("User-Agent") : null
        );

        return CommonResult.ok(new AdminLoginResponse(
                accessToken,
                refreshToken,
                user.getUserId(),
                user.getNickName(),
                user.getHeadimgUrl(),
                adminSchoolId
        ));
    }

    private boolean verifyBackupCode(String userId, String code) {
        String key = TOTP_BACKUP_CODES_KEY + userId + ":" + code;
        // 并发修复: 原实现 hasKey→delete 两步操作存在 TOCTOU 竞态 —
        // 两个并发请求携带同一备用码时可同时通过 hasKey 检查，单次使用的备用码被消费两次。
        // DELETE 本身是原子的，仅删除成功的（唯一一个）请求视为消费成功。
        Boolean deleted = redisTemplate.delete(key);
        if (Boolean.TRUE.equals(deleted)) {
            log.info("管理员2FA备用码使用: userId={}", userId);
            return true;
        }
        return false;
    }

    private String[] generateBackupCodes() {
        String[] codes = new String[10];
        for (int i = 0; i < 10; i++) {
            int code = 100000 + BACKUP_CODE_RANDOM.nextInt(900000);
            codes[i] = String.valueOf(code);
        }
        return codes;
    }

    // ========== DTO ==========

    @Data
    public static class WxLoginRequest {
        @NotBlank private String code;
        private String schoolAppId;
        /** P2-7: 邀请码（选填，= 邀请人 userId），仅新用户首次绑定时生效 */
        private String inviteCode;
    }

    @Data
    public static class PhoneLoginRequest {
        @NotBlank private String encryptedPhone;
        @NotBlank private String code;
        /** P2-7: 邀请码（选填） */
        private String inviteCode;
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
                                 long schoolId, String locale) {
        static LoginResponse from(UserService.LoginResult r) {
            return new LoginResponse(
                    r.accessToken(), r.refreshToken(),
                    r.user().getUserId(), r.user().getNickName(), r.user().getHeadimgUrl(),
                    r.user().getSchoolId() != null ? r.user().getSchoolId() : 0,
                    r.user().getLocale()
            );
        }
    }

    public record RefreshResponse(String accessToken, String refreshToken) {}

    @Data
    public static class AdminLoginRequest {
        @NotBlank private String username;
        @NotBlank private String encryptedPassword;
        /** V58: 图形验证码 key（GET /admin/captcha 签发） */
        @NotBlank(message = "图形验证码缺失")
        private String captchaKey;
        /** V58: 图形验证码用户输入 */
        @NotBlank(message = "图形验证码缺失")
        private String captchaCode;
    }

    @Data
    public static class ForgotPasswordSendRequest {
        @NotBlank private String username;
        /** V58: 图形验证码 key */
        @NotBlank(message = "图形验证码缺失")
        private String captchaKey;
        /** V58: 图形验证码用户输入 */
        @NotBlank(message = "图形验证码缺失")
        private String captchaCode;
    }

    /** V61: 忘记密码第一步响应 — 密保问题（未设置时为空串，前端引导联系管理员） */
    public record ForgotPasswordVerifyResponse(String question1, String question2) {}

    @Data
    public static class ForgotPasswordResetRequest {
        @NotBlank private String username;
        /** 密保答案1（明文传输前先由前端 trim；服务端 trim 后 BCrypt 比较） */
        @NotBlank private String answer1;
        /** 密保答案2 */
        @NotBlank private String answer2;
        /** RSA 加密后的新密码 */
        @NotBlank private String encryptedNewPassword;
    }

    /**
     * 管理员登录响应（可能返回Token或2FA pending）
     * - twoFactorRequired=false: 直接返回Token（data为AdminLoginResponse）
     * - twoFactorRequired=true: 返回pendingToken（data为AdminLoginPendingResponse）
     */
    public record AdminLoginPendingResponse(
        String pendingToken,
        boolean twoFactorRequired
    ) {}

    public record AdminLoginResponse(
        String accessToken,
        String refreshToken,
        String userId,
        String nickname,
        String avatarUrl,
        long schoolId
    ) {}

    // Bug #45修复: 2FA 相关 DTO

    /**
     * 2FA设置响应: 返回 TOTP 密钥和 otpauth URL
     */
    public record TwoFactorSetupResponse(
        String secret,       // Base32 编码的 TOTP 密钥
        String otpAuthUrl,   // otpauth:// URL（用于生成二维码）
        boolean isNew        // true=新生成, false=已有
    ) {}

    /**
     * 2FA验证请求
     */
    @Data
    public static class TwoFactorVerifyRequest {
        private String pendingToken; // 登录验证时传入，设置验证时为空
        @NotBlank private String code; // 6位TOTP码或备用码
    }

    /**
     * 2FA设置完成响应: 返回备用码（请妥善保存）
     */
    public record TwoFactorSetupConfirmResponse(
        java.util.List<String> backupCodes
    ) {}
}
