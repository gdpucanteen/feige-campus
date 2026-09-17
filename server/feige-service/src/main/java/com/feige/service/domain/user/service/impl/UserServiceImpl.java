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
import com.feige.common.utils.ClientIpUtils;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.user.entity.School;
import com.feige.service.config.SchoolEncryptConfig;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.mapper.SchoolMapper;
import com.feige.service.domain.user.mapper.UserMapper;
import com.feige.service.domain.user.service.LoginRecordService;
import com.feige.service.domain.user.service.SmsService;
import com.feige.service.domain.user.service.UserLevelService;
import com.feige.service.domain.user.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 用户服务实现
 * 对齐原始 bbs_user 表结构: userId/nickName/scores/userState/phone/password/openId 等
 * 安全修复: phone字段存储RSA加密密文（不可查询），新增phoneHash字段存储HMAC哈希（用于查询）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements UserService {

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SchoolEncryptConfig schoolEncryptConfig;

    private final JwtUtils jwtUtils;
    private final RsaUtils rsaUtils;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final SchoolMapper schoolMapper;
    private final SmsService smsService;
    private final UserLevelService userLevelService; // P2-11: 用户等级初始化
    private final com.feige.service.config.BusinessMetrics businessMetrics; // P3: 业务指标埋点

    // P2-7: 邀请奖励发放 — 可缺省依赖（单元测试无需注入）
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.social.service.ScoreRecordService scoreRecordService;

    // BUG-4修复: 登录记录写入端 — 原全链路无任何 insert，bbs_loginrecord 永远为空，
    // 连续登录奖励(getConsecutiveLoginDays/isFirstLoginToday)永久失效。
    // required=false: 保持可选依赖（避免影响既有构造与测试上下文）
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private LoginRecordService loginRecordService;

    // DIMC-03: 注销在途单清理 — 跨域服务按可选依赖注入（对齐 scoreRecordService 模式：
    // 字段注入不动 Lombok 构造器，既有单测构造签名零影响；@Lazy 防循环依赖）
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private com.feige.service.domain.errand.service.ErrandOrderService errandOrderService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private com.feige.service.domain.trade.service.SecondhandService secondhandService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private com.feige.service.domain.social.service.PartyService partyService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private com.feige.service.domain.social.service.SignUpService signUpService;

    @Value("${phone.hmac-secret}")
    private String phoneHmacSecret;

    @jakarta.annotation.PostConstruct
    void validateHmacSecret() {
        // S8修复: 使用 SecurityUtils.validateSecret 提取公共逻辑
        SecurityUtils.validateSecret(phoneHmacSecret, "phone.hmac-secret");
    }
    
    // P3-9修复: 复用 RestClient 实例并配置连接超时(5s)和读取超时(10s)
    // 原先 RestClient.builder().build() 无超时，可能导致线程长时间阻塞
    private final RestClient sharedRestClient = RestClient.builder()
            .requestFactory(buildRequestFactoryWithTimeouts())
            .build();

    // SVC-035: SecureRandom 改为 static final，避免每次调用都创建新实例（性能优化）
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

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
            user.setUserId(IdUtils.generateOrderedId());
            user.setOpenId(openId);
            user.setNickName("校园用户" + IdUtils.generateOrderedId().substring(0, 8));
            user.setSex(0);
            user.setScores(0);
            user.setUserState(0);
            user.setUserType(0);
            user.setPlateNum(0);
            user.setHomepageView(0);
            user.setCreateTime(LocalDateTime.now());
            user.setUpdateTime(LocalDateTime.now());
            // SVC-012: openId 唯一约束可能导致并发注册冲突，捕获 DuplicateKeyException 后重试查询
            try {
                save(user);
                log.info("新用户注册: userId={}, openId={}", user.getUserId(), maskOpenId(openId));
            } catch (DuplicateKeyException e) {
                log.warn("openId 并发注册冲突，重试查询: openId={}", maskOpenId(openId));
                user = getOne(new LambdaQueryWrapper<User>().eq(User::getOpenId, openId));
                if (user == null) {
                    throw new BusinessException(ErrorCode.OPENID_DUPLICATE, "注册冲突，请重试");
                }
            }
            // P2-11: 新用户注册后初始化等级记录
            try {
                userLevelService.initUserLevel(user.getUserId());
            } catch (Exception e) {
                log.warn("用户等级初始化失败: userId={}, error={}", user.getUserId(), e.getMessage());
            }
        }

        // 4. 检查用户状态 (0正常, 1禁言, 2封禁, 3注销冷静期, 4已注销)
        int userState = user.getUserState() != null ? user.getUserState() : 0;
        if (userState == 2) {
            throw new BusinessException(ErrorCode.USER_BANNED);
        }
        // T2.4: 注销冷静期(3)和已注销(4)用户不能登录
        if (userState == 3 || userState == 4) {
            throw new BusinessException(ErrorCode.USER_BANNED, "该账号已注销");
        }

        // Bug #166: 使用 LambdaUpdateWrapper 只更新 lastLoginTime，避免 updateById 覆盖其他字段
        user.setLastLoginTime(LocalDateTime.now());
        user.setUpdateTime(LocalDateTime.now());
        update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<User>()
                .eq(User::getUserId, user.getUserId())
                .set(User::getLastLoginTime, LocalDateTime.now())
                .set(User::getUpdateTime, LocalDateTime.now()));

        // 6. 生成双Token — 修复: 传入真实schoolId和真实角色(T2.9: 删除硬编码"user")
        long userSchoolId = user.getSchoolId() != null ? user.getSchoolId() : 0;
        String role = resolveRole(user);
        String accessToken = jwtUtils.generateAccessToken(user.getUserId(), role, userSchoolId);
        String refreshToken = jwtUtils.generateRefreshToken(user.getUserId());

        // 7. 缓存 refreshToken
        redisTemplate.opsForValue().set(
                CommonConstants.REFRESH_TOKEN_KEY + user.getUserId(),
                refreshToken,
                Duration.ofSeconds(CommonConstants.REFRESH_TOKEN_EXPIRE)
        );

        // PM-001: 新用户 schoolId=0 时返回特殊状态，前端引导选学校
        boolean needSelectSchool = userSchoolId == 0;

        // BUG-4修复: 微信登录成功后写入登录记录（loginType: 1=微信）
        recordLoginRecord(user.getUserId(), 1);

        // P3: 业务指标 — 微信登录成功计数
        businessMetrics.incrementUserLogin("wechat", true);
        return new LoginResult(accessToken, refreshToken, user, needSelectSchool);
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
        issueAndSendSmsCode(phone, clientIp);
    }

    /**
     * V58: 管理员忘记密码 — 发送密码重置验证码（手机号为调用方解密后的明文）
     * 与登录 OTP 同一 Redis 键空间（VERIFY_CODE_KEY + phoneHash），
     * 复用同一套限频（IP 10次/小时 + 手机号 60s 一次）与阿里云短信发送链路。
     */
    @Override
    public void sendAdminPasswordResetCode(String phone) {
        issueAndSendSmsCode(phone, "admin-forgot");
    }

    /**
     * V58: 管理员忘记密码 — 校验短信验证码并写入新的 BCrypt 密码哈希
     * 防爆破（5次上限）+ 常量时间比较 + 验证码一次性消费，模式与 loginByPhone 一致。
     */
    @Override
    public void verifySmsCodeAndUpdatePassword(User user, String smsCode, String encodedNewPassword) {
        String phoneHash = RsaUtils.hmacSha256(user.getPhone(), phoneHmacSecret);
        String codeKey = CommonConstants.VERIFY_CODE_KEY + phoneHash;
        String storedCode = redisTemplate.opsForValue().get(codeKey);

        if (storedCode == null) {
            throw new BusinessException(ErrorCode.CODE_INVALID, "验证码已过期，请重新获取");
        }

        // 防爆破: 错误次数上限 5 次
        String attemptKey = CommonConstants.VERIFY_CODE_KEY + "attempt:" + phoneHash;
        String attemptStr = redisTemplate.opsForValue().get(attemptKey);
        int attempts = 0;
        try { attempts = attemptStr == null ? 0 : Integer.parseInt(attemptStr); } catch (NumberFormatException ignored) { }
        if (attempts >= 5) {
            redisTemplate.delete(codeKey);
            redisTemplate.delete(attemptKey);
            throw new BusinessException(ErrorCode.CODE_INVALID, "验证码错误次数过多，请重新获取");
        }

        // SVC-036: 常量时间比较，防时序攻击
        if (!MessageDigest.isEqual(
                storedCode.getBytes(StandardCharsets.UTF_8),
                smsCode == null ? new byte[0] : smsCode.trim().getBytes(StandardCharsets.UTF_8))) {
            redisTemplate.opsForValue().increment(attemptKey);
            redisTemplate.expire(attemptKey, Duration.ofMinutes(5));
            throw new BusinessException(ErrorCode.CODE_INVALID, "验证码错误");
        }

        // 验证码正确: 一次性消费
        redisTemplate.delete(codeKey);
        redisTemplate.delete(attemptKey);

        // 写入新密码哈希（BCrypt 哈希由调用方完成 — PasswordEncoder 为 Web 层 Bean）
        update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<User>()
                .eq(User::getUserId, user.getUserId())
                .set(User::getPassword, encodedNewPassword)
                .set(User::getUpdateTime, LocalDateTime.now()));
        log.info("密码重置完成: userId={}", user.getUserId());
    }

    /** 限频 → 生成6位码 → Redis(5min) → 阿里云短信发送（sendSmsCode/忘记密码共用） */
    private void issueAndSendSmsCode(String phone, String clientIp) {
        // 限频：同一手机号60秒内只能发一次，同一IP每小时最多10次
        // BUG-8修复: 原实现 get→判断→写回 非原子，并发请求可同时通过检查，且每次请求重置IP键TTL。
        // 改为原子原语：手机号60秒限频用 SET NX EX，IP限频用 INCR 返回值判断（仅首个请求设置TTL）。
        String phoneHash = RsaUtils.hmacSha256(phone, phoneHmacSecret);
        String codeKey = CommonConstants.VERIFY_CODE_KEY + phoneHash;
        String ipKey = CommonConstants.RATE_LIMIT_KEY + "sms:ip:" + clientIp;

        // IP限频: 先 increment 后比较（INCR 原子），首次请求（返回1）才设置1小时过期
        Long ipCount = redisTemplate.opsForValue().increment(ipKey);
        if (ipCount != null && ipCount > 10) {
            throw new BusinessException(ErrorCode.CODE_SEND_TOO_FREQUENTLY, "请求过于频繁，请稍后再试");
        }
        if (ipCount != null && ipCount == 1) {
            redisTemplate.expire(ipKey, Duration.ofHours(1));
        }

        // 手机号限频: SET NX EX 原子占位，60秒内第二个请求直接拒绝
        String phoneFreqKey = CommonConstants.RATE_LIMIT_KEY + "sms:phone:" + phoneHash;
        Boolean firstIn60s = redisTemplate.opsForValue().setIfAbsent(phoneFreqKey, "1", Duration.ofSeconds(60));
        if (!Boolean.TRUE.equals(firstIn60s)) {
            throw new BusinessException(ErrorCode.CODE_SEND_TOO_FREQUENTLY, "验证码已发送，请60秒后重试");
        }

        // 生成6位验证码 — SVC-035: 使用 static final SecureRandom 保证安全随机性且避免重复创建
        String code = String.format("%06d", SECURE_RANDOM.nextInt(1_000_000));

        // 存入Redis，5分钟过期
        redisTemplate.opsForValue().set(codeKey, code, Duration.ofMinutes(5));

        // 发送验证码
        // INFRA-051: 接入阿里云 SMS 服务，不再仅日志输出
        String maskedPhone = phone.length() >= 11
                ? phone.substring(0, 3) + "****" + phone.substring(7)
                : "***";
        if ("prod".equals(activeProfile)) {
            boolean sent = smsService.sendVerifyCode(phone, code);
            if (sent) {
                log.info("生产环境短信验证码已发送: phone={}", maskedPhone);
            } else {
                log.error("生产环境短信发送失败: phone={}", maskedPhone);
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, "短信发送失败，请稍后重试");
            }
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

        // SVC-036: 使用 MessageDigest.isEqual 常量时间比较，防止时序攻击
        if (!MessageDigest.isEqual(
                storedCode.getBytes(StandardCharsets.UTF_8),
                code.getBytes(StandardCharsets.UTF_8))) {
            // 错误次数+1
            redisTemplate.opsForValue().increment(attemptKey);
            // SVC-013: 始终设置 expire（不检查 attempts == 0），防止永不过期
            redisTemplate.expire(attemptKey, Duration.ofMinutes(5));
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

        // 4. 检查状态 (0正常, 1禁言, 2封禁, 3注销冷静期, 4已注销)
        int userState = user.getUserState() != null ? user.getUserState() : 0;
        if (userState == 2) {
            throw new BusinessException(ErrorCode.USER_BANNED);
        }
        // T2.4: 注销冷静期(3)和已注销(4)用户不能登录
        if (userState == 3 || userState == 4) {
            throw new BusinessException(ErrorCode.USER_BANNED, "该账号已注销");
        }

        // Bug #166: 使用 LambdaUpdateWrapper 只更新 lastLoginTime，避免 updateById 覆盖其他字段
        update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<User>()
                .eq(User::getUserId, user.getUserId())
                .set(User::getLastLoginTime, LocalDateTime.now())
                .set(User::getUpdateTime, LocalDateTime.now()));

        // 6. 生成Token — 修复: 传入真实schoolId和真实角色(T2.9: 删除硬编码"user")
        long userSchoolId = user.getSchoolId() != null ? user.getSchoolId() : 0;
        String role = resolveRole(user);
        String accessToken = jwtUtils.generateAccessToken(user.getUserId(), role, userSchoolId);
        String refreshToken = jwtUtils.generateRefreshToken(user.getUserId());

        redisTemplate.opsForValue().set(
                CommonConstants.REFRESH_TOKEN_KEY + user.getUserId(),
                refreshToken,
                Duration.ofSeconds(CommonConstants.REFRESH_TOKEN_EXPIRE)
        );

        // PM-001: 新用户 schoolId=0 时返回特殊状态，前端引导选学校
        boolean needSelectSchool = userSchoolId == 0;

        // BUG-4修复: 手机号登录成功后写入登录记录（loginType: 2=手机号）
        recordLoginRecord(user.getUserId(), 2);

        // P3: 业务指标 — 手机号登录成功计数
        businessMetrics.incrementUserLogin("phone", true);
        return new LoginResult(accessToken, refreshToken, user, needSelectSchool);
    }

    @Override
    public UserService.RefreshResult refreshToken(String refreshToken) {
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
        // BUG-9修复: 刷新时校验用户状态 — 用户不存在/封禁(2)/注销冷静期(3)/已注销(4)一律拒绝，
        // 并吊销其 refreshToken，防止封禁/注销后凭存量 refreshToken 继续换发新 token。
        if (user == null) {
            redisTemplate.delete(CommonConstants.REFRESH_TOKEN_KEY + userId);
            throw new BusinessException(ErrorCode.REFRESH_TOKEN_INVALID);
        }
        int userState = user.getUserState() != null ? user.getUserState() : 0;
        if (userState == 2) {
            redisTemplate.delete(CommonConstants.REFRESH_TOKEN_KEY + userId);
            throw new BusinessException(ErrorCode.USER_BANNED);
        }
        if (userState == 3 || userState == 4) {
            redisTemplate.delete(CommonConstants.REFRESH_TOKEN_KEY + userId);
            throw new BusinessException(ErrorCode.USER_BANNED, "该账号已注销");
        }
        long userSchoolId = user.getSchoolId() != null ? user.getSchoolId() : 0;
        // T2.9: 统一使用 resolveRole 从用户实体读取真实角色，删除内联硬编码
        String role = resolveRole(user);
        String newAccessToken = jwtUtils.generateAccessToken(userId, role, userSchoolId);

        // P1修复: Refresh Token 轮换 — 每次刷新生成新的 refreshToken，旧 token 自动失效
        String newRefreshToken = jwtUtils.generateRefreshToken(userId);
        redisTemplate.opsForValue().set(
                CommonConstants.REFRESH_TOKEN_KEY + userId,
                newRefreshToken,
                Duration.ofSeconds(CommonConstants.REFRESH_TOKEN_EXPIRE)
        );

        log.info("Token刷新成功(含轮换): userId={}", userId);
        return new UserService.RefreshResult(newAccessToken, newRefreshToken);
    }

    /**
     * TECH-DEBT-004: 按昵称模糊搜索用户摘要。
     * 实现 user 限界上下文的搜索门面：内部使用 UserMapper，对外仅暴露 UserBrief 公开字段。
     * 行为与原 SearchServiceImpl 内联查询一致：空白关键词返回空、关键词截断30字符、
     * 排除封禁用户(userState=0)、单条 LIMIT 查询（Page 关闭 count，避免额外 COUNT SQL）。
     */
    @Override
    public List<UserBrief> searchByNickname(String keyword, int limit) {
        if (keyword == null || keyword.trim().isEmpty() || limit <= 0) {
            return List.of();
        }
        String kw = keyword.trim();
        if (kw.length() > 30) {
            kw = kw.substring(0, 30);
        }
        Page<User> page = page(new Page<>(1, limit, false), new LambdaQueryWrapper<User>()
                .like(User::getNickName, kw)
                .eq(User::getUserState, 0));
        List<UserBrief> result = new ArrayList<>(page.getRecords().size());
        for (User u : page.getRecords()) {
            result.add(new UserBrief(u.getUserId(), u.getNickName(), u.getHeadimgUrl(), u.getScores()));
        }
        return result;
    }

    @Override
    public User getPublicUserInfo(String userId) {
        // P2: Redis 缓存用户公开信息（5分钟过期）
        String cacheKey = "user:public:" + userId;
        try {
            String cached = redisTemplate.opsForValue().get(cacheKey);
            if (cached != null) {
                return objectMapper.readValue(cached, User.class);
            }
        } catch (Exception e) {
            log.warn("读取用户公开信息缓存失败: {}", e.getMessage());
        }

        User user = getById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        // P3-13修复: 不修改 MyBatis 缓存中的原始实体，新建独立对象仅复制非敏感字段
        // 避免 user.setPassword(null) 污染 MyBatis 一级缓存中的实体
        User publicUser = new User();
        publicUser.setUserId(user.getUserId());
        publicUser.setNickName(user.getNickName());
        publicUser.setHeadimgUrl(user.getHeadimgUrl());
        publicUser.setSex(user.getSex());
        publicUser.setCity(user.getCity());
        publicUser.setIntroduction(user.getIntroduction());
        publicUser.setSchoolId(user.getSchoolId());
        publicUser.setScores(user.getScores());
        publicUser.setPlateNum(user.getPlateNum());
        publicUser.setHomepageView(user.getHomepageView());
        publicUser.setUserType(user.getUserType());
        publicUser.setUserState(user.getUserState());
        publicUser.setIsOfficial(user.getIsOfficial()); // P2: 官方账号标识（公开非敏感）
        publicUser.setLocale(user.getLocale()); // UI language preference is non-sensitive and needed for cross-device restore
        publicUser.setLastLoginTime(user.getLastLoginTime());
        publicUser.setCreateTime(user.getCreateTime());
        // 敏感字段（password/phone/phoneHash/idCardUrl/openId/unionId/lastIp/email/stuNum/inviter）不复制

        // P2: 写入缓存
        try {
            redisTemplate.opsForValue().set(cacheKey,
                objectMapper.writeValueAsString(publicUser),
                java.time.Duration.ofMinutes(5));
        } catch (Exception e) {
            log.warn("写入用户公开信息缓存失败: {}", e.getMessage());
        }

        return publicUser;
    }

    @Override
    public void incrementHomepageView(String userId) {
        // 修复Bug#27: 原子递增主页浏览量
        lambdaUpdate().eq(User::getUserId, userId)
                .setSql("homepageView = COALESCE(homepageView, 0) + 1")
                .update();
    }

    @Override
    public void bindInviter(String newUserId, String inviteCode) {
        // P2-7: 邀请裂变 — 校验邀请人 + 幂等绑定 + 邀请人奖励(+20分)
        if (newUserId == null || newUserId.isEmpty() || inviteCode == null || inviteCode.isEmpty()) {
            return;
        }
        if (newUserId.equals(inviteCode)) {
            log.debug("邀请绑定跳过: 不能邀请自己, userId={}", newUserId);
            return;
        }
        User invitee = getById(newUserId);
        if (invitee == null) {
            return;
        }
        // 幂等核心：已有邀请人则不重复绑定（老用户误传邀请码也不会刷奖励）
        if (invitee.getInviter() != null && !invitee.getInviter().isEmpty()) {
            log.debug("邀请绑定跳过: 已有邀请人, invitee={}, inviter={}", newUserId, invitee.getInviter());
            return;
        }
        User inviter = getById(inviteCode);
        if (inviter == null || inviter.getUserState() != null && inviter.getUserState() != 0) {
            log.info("邀请绑定跳过: 邀请人不存在或状态异常, invitee={}, inviteCode={}", newUserId, inviteCode);
            return;
        }
        // 原子条件更新防并发双绑（仅当 inviter 仍为空时写入）
        boolean updated = update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<User>()
                .eq(User::getUserId, newUserId)
                .isNull(User::getInviter)
                .set(User::getInviter, inviter.getUserId())
                .set(User::getUpdateTime, java.time.LocalDateTime.now()));
        if (!updated) {
            log.debug("邀请绑定并发落空: invitee={}", newUserId);
            return;
        }
        // 邀请人奖励 +20 分（actionType=9 规则，relatedId=被邀请人幂等）
        if (scoreRecordService != null) {
            try {
                scoreRecordService.addScore(inviter.getUserId(), 9, newUserId, 20);
            } catch (Exception e) {
                log.warn("邀请奖励发放失败: inviter={}, invitee={}, err={}", inviter.getUserId(), newUserId, e.getMessage());
            }
        }
        log.info("邀请绑定成功: inviter={}, invitee={}", inviter.getUserId(), newUserId);
    }

    @Override
    public java.util.List<java.util.Map<String, Object>> inviteRankTop(int limit) {
        // P2-7: 邀请排行榜 — GROUP BY inviter 聚合成功邀请数，取前 N 并填充公开资料
        int safeLimit = Math.max(1, Math.min(limit, 50));
        java.util.List<java.util.Map<String, Object>> rows = this.listMaps(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<User>()
                        .select("inviter", "COUNT(*) AS cnt")
                        .isNotNull("inviter")
                        .ne("inviter", "")
                        .groupBy("inviter")
                        .orderByDesc("cnt")
                        .last("LIMIT " + safeLimit));
        if (rows.isEmpty()) {
            return java.util.List.of();
        }
        // 批量取邀请人公开资料
        java.util.List<String> inviterIds = rows.stream()
                .map(r -> String.valueOf(r.get("inviter"))).toList();
        java.util.Map<String, User> users = new java.util.HashMap<>();
        for (User u : listByIds(inviterIds)) {
            users.put(u.getUserId(), u);
        }
        java.util.List<java.util.Map<String, Object>> result = new java.util.ArrayList<>(rows.size());
        for (java.util.Map<String, Object> row : rows) {
            String inviterId = String.valueOf(row.get("inviter"));
            long cnt = row.get("cnt") != null ? Long.parseLong(String.valueOf(row.get("cnt"))) : 0;
            User u = users.get(inviterId);
            java.util.Map<String, Object> item = new java.util.HashMap<>();
            item.put("userId", inviterId);
            item.put("nickName", u != null && u.getNickName() != null ? u.getNickName() : "校园用户");
            item.put("headimgUrl", u != null ? u.getHeadimgUrl() : null);
            item.put("isOfficial", u != null ? u.getIsOfficial() : null);
            item.put("inviteCount", cnt);
            result.add(item);
        }
        return result;
    }

    @Override
    public boolean hasBoundPhone(String userId) {
        if (!StringUtils.hasText(userId)) return false;
        User u = getById(userId);
        return u != null && StringUtils.hasText(u.getPhoneHash());
    }

    @Override
    public Page<User> pageUsers(int page, int size, String keyword, Integer state, Integer schoolId) {
        // P2-2说明: keyword 搜索使用 LIKE 模糊匹配，当前校园论坛用户量 < 10万性能可接受。
        // 如用户量增长到 10万+，建议迁移到 ES 全文索引或添加 nickname 前缀索引。
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            wrapper.like(User::getNickName, keyword);
        }
        if (state != null) {
            wrapper.eq(User::getUserState, state);
        }
        // 审计P1修复(租户隔离): 管理端用户列表按校过滤——此前校级管理员可枚举全平台用户
        if (schoolId != null) {
            wrapper.eq(User::getSchoolId, schoolId);
        }
        wrapper.orderByDesc(User::getCreateTime);
        return page(new Page<>(page, size), wrapper);
    }

    /**
     * 调用微信 code2Session
     * 接入真实微信API: https://api.weixin.qq.com/sns/jscode2session
     */
    private String wxCode2Session(String code, String schoolAppId) {
        // V10-5(P2)修复: js_code 是一次性登录凭据，禁止明文落日志（A6 同类残留）。
        // 只输出长度 + 前4位掩码保留可关联性（与 A1"前4位非敏感"口径一致）。
        log.info("wxCode2Session: codeLen={}, codePrefix={}, appId={}",
                code == null ? -1 : code.length(),
                code == null ? "null" : code.substring(0, Math.min(4, code.length())) + "***",
                schoolAppId);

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
            // P3-10修复: 对 code 进行 URL 编码，防止特殊字符导致 URL 拼接异常
            String encodedCode = URLEncoder.encode(code, StandardCharsets.UTF_8);
            String encodedAppId = URLEncoder.encode(appId, StandardCharsets.UTF_8);
            String encodedAppSecret = URLEncoder.encode(appSecret, StandardCharsets.UTF_8);
            // 调用微信 code2Session API
            String url = String.format(
                    "https://api.weixin.qq.com/sns/jscode2session?appid=%s&secret=%s&js_code=%s&grant_type=authorization_code",
                    encodedAppId, encodedAppSecret, encodedCode);

            ResponseEntity<Map<String, Object>> resp = sharedRestClient.get()
                    .uri(url)
                    .retrieve()
                    .toEntity(new org.springframework.core.ParameterizedTypeReference<Map<String, Object>>() {});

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
                    // A2(可观测性审计)修复: 异常响应可能含 session_key/unionid，全量响应体严禁落日志，
                    // 只输出字段名集合与敏感字段存在性
                    log.error("微信code2Session返回空openid: keys={}, hasSessionKey={}, hasUnionid={}",
                            body.keySet(), body.containsKey("session_key"), body.containsKey("unionid"));
                    throw new BusinessException(ErrorCode.WECHAT_API_ERROR, "微信登录返回空openid");
                }

                // 缓存session_key到Redis (后续解密手机号用)
                // Bug #168: session_key TTL 从7天缩短为3天，减少敏感信息泄露窗口
                if (sessionKey != null) {
                    redisTemplate.opsForValue().set(
                            "wechat:session:" + openId,
                            sessionKey,
                            Duration.ofDays(3));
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
     * SVC-037: 优先从 School 表查询 appId 对应的 appSecret，降级使用全局配置
     */
    private String getWeChatAppSecret(String appId) {
        if (appId != null && !appId.isEmpty()) {
            // SVC-037: 从 School 表查询 appId 对应的 appSecret
            School school = schoolMapper.selectOne(
                    new LambdaQueryWrapper<School>().eq(School::getAppId, appId));
            if (school != null && school.getAppSecret() != null && !school.getAppSecret().isEmpty()) {
                return schoolEncryptConfig == null
                        ? school.getAppSecret()
                        : schoolEncryptConfig.decrypt(school.getAppSecret());
            }
            log.warn("School 表中未找到 appId={} 对应的 appSecret，降级使用全局配置", appId);
        }
        return defaultAppSecret;
    }

    /**
     * P3-9修复: 构建带超时配置的 ClientHttpRequestFactory
     * 连接超时5秒，读取超时10秒
     * 使用 Duration 参数避免 Spring Framework 6.1+ 弃用警告
     */
    private static org.springframework.http.client.ClientHttpRequestFactory buildRequestFactoryWithTimeouts() {
        org.springframework.http.client.SimpleClientHttpRequestFactory factory =
                new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(10));
        return factory;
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

    /**
     * BUG-4修复: 登录成功后写入登录记录（loginType: 1=微信 2=手机号 3=管理员）。
     * <p>IP 使用项目统一的代理感知 ClientIpUtils 从当前请求上下文解析，
     * 任何失败都不能阻断登录主流程。
     */
    private void recordLoginRecord(String userId, int loginType) {
        if (loginRecordService == null) {
            return;
        }
        try {
            String loginIp = null;
            String deviceInfo = null;
            org.springframework.web.context.request.RequestAttributes attrs =
                    org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
            if (attrs instanceof org.springframework.web.context.request.ServletRequestAttributes servletAttrs) {
                loginIp = ClientIpUtils.getClientIp(servletAttrs.getRequest());
                deviceInfo = servletAttrs.getRequest().getHeader("User-Agent");
            }
            loginRecordService.recordLogin(userId, loginType, loginIp, deviceInfo);
        } catch (Exception e) {
            log.warn("写入登录记录失败: userId={}, loginType={}, error={}", userId, loginType, e.getMessage());
        }
    }

    /** T2.4: 注销冷静期天数 */
    private static final int ACCOUNT_DELETION_COOLING_PERIOD_DAYS = 15;

    /**
     * T2.4: 用户注销 — 真实清理流程（假注销修复）。
     * <p>立即匿名化 PII 字段，状态置为 3（注销冷静期），冷静期到期后由定时任务完成物理清理。
     * <p>铁律：不留开关、不留兼容分支、直接删除/匿名化旧实现。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteAccount(String userId) {
        if (!StringUtils.hasText(userId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "用户ID不能为空");
        }
        User user = getById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND, "用户不存在");
        }
        int currentState = user.getUserState() != null ? user.getUserState() : 0;
        if (currentState == 3 || currentState == 4) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "用户已注销或正在注销中");
        }

        // BUG-7修复: 在置空前先读出 openId，用于注销后清理 wechat:session:{openId} 缓存
        String openId = user.getOpenId();

        // DIMC-03: 注销在途单同步清理 — 在 PII 匿名化之前执行（下游各域按用户ID定位在途单，
        // 与用户行内容无耦合，先做只为语义上"先清纠纷再匿名"）。每域独立 try-catch：
        // 任一域失败仅 log.error 留人工兜底（对齐 docs/operations/KNOWN-ISSUES-AND-OPS.md 人工SOP），
        // 绝不阻塞注销主流程。
        cleanupInFlightBusinessForDeletion(userId);

        // BUG-1修复: MyBatis-Plus updateById 默认 NOT_NULL 更新策略会跳过 null 字段，
        // 原先 setXxx(null) + updateById 对数据库一个都不生效（假注销，PII 全部残留）。
        // 改用 LambdaUpdateWrapper.set(column, null) 显式生成 `col = NULL`，不受字段更新策略影响。
        update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<User>()
                .eq(User::getUserId, userId)
                .set(User::getNickName, "已注销用户")
                .set(User::getHeadimgUrl, null)
                .set(User::getPhone, null)
                .set(User::getPhoneHash, null)
                .set(User::getPassword, null)
                .set(User::getEmail, null)
                .set(User::getIdCardUrl, null)
                .set(User::getStuNum, null)
                .set(User::getOpenId, null)
                .set(User::getUnionId, null)
                .set(User::getCity, null)
                .set(User::getIntroduction, null)
                .set(User::getLastIp, null)
                .set(User::getInviter, null)
                // 状态置为 3 = 注销冷静期
                .set(User::getUserState, 3)
                .set(User::getUpdateTime, LocalDateTime.now()));
        log.info("用户注销申请已提交，进入冷静期: userId={}", userId);

        // Bug #94/#169: 注销后立即清除用户公开信息缓存
        try {
            redisTemplate.delete("user:public:" + userId);
        } catch (Exception e) {
            log.warn("清除用户缓存失败: userId={}, error={}", userId, e.getMessage());
        }

        // Bug #170: 注销后清除RefreshToken
        try {
            redisTemplate.delete(CommonConstants.REFRESH_TOKEN_KEY + userId);
        } catch (Exception e) {
            log.warn("清除用户RefreshToken失败: userId={}, error={}", userId, e.getMessage());
        }

        // Bug #168补充: 清除session_key缓存
        // BUG-7修复: 使用置空前保留的局部变量 openId（原实现先置空再判空，条件恒为 false，缓存永不清理）
        if (openId != null) {
            try {
                redisTemplate.delete("wechat:session:" + openId);
            } catch (Exception e) {
                log.warn("清除session_key缓存失败: userId={}, error={}", userId, e.getMessage());
            }
        }
    }

    /**
     * DIMC-03 (dim-consistency B-3/B-4/B-5): 注销在途单清理编排。
     *
     * 各域最终行为（最小安全实现 — 只保证"不产生新纠纷"，完整清算 SOP 留产品定义）:
     *  - 跑腿(errand B-3): 发布者 PENDING/PAID 单自动取消并原路退款，ACCEPTED 单转平台代管仲裁；
     *    骑手侧 ACCEPTED 单取消并退款发布者（详见 ErrandOrderService#cleanupInFlightOrdersForDeletion）；
     *  - 二手(trade B-4): 卖家在售商品批量下架(orderState 0→3)并删 ES 索引；
     *  - 组局(social B-5): 组织者进行中组局批量置已结束(status 1→2)；
     *  - 报名活动(social B-5): 组织者报名中活动批量置已结束(state 0→1)，
     *    已报名记录保持、核销码自然失效（组织者线下知悉，设计豁免项）;
     *  - 抽奖: 豁免不处理 — 自动开奖自愈（DIMC-03 设计豁免项）；中奖人=注销用户则奖品作废由 Casino 自行处理。
     *
     * 每域独立 try-catch：失败仅 log.error 留人工兜底，绝不阻塞注销主流程；
     * 依赖经 @Autowired(required=false) 注入，单测上下文未注入时整段跳过（null 安全）。
     */
    private void cleanupInFlightBusinessForDeletion(String userId) {
        if (errandOrderService != null) {
            try {
                int handled = errandOrderService.cleanupInFlightOrdersForDeletion(userId);
                log.info("注销清理-在途跑腿单: userId={}, handled={}", userId, handled);
            } catch (Exception e) {
                log.error("注销清理-在途跑腿单处理异常(留人工兜底): userId={}", userId, e);
            }
        }
        if (secondhandService != null) {
            try {
                int delisted = secondhandService.delistOnSaleItemsForDeletion(userId);
                log.info("注销清理-在售二手商品: userId={}, delisted={}", userId, delisted);
            } catch (Exception e) {
                log.error("注销清理-在售二手商品下架异常(留人工兜底): userId={}", userId, e);
            }
        }
        if (partyService != null) {
            try {
                int ended = partyService.endOpenPartiesForDeletion(userId);
                log.info("注销清理-进行中组局: userId={}, ended={}", userId, ended);
            } catch (Exception e) {
                log.error("注销清理-组局结束异常(留人工兜底): userId={}", userId, e);
            }
        }
        if (signUpService != null) {
            try {
                int closed = signUpService.closeOpenActivitiesForDeletion(userId);
                log.info("注销清理-报名中活动: userId={}, closed={}", userId, closed);
            } catch (Exception e) {
                log.error("注销清理-报名活动关闭异常(留人工兜底): userId={}", userId, e);
            }
        }
    }

    /**
     * T2.4: 处理冷静期到期的注销请求。
     * <p>冷静期 15 天，到期后将用户状态置为 4（已注销）。
     * 关联内容（发帖/评论）的匿名展示由 content 域处理（跨域提需求单）。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int processPendingDeletions() {
        LocalDateTime cutoff = LocalDateTime.now().minusDays(ACCOUNT_DELETION_COOLING_PERIOD_DAYS);
        List<User> pendingUsers = list(new LambdaQueryWrapper<User>()
                .eq(User::getUserState, 3)
                .le(User::getUpdateTime, cutoff));
        int processed = 0;
        for (User user : pendingUsers) {
            // 状态置为 4 = 已注销（物理清理完成）
            user.setUserState(4);
            user.setUpdateTime(LocalDateTime.now());
            updateById(user);
            processed++;
            log.info("用户注销完成（冷静期到期）: userId={}", user.getUserId());
        }
        if (processed > 0) {
            log.info("注销冷静期处理: 共处理 {} 个用户", processed);
        }
        return processed;
    }

    /**
     * T2.9: 从用户实体解析真实角色，删除全仓 JWT 角色硬编码。
     *
     * <p>角色判定规则：
     * <ul>
     *   <li>userType == 9 → "admin"（系统内置管理员）</li>
     *   <li>其余 → "user"</li>
     * </ul>
     * 调用方（loginByWechat / loginByPhone / refreshToken）统一使用此方法，
     * 不再内联硬编码 "user"。管理员白名单校验由 AuthController.adminLogin 负责，
     * 普通登录链路只需识别 userType==9 的内置管理员。
     *
     * @param user 用户实体，可为 null（刷新Token时用户已删除的降级场景）
     * @return 角色字符串，"admin" 或 "user"
     */
    private String resolveRole(User user) {
        if (user == null || user.getUserType() == null) {
            return "user";
        }
        return user.getUserType() == 9 ? "admin" : "user";
    }
}
