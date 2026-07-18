package com.feige.common.security;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.DecodedJWT;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Date;

/**
 * JWT工具类 — 双Token机制 (Access 30min + Refresh 7d)
 * 替代旧系统简单的token生成方式
 *
 * 安全修复: Access Token和Refresh Token使用不同的密钥签名
 * 防止一个密钥泄露后两种Token都被伪造
 */
@Slf4j
@Component
public class JwtUtils {

    private final Algorithm accessAlgorithm;
    private final Algorithm refreshAlgorithm;
    private final long accessExpire;
    private final long refreshExpire;

    public JwtUtils(
            @Value("${jwt.access-secret}") String accessSecret,
            @Value("${jwt.refresh-secret}") String refreshSecret,
            @Value("${jwt.access-expire:1800}") long accessExpire,
            @Value("${jwt.refresh-expire:604800}") long refreshExpire
    ) {
        // 安全修复: Access和Refresh使用不同的密钥
        this.accessAlgorithm = Algorithm.HMAC256(accessSecret);
        this.refreshAlgorithm = Algorithm.HMAC256(refreshSecret);
        this.accessExpire = accessExpire;
        this.refreshExpire = refreshExpire;
    }

    /**
     * 生成 AccessToken
     */
    public String generateAccessToken(String userId, String role, Long schoolId) {
        return JWT.create()
                .withSubject("access")
                .withClaim("userId", userId)
                .withClaim("role", role)
                .withClaim("schoolId", schoolId)
                .withIssuedAt(new Date())
                .withExpiresAt(new Date(System.currentTimeMillis() + accessExpire * 1000))
                .sign(accessAlgorithm);
    }

    /**
     * 生成 RefreshToken — 使用独立的refresh密钥签名
     */
    public String generateRefreshToken(String userId) {
        return JWT.create()
                .withSubject("refresh")
                .withClaim("userId", userId)
                .withIssuedAt(new Date())
                .withExpiresAt(new Date(System.currentTimeMillis() + refreshExpire * 1000))
                .sign(refreshAlgorithm);
    }

    /**
     * 验证并解析AccessToken
     */
    public DecodedJWT verify(String token) {
        try {
            return JWT.require(accessAlgorithm).build().verify(token);
        } catch (Exception e) {
            log.warn("JWT验证失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 验证并解析RefreshToken — 使用refresh密钥
     */
    public DecodedJWT verifyRefreshToken(String token) {
        try {
            return JWT.require(refreshAlgorithm).build().verify(token);
        } catch (Exception e) {
            log.warn("RefreshToken验证失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 从AccessToken中提取用户ID
     */
    public String getUserId(String token) {
        DecodedJWT jwt = verify(token);
        return jwt != null ? jwt.getClaim("userId").asString() : null;
    }

    /**
     * 从RefreshToken中提取用户ID
     */
    public String getUserIdFromRefreshToken(String token) {
        DecodedJWT jwt = verifyRefreshToken(token);
        return jwt != null ? jwt.getClaim("userId").asString() : null;
    }

    public String getRole(String token) {
        DecodedJWT jwt = verify(token);
        return jwt != null ? jwt.getClaim("role").asString() : null;
    }

    public Long getSchoolId(String token) {
        DecodedJWT jwt = verify(token);
        return jwt != null ? jwt.getClaim("schoolId").asLong() : null;
    }

    public boolean isValid(String token) {
        return verify(token) != null;
    }
}
