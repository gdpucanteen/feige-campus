package com.feige.web.security;

import com.feige.common.constant.CommonConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

/**
 * JWT黑名单服务 — 安全修复
 * 
 * 用于主动吊销JWT Token:
 * - 用户注销登录时将Token加入黑名单
 * - 管理员封禁用户时将该用户所有Token加入黑名单
 * - Token在过期前一直有效，黑名单中存在则拒绝
 *
 * Redis Key设计:
 *   {prefix}token:blacklist:{token} → "1"  (TTL = Token剩余有效期)
 *   {prefix}token:blacklist:user:{userId} → 时间戳 (该用户在此时间之前签发的Token全部失效)
 *
 * INFRA-011修复: 统一使用 CommonConstants.TOKEN_BLACKLIST_KEY 前缀，消除硬编码不一致
 * INFRA-012修复: 用户黑名单TTL从 @Value("${jwt.refresh-expire}") 动态读取，与Refresh Token有效期一致
 */
@Slf4j
@Service
public class JwtBlacklistService {

    private final StringRedisTemplate redisTemplate;

    // INFRA-011修复: 统一使用 CommonConstants.TOKEN_BLACKLIST_KEY
    private static final String BLACKLIST_KEY_PREFIX = CommonConstants.TOKEN_BLACKLIST_KEY;
    // 用户级黑名单前缀: 复用统一前缀 + "user:"
    private static final String USER_BLACKLIST_KEY_PREFIX = CommonConstants.TOKEN_BLACKLIST_KEY + "user:";

    // INFRA-012修复: TTL从配置动态读取，与Refresh Token有效期一致
    @Value("${jwt.refresh-expire:604800}")
    private long refreshExpireSeconds;

    public JwtBlacklistService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /**
     * 将Token加入黑名单
     * @param token JWT Token
     * @param remainingSeconds Token剩余有效期（秒）
     */
    public void blacklistToken(String token, long remainingSeconds) {
        if (remainingSeconds <= 0) return;
        String key = BLACKLIST_KEY_PREFIX + token;
        redisTemplate.opsForValue().set(key, "1", remainingSeconds, TimeUnit.SECONDS);
        log.info("Token已加入黑名单，剩余有效期{}秒", remainingSeconds);
    }

    /**
     * 检查Token是否在黑名单中
     * H5修复: 用单次GET替代hasKey→get的TOCTOU，避免Key在两次调用间过期
     */
    public boolean isBlacklisted(String token) {
        String key = BLACKLIST_KEY_PREFIX + token;
        // 单次GET: 返回null即表示不在黑名单或已过期
        return redisTemplate.opsForValue().get(key) != null;
    }

    /**
     * 封禁用户所有Token — 记录封禁时间戳，该时间之前签发的Token全部失效
     * @param userId 用户ID
     */
    public void blacklistUser(String userId) {
        String key = USER_BLACKLIST_KEY_PREFIX + userId;
        // INFRA-012修复: TTL使用配置的refresh-expire，不再硬编码7天
        redisTemplate.opsForValue().set(key, String.valueOf(System.currentTimeMillis()),
                refreshExpireSeconds, TimeUnit.SECONDS);
        log.info("用户Token全部封禁: userId={}, TTL={}秒", userId, refreshExpireSeconds);
    }

    /**
     * 检查用户是否被全局封禁Token
     * @param userId 用户ID
     * @return 封禁时间戳（null表示未封禁）
     */
    public Long getUserBlacklistTime(String userId) {
        String key = USER_BLACKLIST_KEY_PREFIX + userId;
        String value = redisTemplate.opsForValue().get(key);
        if (value == null) return null;
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 综合检查: Token是否有效（黑名单 + 用户封禁）
     */
    public boolean isTokenValid(String token, String userId, long issuedAt) {
        // H5修复: 合并为单次GET检查Token黑名单
        // 1. 检查Token是否在黑名单（单次GET，无TOCTOU）
        String tokenKey = BLACKLIST_KEY_PREFIX + token;
        if (redisTemplate.opsForValue().get(tokenKey) != null) {
            log.warn("Token在黑名单中: userId={}", userId);
            return false;
        }

        // 2. 检查用户是否被全局封禁（单次GET）
        String userKey = USER_BLACKLIST_KEY_PREFIX + userId;
        String value = redisTemplate.opsForValue().get(userKey);
        if (value != null) {
            try {
                long blacklistTime = Long.parseLong(value);
                if (issuedAt < blacklistTime) {
                    log.warn("用户Token已被全局封禁: userId={},签发时间={},封禁时间={}", userId, issuedAt, blacklistTime);
                    return false;
                }
            } catch (NumberFormatException e) {
                // 忽略格式错误
            }
        }

        return true;
    }
}
