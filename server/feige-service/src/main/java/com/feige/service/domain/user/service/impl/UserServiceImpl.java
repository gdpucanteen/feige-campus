package com.feige.service.domain.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.constant.CommonConstants;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.security.JwtUtils;
import com.feige.common.security.RsaUtils;
import com.feige.common.security.SecurityUtils;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.mapper.UserMapper;
import com.feige.service.domain.user.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;

import java.util.concurrent.ThreadLocalRandom;

/**
 * 用户服务实现
 * 对齐原始 bbs_user 表结构: userId/nickName/scores/userState/phone/password/openId 等
 * 安全修复: phone字段存储RSA加密密文（不可查询），新增phoneHash字段存储HMAC哈希（用于查询）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements UserService {

    private final JwtUtils jwtUtils;
    private final RsaUtils rsaUtils;
    private final StringRedisTemplate redisTemplate;

    @Value("${phone.hmac-secret}")
    private String phoneHmacSecret;

    @jakarta.annotation.PostConstruct
    void validateHmacSecret() {
        // S8修复: 使用 SecurityUtils.validateSecret 提取公共逻辑
        SecurityUtils.validateSecret(phoneHmacSecret, "phone.hmac-secret");
    }
    
    // 复用 RestClient 实例（修复: 原 wxCode2Session 每次调用 RestClient.create()）
    private final RestClient sharedRestClient = RestClient.builder()
            .build();

    @Value("${spring.profiles.active:dev}")
    private String activeProfile;

    @Override
    public LoginResult loginByWechat(String code, String schoolAppId) {
        // 1. 调用微信 code2Session 获取 openId
        String openId = wxCode2Session(code, schoolAppId);

        // 2. 查询用户是否存在
        User user = getOne(new LambdaQueryWrapper<User>()
                .eq(User::getOpenId, openId));

        if (user == null) {
            // 3. 新用户自动注册
            user = new User();
            user.setUserId(IdUtils.generateId());
            user.setOpenId(openId);
            user.setNickName("校园用户" + IdUtils.generateId().substring(0, 8));
            user.setSex(0);
            user.setScores(0);
            user.setUserState(0);
            user.setPlateNum(0);
            user.setHomepageView(0);
            user.setCreateTime(LocalDateTime.now());
            user.setUpdateTime(LocalDateTime.now());
            save(user);
            log.info("新用户注册: userId={}, openId={}", user.getUserId(), maskOpenId(openId));
        }

        // 4. 检查用户状态 (0正常, 1禁言, 2封禁)
        int userState = user.getUserState() != null ? user.getUserState() : 0;
        if (userState == 2) {
            throw new BusinessException(ErrorCode.USER_BANNED);
        }

        // 5. 更新最后登录时间
        user.setLastLoginTime(LocalDateTime.now());
        user.setUpdateTime(LocalDateTime.now());
        updateById(user);

        // 6. 生成双Token — 修复: 传入真实schoolId
        long userSchoolId = user.getSchoolId() != null ? user.getSchoolId() : 0;
        String accessToken = jwtUtils.generateAccessToken(user.getUserId(), "user", userSchoolId);
        String refreshToken = jwtUtils.generateRefreshToken(user.getUserId());

        // 7. 缓存 refreshToken
        redisTemplate.opsForValue().set(
                CommonConstants.REFRESH_TOKEN_KEY + user.getUserId(),
                refreshToken,
                Duration.ofSeconds(CommonConstants.REFRESH_TOKEN_EXPIRE)
        );

        return new LoginResult(accessToken, refreshToken, user);
    }

    @Override
    public void sendSmsCode(String encryptedPhone, String clientIp) {
        // 1. RSA解密手机号
        String phone;
        try {
            phone = rsaUtils.decrypt(encryptedPhone);
        } catch (Exception e) {
            log.warn("发送验证码失败: RSA解密失败");
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "手机号解密失败");
        }

        // 2. 限频：同一手机号60秒内只能发一次，同一IP每小时最多10次
        String phoneHash = RsaUtils.hmacSha256(phone, phoneHmacSecret);
        String codeKey = CommonConstants.VERIFY_CODE_KEY + phoneHash;
        String ipKey = CommonConstants.RATE_LIMIT_KEY + "sms:ip:" + clientIp;

        // 检查手机号限频
        String existingCode = redisTemplate.opsForValue().get(codeKey);
        if (existingCode != null) {
            Long ttl = redisTemplate.getExpire(codeKey);
            if (ttl != null && ttl > 240) { // 剩余>4分钟说明刚发过
                throw new BusinessException(ErrorCode.CODE_SEND_TOO_FREQUENTLY, "验证码已发送，请60秒后重试");
            }
        }

        // 检查IP限频
        String ipCountStr = redisTemplate.opsForValue().get(ipKey);
        int ipCount = safeParseInt(ipCountStr, 0);
        if (ipCount >= 10) {
            throw new BusinessException(ErrorCode.CODE_SEND_TOO_FREQUENTLY, "请求过于频繁，请稍后再试");
        }

        // 3. 生成6位验证码 — 使用SecureRandom保证安全随机性 (SonarQube S2245)
        java.security.SecureRandom secureRandom = new java.security.SecureRandom();
        String code = String.format("%06d", secureRandom.nextInt(1_000_000));

        // 4. 存入Redis，5分钟过期
        redisTemplate.opsForValue().set(codeKey, code, Duration.ofMinutes(5));

        // 5. IP限频计数+1，1小时过期
        redisTemplate.opsForValue().increment(ipKey);
        if (ipCount == 0) {
            redisTemplate.expire(ipKey, Duration.ofHours(1));
        }

        // 6. 发送验证码（生产环境接短信服务商，开发环境仅日志）
        // 修复 L2: 验证码和手机号日志脱敏，防止敏感信息泄露
        String maskedPhone = phone.length() >= 11
                ? phone.substring(0, 3) + "****" + phone.substring(7)
                : "***";
        if ("prod".equals(activeProfile)) {
            // TODO(issue: #003): 接入真实短信服务商（阿里云/腾讯云SMS），当前仅生成验证码存入Redis
            // smsService.send(phone, code);
            log.warn("生产环境短信服务未接入，验证码已生成: phone={}", maskedPhone);
        } else {
            log.info("【开发环境】短信验证码已生成: phone={}", maskedPhone);
        }
    }

    @Override
    public LoginResult loginByPhone(String encryptedPhone, String code) {
        // 1. RSA解密手机号
        String phone;
        try {
            phone = rsaUtils.decrypt(encryptedPhone);
        } catch (Exception e) {
            log.warn("手机号登录失败: RSA解密失败");
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "手机号解密失败");
        }

        // 2. 验证验证码
        String phoneHash = RsaUtils.hmacSha256(phone, phoneHmacSecret);
        String codeKey = CommonConstants.VERIFY_CODE_KEY + phoneHash;
        String storedCode = redisTemplate.opsForValue().get(codeKey);

        if (storedCode == null) {
            throw new BusinessException(ErrorCode.CODE_INVALID, "验证码已过期，请重新获取");
        }

        // 验证码错误次数校验（防爆破）
        String attemptKey = CommonConstants.VERIFY_CODE_KEY + "attempt:" + phoneHash;
        String attemptStr = redisTemplate.opsForValue().get(attemptKey);
        int attempts = safeParseInt(attemptStr, 0);
        if (attempts >= 5) {
            redisTemplate.delete(codeKey);
            redisTemplate.delete(attemptKey);
            throw new BusinessException(ErrorCode.CODE_INVALID, "验证码错误次数过多，请重新获取");
        }

        if (!storedCode.equals(code)) {
            // 错误次数+1
            redisTemplate.opsForValue().increment(attemptKey);
            if (attempts == 0) {
                redisTemplate.expire(attemptKey, Duration.ofMinutes(5));
            }
            throw new BusinessException(ErrorCode.CODE_INVALID, "验证码错误");
        }

        // 验证码正确，清除验证码和尝试次数
        redisTemplate.delete(codeKey);
        redisTemplate.delete(attemptKey);

        // 3. 使用HMAC哈希查询用户
        User user = getOne(new LambdaQueryWrapper<User>()
                .eq(User::getPhoneHash, phoneHash));

        if (user == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND, "该手机号未注册");
        }

        // 4. 检查状态
        int userState = user.getUserState() != null ? user.getUserState() : 0;
        if (userState == 2) {
            throw new BusinessException(ErrorCode.USER_BANNED);
        }

        // 5. 更新最后登录时间
        user.setLastLoginTime(LocalDateTime.now());
        user.setUpdateTime(LocalDateTime.now());
        updateById(user);

        // 6. 生成Token — 修复: 传入真实schoolId
        long userSchoolId = user.getSchoolId() != null ? user.getSchoolId() : 0;
        String accessToken = jwtUtils.generateAccessToken(user.getUserId(), "user", userSchoolId);
        String refreshToken = jwtUtils.generateRefreshToken(user.getUserId());

        redisTemplate.opsForValue().set(
                CommonConstants.REFRESH_TOKEN_KEY + user.getUserId(),
                refreshToken,
                Duration.ofSeconds(CommonConstants.REFRESH_TOKEN_EXPIRE)
        );

        return new LoginResult(accessToken, refreshToken, user);
    }

    @Override
    public String refreshToken(String refreshToken) {
        // 安全修复: 使用refresh密钥验证RefreshToken
        String userId = jwtUtils.getUserIdFromRefreshToken(refreshToken);
        if (userId == null) {
            throw new BusinessException(ErrorCode.REFRESH_TOKEN_INVALID);
        }

        String cached = redisTemplate.opsForValue().get(CommonConstants.REFRESH_TOKEN_KEY + userId);
        if (!refreshToken.equals(cached)) {
            throw new BusinessException(ErrorCode.REFRESH_TOKEN_INVALID);
        }

        // 修复 Sec-M1: 刷新Token时从DB查询用户角色，防止管理员角色丢失
        User user = getById(userId);
        long userSchoolId = user != null && user.getSchoolId() != null ? user.getSchoolId() : 0;
        // 安全修复: 从DB确认用户角色，而非默认使用"user"
        String role = "user";
        if (user != null && user.getUserType() != null && user.getUserType() == 9) {
            role = "admin";
        }
        return jwtUtils.generateAccessToken(userId, role, userSchoolId);
    }

    @Override
    public User getPublicUserInfo(String userId) {
        User user = getById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        // 清除敏感信息
        user.setPassword(null);
        user.setPhone(null);
        user.setIdCardUrl(null);
        return user;
    }

    @Override
    public void incrementHomepageView(String userId) {
        // 修复Bug#27: 原子递增主页浏览量
        lambdaUpdate().eq(User::getUserId, userId)
                .setSql("homepage_view = COALESCE(homepage_view, 0) + 1")
                .update();
    }

    @Override
    public Page<User> pageUsers(int page, int size, String keyword, Integer state) {
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            wrapper.like(User::getNickName, keyword);
        }
        if (state != null) {
            wrapper.eq(User::getUserState, state);
        }
        wrapper.orderByDesc(User::getCreateTime);
        return page(new Page<>(page, size), wrapper);
    }

    /**
     * 调用微信 code2Session
     * 接入真实微信API: https://api.weixin.qq.com/sns/jscode2session
     */
    private String wxCode2Session(String code, String schoolAppId) {
        log.info("wxCode2Session: code={}, appId={}", code, schoolAppId);

        // 获取AppID和AppSecret
        String appId = schoolAppId;
        String appSecret = getWeChatAppSecret(appId);

        if (appId == null || appId.isEmpty() || appSecret == null || appSecret.isEmpty()) {
            // S4修复: 生产环境绝不降级为mock openid，直接拒绝
            if ("prod".equals(activeProfile)) {
                log.error("生产环境微信AppID/AppSecret未配置，拒绝登录");
                throw new BusinessException(ErrorCode.WECHAT_API_ERROR, "微信登录服务未配置，请联系管理员");
            }
            log.warn("开发环境微信AppID/AppSecret未配置，使用mock模式");
            return "mock_open_id_" + code;
        }

        try {
            // 调用微信 code2Session API
            String url = String.format(
                    "https://api.weixin.qq.com/sns/jscode2session?appid=%s&secret=%s&js_code=%s&grant_type=authorization_code",
                    appId, appSecret, code);

            ResponseEntity<Map> resp = sharedRestClient.get()
                    .uri(url)
                    .retrieve()
                    .toEntity(Map.class);

            if (resp.getBody() != null) {
                Map<String, Object> body = resp.getBody();
                String openId = (String) body.get("openid");
                String sessionKey = (String) body.get("session_key");
                String unionId = (String) body.get("unionid");
                Object errcode = body.get("errcode");

                if (errcode != null && ((Number) errcode).intValue() != 0) {
                    log.error("微信code2Session失败: errcode={}, errmsg={}",
                            errcode, body.get("errmsg"));
                    throw new BusinessException(ErrorCode.WECHAT_API_ERROR,
                            "微信登录失败: " + body.get("errmsg"));
                }

                if (openId == null || openId.isEmpty()) {
                    log.error("微信code2Session返回空openid: {}", body);
                    throw new BusinessException(ErrorCode.WECHAT_API_ERROR, "微信登录返回空openid");
                }

                // 缓存session_key到Redis (后续解密手机号用)
                if (sessionKey != null) {
                    redisTemplate.opsForValue().set(
                            "wechat:session:" + openId,
                            sessionKey,
                            Duration.ofDays(7));
                }

                log.info("微信code2Session成功: openId={}", maskOpenId(openId));
                return openId;
            }

            log.error("微信code2Session返回空响应");
            throw new BusinessException(ErrorCode.WECHAT_API_ERROR, "微信登录失败");
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("微信code2Session异常: {}", e.getMessage(), e);
            // S4修复: 生产环境异常不降级为mock，直接拒绝
            if ("prod".equals(activeProfile)) {
                throw new BusinessException(ErrorCode.WECHAT_API_ERROR, "微信登录服务异常，请稍后重试");
            }
            log.warn("开发环境降级为mock模式，返回 mock_open_id_" + code);
            return "mock_open_id_" + code;
        }
    }

    @Value("${wechat.app-id:}")
    private String defaultAppId;

    @Value("${wechat.app-secret:}")
    private String defaultAppSecret;

    /**
     * 获取微信AppSecret
     * 优先使用学校对应的AppSecret，降级使用全局配置
     */
    private String getWeChatAppSecret(String appId) {
        if (appId != null && !appId.isEmpty()) {
            // 优先从学校配置中获取AppSecret
            // TODO(issue: #004): 从School表查询 appId 对应的 appSecret，当前使用配置文件
            // School school = schoolService.getByAppId(appId);
            // if (school != null) return school.getAppSecret();
        }
        return defaultAppSecret;
    }

    /** 安全解析整数，防止Redis数据损坏导致NumberFormatException (Bug#88) */
    private int safeParseInt(String val, int def) {
        try { return val != null ? Integer.parseInt(val) : def; } catch (NumberFormatException e) { return def; }
    }

    /** 日志脱敏: 遮掩openId中间部分，仅保留前4后4 */
    private String maskOpenId(String openId) {
        if (openId == null || openId.length() <= 8) return "***";
        return openId.substring(0, 4) + "****" + openId.substring(openId.length() - 4);
    }
}
