package com.feige.common.config;

import com.feige.common.utils.ClientIpUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

import jakarta.annotation.PostConstruct;

/**
 * P3-7修复 (COMMON-IP-01): 可信代理 IP 前缀配置
 * 从 application.yml 读取 security.trusted-proxy-prefixes 属性，
 * 启动时注入到 ClientIpUtils，替代硬编码列表。
 */
@Slf4j
@Configuration
public class TrustedProxyConfig {

    @Value("${security.trusted-proxy-prefixes:}")
    private String trustedProxyPrefixes;

    @PostConstruct
    public void init() {
        if (trustedProxyPrefixes != null && !trustedProxyPrefixes.isEmpty()) {
            ClientIpUtils.setTrustedProxyPrefixes(trustedProxyPrefixes);
            log.info("可信代理前缀已从配置加载: {}", trustedProxyPrefixes);
        } else {
            log.info("未配置 security.trusted-proxy-prefixes，使用默认内网网段");
        }
    }
}
