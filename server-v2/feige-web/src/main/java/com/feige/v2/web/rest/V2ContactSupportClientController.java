package com.feige.v2.web.rest;

import com.feige.v2.platform.operation.PlatformContactConfigService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Objects;

/**
 * 平台客服联系方式的 client 端（V137）：帮助页「微信客服」入口读这份 GLOBAL 单行配置。
 *
 * <p>匿名可达（{@code V2GatewayProperties} 公开集登记）：帮助页在登录前后都可达，
 * 客服引导不该以登录态为前提。响应只回二维码媒体 ID 与公告两项——未配置时两字段均为
 * null，端上据此 fail-closed 隐藏入口，不渲染空卡片。媒体以 UUID 引用，端上经
 * {@code POST /api/v2/media/download-urls} 换短时效签名 URL，本接口永不返回过期地址；
 * 响应不含 version/updatedBy 等管理面元数据（C 端用不上，少一格是一格攻击面）。
 */
@RestController
public class V2ContactSupportClientController {

    private final PlatformContactConfigService contactConfig;

    public V2ContactSupportClientController(PlatformContactConfigService contactConfig) {
        this.contactConfig = Objects.requireNonNull(contactConfig, "contactConfig");
    }

    @GetMapping("/api/v2/contact-support")
    public ContactSupportView client() {
        var resolved = contactConfig.current();
        return new ContactSupportView(
                resolved.config().serviceQrMediaId(),
                resolved.config().announcement());
    }

    /** 契约 {@code ContactSupportView}：两格都可空 = 未配置（端上隐藏入口）。 */
    public record ContactSupportView(String serviceQrMediaId, String announcement) {
    }
}
