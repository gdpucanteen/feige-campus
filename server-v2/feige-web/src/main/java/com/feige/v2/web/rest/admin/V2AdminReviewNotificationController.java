package com.feige.v2.web.rest.admin;

import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.web.sse.AdminReviewNotificationHub;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 管理端人工审核队列推送订阅口（V82）：{@code GET /api/v2/admin/review-notifications/stream}。
 *
 * <p>鉴权与粗闸照常在本方法调用栈内同步完成（未认证 401 / 非管理角色 403 必须以真实状态码
 * 到达——流一旦开始就只剩 SSE 帧）；细闸 {@code overview.read}（AdminPermissionInterceptor
 * 注册表）与概况页的队列读同权限域：能看概况的人才能订阅"队列来了新东西"。
 * 放在 rest.admin 而非 web.sse：{@code V2AdminRequests} 是包内类，SSE 端点的入口闸
 * 必须与全部管理端路由同一份实现；扇出枢纽本体（{@link AdminReviewNotificationHub}）
 * 才是 web.sse 的住民。
 *
 * <p>客户端口径：浏览器原生 {@code EventSource} 带不了 {@code Authorization} 头
 * （V2 会话是 Bearer token，不是 Cookie），管理端用 fetch 流式读本端点
 * （见 {@code apps/admin/src/v2/shared/reviewNotifications.ts}），断线指数退避重连。
 */
@RestController
@RequestMapping("/api/v2/admin/review-notifications")
public class V2AdminReviewNotificationController {

    private final AdminReviewNotificationHub hub;

    public V2AdminReviewNotificationController(AdminReviewNotificationHub hub) {
        this.hub = Objects.requireNonNull(hub, "hub");
    }

    /** 订阅本租户的人工审核队列提醒（SSE，长连接；订阅即回 connected 注释帧）。 */
    @GetMapping("/stream")
    public SseEmitter stream(HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        return hub.subscribe(actor.tenantId());
    }
}
