package com.feige.v2.web.rest.messaging;

import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.platform.port.NotificationChannelConfigPort;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户可读的订阅消息模板配置（契约 {@code GET /api/v2/notification-subscriptions}）。
 *
 * <p>微信 {@code wx.requestSubscribeMessage} 需要客户端持有模板 ID；模板 ID 只在管理端
 * {@code notification_channel_config} 里配置。此前小程序用一张空串占位表，"订阅"永远静默跳过——
 * 管理端填了模板也不生效。本端点把"已启用订阅渠道且有模板 ID"的 kind 下发给已登录用户，
 * 客户端据此决定弹不弹授权窗。模板 ID 是微信分配的公开标识，不含 appsecret 或用户数据。
 *
 * <p>只读、无写副作用；未配置的 kind 不出现在响应里（客户端按"未配置=不弹窗"处理）。
 */
@RestController
@RequestMapping("/api/v2/notification-subscriptions")
public class V2NotificationSubscriptionController {

    private final NotificationChannelConfigPort config;

    public V2NotificationSubscriptionController(NotificationChannelConfigPort config) {
        this.config = Objects.requireNonNull(config, "config");
    }

    @GetMapping
    public SubscribeConfigResponse list(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        Objects.requireNonNull(actor, "actor");
        List<SubscribeTemplate> items = config.listAll().stream()
                .filter(view -> view.flags().subscribe())
                .filter(view -> view.subscribeTemplateId() != null && !view.subscribeTemplateId().isBlank())
                .map(view -> new SubscribeTemplate(view.kind(), view.subscribeTemplateId()))
                .toList();
        return new SubscribeConfigResponse(items);
    }

    /** 契约 {@code NotificationSubscribeConfigResponse}。 */
    public record SubscribeConfigResponse(List<SubscribeTemplate> items) {
    }

    /** 契约 {@code NotificationSubscribeTemplate}：kind 与微信订阅消息模板 ID。 */
    public record SubscribeTemplate(String kind, String subscribeTemplateId) {
    }
}
