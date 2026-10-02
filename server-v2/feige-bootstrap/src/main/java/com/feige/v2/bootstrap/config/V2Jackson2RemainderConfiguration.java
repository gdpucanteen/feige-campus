package com.feige.v2.bootstrap.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Jackson 2 余量期桥接（SB4 升级过渡件，登记于 docs/dependency-stack-upgrade-plan-2026-10-02.md B3 台账）。
 *
 * <p>Spring Boot 4 不再自动配置 Jackson 2 的 {@code ObjectMapper}，而 feige-infrastructure 的
 * 事件编解码、支付回调验签、DB JSON 列编解码等 21 处仍是受控保留的 Jackson 2 纯库用法——
 * 其中个别应用服务（如 contentApplicationService）经构造器注入 {@code ObjectMapper}。
 * 这里显式提供容器级实例，让余量迁移完成前这些注入点继续可用。
 * 余量清理（21 文件迁 tools.jackson，见 B3 证据文件）落地时本类<b>整体删除</b>。
 */
@Configuration(proxyBeanMethods = false)
public class V2Jackson2RemainderConfiguration {

    @Bean
    ObjectMapper jackson2RemainderObjectMapper() {
        return new ObjectMapper();
    }
}
