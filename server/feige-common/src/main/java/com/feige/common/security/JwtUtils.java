package com.feige.common.security;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.DecodedJWT;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT工具类 — 双Token机制 (Access 30min + Refresh 7d)
 * 替代旧系统简单的token生成方式
 *
 * 安全修复: Access Token和Refresh Token使用不同的密钥签名
 * 防止一个密钥泄露后两种Token都被伪造
 *
 * COMMON-JWT-01修复: 密钥通过 @Value 从 Spring 配置读取，支持环境变量注入。
 * 生产环境应通过环境变量或密钥管理服务（如 Vault/KMS）注入密钥，
 * application.yml 中只保留占位符 ${JWT_ACCESS_SECRET}，
 * 禁止将硬编码密钥提交到 Git 仓库。
 *
 * Bug #46/#101修复: @PostConstruct 中校验 HMAC 密钥长度，
 * HS256 >= 32 bytes, HS384 >= 48 bytes, HS512 >= 64 bytes，
 * 长度不足则抛异常阻止启动。
 *
 * Bug #102修复: Token 生成时设置 subject("access"/"refresh")，
 * verify() 中校验 subject，防止 AccessToken 和 RefreshToken 被混用。
 */
@Slf4j
@Component
public class JwtUtils {

    private final Algorithm accessAlgorithm;
    private final Algorithm refreshAlgorithm;
    private final long accessExpire;
    private final long refreshExpire;

    private final String issuer;
    private final String audience;

    /**
     * Token 类型常量 — Bug #102修复
     */
    public static final String TOKEN_TYPE_ACCESS = "access";
    public static final String TOKEN_TYPE_REFRESH = "refresh";

    // COMMON-JWT-01修复: 密钥通过 @Value 注入，支持环境变量占位符 ${JWT_ACCESS_SECRET}
    // 生产环境配置示例: jwt.access-secret=${JWT_ACCESS_SECRET:}
    // 禁止在 application.yml 中硬编码密钥
    public JwtUtils(
            @Value("${jwt.access-secret}") String accessSecret,
            @Value("${jwt.refresh-secret}") String refreshSecret,
            @Value("${jwt.access-expire:1800}") long accessExpire,
            @Value("${jwt.refresh-expire:604800}") long refreshExpire,
            @Value("${jwt.issuer:feige-campus}") String issuer,
            @Value("${jwt.audience:feige-api}") String audience
    ) {
        // Bug #46/#101修复: 在构造函数中校验密钥长度
        // HMAC-SHA256 要求密钥长度 >= 32 bytes (256 bits)
        validateSecretLength(accessSecret, "jwt.access-secret");
        validateSecretLength(refreshSecret, "jwt.refresh-secret");

        // 安全修复: Access和Refresh使用不同的密钥签名
        this.accessAlgorithm = Algorithm.HMAC256(accessSecret);
        this.refreshAlgorithm = Algorithm.HMAC256(refreshSecret);
        this.accessExpire = accessExpire;
        this.refreshExpire = refreshExpire;
        // INFRA-025修复: 添加issuer和audience用于Token验证
        this.issuer = issuer;
        this.audience = audience;
    }

    /**
     * Bug #46/#101修复: 校验 HMAC 密钥长度
     * HMAC-SHA256 要求密钥 >= 32 bytes (256 bits)
     * HMAC-SHA384 要求密钥 >= 48 bytes (384 bits)
     * HMAC-SHA512 要求密钥 >= 64 bytes (512 bits)
     *
     * 当前使用 HMAC256，因此要求 >= 32 bytes。
     * 密钥长度不足会导致签名强度不够，容易被暴力破解。
     *
     * @param secret 密钥字符串
     * @param name 密钥名称（用于错误消息）
     * @throws IllegalStateException 密钥长度不足时抛出异常，阻止应用启动
     */
    private void validateSecretLength(String secret, String name) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException(
                name + " 未配置！请通过环境变量设置（如 JWT_ACCESS_SECRET）");
        }
        int length = secret.getBytes(StandardCharsets.UTF_8).length;
        if (length < 32) {
            throw new IllegalStateException(
                name + " 长度不足！当前长度=" + length + " bytes，HMAC-SHA256 要求至少 32 bytes (256 bits)。" +
                "请使用至少 32 字符的随机字符串作为密钥。");
        }
        log.info("{} 密钥长度校验通过: {} bytes", name, length);
    }

    /**
     * Bug #46/#101修复: @PostConstruct 二次校验（确保Bean初始化完成后密钥有效）
     * 已在构造函数中校验，此处仅做日志确认
     */
    @PostConstruct
    void postConstruct() {
        log.info("JWT工具类初始化完成: issuer={}, audience={}, accessExpire={}s, refreshExpire={}s",
                issuer, audience, accessExpire, refreshExpire);
    }

    /**
     * 生成 AccessToken
     * INFRA-025修复: 添加 issuer/audience/nbf Claim，增强Token安全性
     * Bug #102修复: 设置 subject="access" 标识Token类型
     */
    public String generateAccessToken(String userId, String role, Long schoolId) {
        Date now = new Date();
        return JWT.create()
                .withIssuer(issuer)
                .withAudience(audience)
                .withSubject(TOKEN_TYPE_ACCESS)
                .withClaim("userId", userId)
                .withClaim("role", role)
                .withClaim("schoolId", schoolId)
                .withIssuedAt(now)
                .withNotBefore(now)
                .withExpiresAt(new Date(now.getTime() + accessExpire * 1000))
                .sign(accessAlgorithm);
    }

    /**
     * 生成 RefreshToken — 使用独立的refresh密钥签名
     * INFRA-025修复: 添加 issuer/audience/nbf Claim
     * Bug #102修复: 设置 subject="refresh" 标识Token类型
     */
    public String generateRefreshToken(String userId) {
        Date now = new Date();
        return JWT.create()
                .withIssuer(issuer)
                .withAudience(audience)
                .withSubject(TOKEN_TYPE_REFRESH)
                .withClaim("userId", userId)
                .withIssuedAt(now)
                .withNotBefore(now)
                .withExpiresAt(new Date(now.getTime() + refreshExpire * 1000))
                .sign(refreshAlgorithm);
    }

    /**
     * 验证并解析AccessToken
     * INFRA-025修复: 验证 issuer 和 audience
     * COMMON-JWT-02修复: 验证失败时抛出异常而非返回null，强制调用方处理异常，防止NPE
     * 调用方应捕获异常并返回401，不应忽略验证失败
     *
     * Bug #102修复: 校验 subject="access"，防止 RefreshToken 被当作 AccessToken 使用
     */
    public DecodedJWT verify(String token) {
        if (token == null || token.isBlank()) {
            throw new com.auth0.jwt.exceptions.JWTVerificationException("Token不能为空");
        }
        return JWT.require(accessAlgorithm)
                .withIssuer(issuer)
                .withAudience(audience)
                .withSubject(TOKEN_TYPE_ACCESS)
                .build()
                .verify(token);
    }

    /**
     * 验证并解析RefreshToken — 使用refresh密钥
     * INFRA-025修复: 验证 issuer 和 audience
     * COMMON-JWT-02修复: 验证失败时抛出异常而非返回null，强制调用方处理异常
     *
     * Bug #102修复: 校验 subject="refresh"，防止 AccessToken 被当作 RefreshToken 使用
     */
    public DecodedJWT verifyRefreshToken(String token) {
        if (token == null || token.isBlank()) {
            throw new com.auth0.jwt.exceptions.JWTVerificationException("RefreshToken不能为空");
        }
        return JWT.require(refreshAlgorithm)
                .withIssuer(issuer)
                .withAudience(audience)
                .withSubject(TOKEN_TYPE_REFRESH)
                .build()
                .verify(token);
    }

    /**
     * 从AccessToken中提取用户ID
     * COMMON-JWT-02修复: verify抛异常时返回null，调用方需检查null
     */
    public String getUserId(String token) {
        try {
            DecodedJWT jwt = verify(token);
            return jwt.getClaim("userId").asString();
        } catch (Exception e) {
            log.debug("JWT getUserId验证失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 从RefreshToken中提取用户ID
     */
    public String getUserIdFromRefreshToken(String token) {
        try {
            DecodedJWT jwt = verifyRefreshToken(token);
            return jwt.getClaim("userId").asString();
        } catch (Exception e) {
            log.debug("RefreshToken getUserId验证失败: {}", e.getMessage());
            return null;
        }
    }

    public String getRole(String token) {
        try {
            DecodedJWT jwt = verify(token);
            return jwt.getClaim("role").asString();
        } catch (Exception e) {
            log.debug("JWT getRole验证失败: {}", e.getMessage());
            return null;
        }
    }

    public Long getSchoolId(String token) {
        try {
            DecodedJWT jwt = verify(token);
            return jwt.getClaim("schoolId").asLong();
        } catch (Exception e) {
            log.debug("JWT getSchoolId验证失败: {}", e.getMessage());
            return null;
        }
    }

    public boolean isValid(String token) {
        try {
            verify(token);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
