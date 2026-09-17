package com.feige.web.ws;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * P2-13: WebSocket 健康指标
 * <p>
 * 通过 Spring Actuator 暴露 WebSocket 连接状态
 * 访问 /actuator/health 可查看 WebSocket 组件健康状态
 * </p>
 */
@Slf4j
@Component("websocketHealthIndicator")
@RequiredArgsConstructor
public class WebSocketHealthIndicator implements HealthIndicator {

    private final WebSocketPushService pushService;

    @Override
    public Health health() {
        try {
            long onlineCount = pushService.getOnlineUserCount();
            return Health.up()
                    .withDetail("onlineUsers", onlineCount)
                    .withDetail("status", "healthy")
                    .build();
        } catch (Exception e) {
            log.error("WebSocket健康检查失败: {}", e.getMessage());
            return Health.down()
                    .withDetail("error", e.getMessage())
                    .build();
        }
    }
}
