package com.feige.web.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 生产环境启动安全校验器
 * 
 * 在 prod profile 下启动时检查关键安全配置，
 * 如果发现使用了 dev 默认值或空值，打印警告日志。
 * 
 * I3/I4/I5 修复: 防止生产环境误用开发默认密钥
 * S7 修复: CRITICAL 级别安全问题应 throw 阻止启动
 * INFRA-045修复: 改为监听 ContextRefreshedEvent，在所有Bean初始化后、应用完全就绪前进行安全校验，
 * 比原来的ApplicationReadyEvent更早发现问题，减少误用不安全配置的时间窗口。
 * 注: 不使用ApplicationPreparedEvent是因为@Component Bean在该事件时尚未创建。
 */
@Slf4j
@Component
public class ProductionSecurityValidator {

    private final Environment env;

    @Value("${jwt.access-secret:}")
    private String jwtAccessSecret;

    @Value("${jwt.refresh-secret:}")
    private String jwtRefreshSecret;

    @Value("${phone.hmac-secret:}")
    private String phoneHmacSecret;

    @Value("${spring.datasource.password:}")
    private String dbPassword;

    @Value("${spring.data.redis.password:}")
    private String redisPassword;

    @Value("${wechat.app.secret:}")
    private String wechatAppSecret;

    private static final String[] DEV_DEFAULT_MARKERS = {
        "dev-access-secret", "dev-refresh-secret", "dev-hmac-secret"
    };

    public ProductionSecurityValidator(Environment env) {
        this.env = env;
    }

    @EventListener(ContextRefreshedEvent.class)
    public void validateProductionSecurity() {
        boolean isProd = env.matchesProfiles("prod");
        if (!isProd) {
            return;
        }

        log.warn("====== 生产环境安全校验 ======");

        int warningCount = 0;

        // 1. JWT 密钥校验
        if (isDevDefault(jwtAccessSecret)) {
            log.error("[I3-严重] JWT_ACCESS_SECRET 使用了开发默认值！生产环境必须通过环境变量设置独立密钥。");
            warningCount++;
        }
        if (isDevDefault(jwtRefreshSecret)) {
            log.error("[I3-严重] JWT_REFRESH_SECRET 使用了开发默认值！生产环境必须通过环境变量设置独立密钥。");
            warningCount++;
        }

        // 2. HMAC 密钥校验
        if (isDevDefault(phoneHmacSecret)) {
            log.error("[I4-严重] PHONE_HMAC_SECRET 使用了开发默认值！生产环境必须通过环境变量设置独立密钥。");
            warningCount++;
        }

        // 3. 数据库密码校验
        if (dbPassword == null || dbPassword.isBlank()) {
            log.error("[I5-严重] DB_PASSWORD 为空！生产环境必须设置数据库密码。");
            warningCount++;
        }

        // 4. Redis 密码校验
        if (redisPassword == null || redisPassword.isBlank()) {
            log.error("[I5-严重] REDIS_PASSWORD 为空！生产环境必须设置 Redis 密码。");
            warningCount++;
        }

        // 5. 微信 AppSecret 校验
        if (wechatAppSecret == null || wechatAppSecret.isBlank()) {
            log.warn("[I5-警告] WECHAT_APP_SECRET 未设置，微信登录/支付等功能将不可用。");
            warningCount++;
        }

        // 6. API 文档暴露校验
        if (env.getProperty("springdoc.api-docs.enabled", Boolean.class, false)) {
            log.warn("[I3-警告] springdoc.api-docs 在生产环境中已启用，建议关闭以减少攻击面。");
            warningCount++;
        }

        if (warningCount == 0) {
            log.info("====== 生产环境安全校验通过 ======");
        } else {
            log.error("====== 生产环境安全校验发现 {} 个问题，请立即修复！ ======", warningCount);
            // S7修复: CRITICAL级别的安全问题应阻止启动
            throw new IllegalStateException("生产环境安全校验失败，发现 " + warningCount + " 个安全问题，请检查日志并配置正确的环境变量后重试");
        }
    }

    private boolean isDevDefault(String value) {
        if (value == null || value.isBlank()) {
            return true;
        }
        for (String marker : DEV_DEFAULT_MARKERS) {
            if (value.contains(marker)) {
                return true;
            }
        }
        return false;
    }
}
