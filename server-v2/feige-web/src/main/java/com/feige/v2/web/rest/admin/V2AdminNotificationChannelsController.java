package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.platform.port.NotificationChannelConfigPort;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 通知渠道配置管理端（V111 {@code notification_channel_config}，GLOBAL）。
 *
 * <p>按 kind 配置：微信小程序订阅消息模板 ID、服务号模板消息模板 ID、小程序跳转路由模板、
 * 三路渠道开关（订阅/服务号/站内信）、模板 data 字段映射。
 *
 * <p><b>未配置模板 ID = 该渠道 fail-closed 降级站内信</b>，绝不伪装成功。模板 ID 必须先在
 * 微信公众平台申请到后填入；空字符串/空 = 未配置。
 *
 * <p>权限键 {@code notification.channel}（由 AdminPermissionInterceptor 裁决）；写操作带
 * updated_by = admin actorId，配合 operation_audit 双轨追溯。读路径不缓存，保存即生效。
 */
@RestController
@RequestMapping("/api/v2/admin/notification-channels")
public class V2AdminNotificationChannelsController {

    private final NotificationChannelConfigPort config;
    private final AdminAuditService adminAudit;

    public V2AdminNotificationChannelsController(NotificationChannelConfigPort config,
                                                 AdminAuditService adminAudit) {
        this.config = Objects.requireNonNull(config, "config");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
    }

    /** 列表：所有 kind 的渠道配置（模板 ID 原样返回，供管理端回显）。 */
    @GetMapping
    public Map<String, Object> list(HttpServletRequest request) {
        V2AdminRequests.administrator(request);
        List<Map<String, Object>> rows = config.listAll().stream()
                .map(V2AdminNotificationChannelsController::rowToJson)
                .toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", rows);
        out.put("count", rows.size());
        return out;
    }

    /** 更新某 kind：模板 ID 传空串 = 清空（该渠道回落到未配置）。 */
    @PutMapping("/{kind}")
    public Map<String, Object> update(@PathVariable String kind,
                                      @RequestBody @Valid NotificationChannelUpdateRequest body,
                                      HttpServletRequest request) {
        var admin = V2AdminRequests.administrator(request);
        if (kind == null || kind.isBlank() || kind.length() > 64) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("通知渠道配置 kind 缺失或超过 64 字符");
        }
        NotificationChannelConfigPort.ConfigView before = config.findByKind(kind).orElse(null);
        config.upsert(kind,
                body.subscribeTemplateId(),
                body.officialTemplateId(),
                body.routeTemplate(),
                body.channelFlagsJson(),
                body.fieldMappingJson(),
                admin.actorId().value());
        NotificationChannelConfigPort.ConfigView saved = config.findByKind(kind)
                .orElseThrow(() -> new IllegalStateException("保存后读回失败 kind=" + kind));
        // 全局配置影响所有学校，必须落 operation_audit；旧实现只在注释里声称"双轨"，
        // 实际没有任何审计写入（2026-12-22 检查发现）。只记 kind/开关摘要，不记任何秘密材料。
        adminAudit.record(admin, AdminAuditService.SensitiveAction.NOTIFICATION_CHANNELS_UPDATE,
                "notification_channel_config", null,
                "通知渠道配置变更（模板/路由/通道开关）", null,
                before == null ? null : summary(before), summary(saved),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("saved", rowToJson(saved));
        out.put("updatedBy", admin.actorId().value());
        out.put("updatedAt", saved.updatedAt() == null ? null : saved.updatedAt().toString());
        return out;
    }

    private static Map<String, Object> rowToJson(NotificationChannelConfigPort.ConfigView view) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("kind", view.kind());
        row.put("subscribeTemplateId", view.subscribeTemplateId());
        row.put("officialTemplateId", view.officialTemplateId());
        row.put("routeTemplate", view.routeTemplate());
        row.put("subscribe", view.flags().subscribe());
        row.put("official", view.flags().official());
        row.put("inApp", view.flags().inApp());
        row.put("titleField", view.fieldMapping().titleField());
        row.put("bodyField", view.fieldMapping().bodyField());
        row.put("updatedBy", view.updatedBy());
        row.put("updatedAt", view.updatedAt() == null ? null : view.updatedAt().toString());
        return row;
    }

    private static String summary(NotificationChannelConfigPort.ConfigView view) {
        return "kind=" + view.kind()
                + " subscribe=" + view.flags().subscribe()
                + " official=" + view.flags().official()
                + " inApp=" + view.flags().inApp()
                + " route=" + (view.routeTemplate() == null ? "" : view.routeTemplate());
    }

    /** 写请求体：模板 ID 可空（空 = 未配置/清空）。 */
    public record NotificationChannelUpdateRequest(
            @Size(max = 128) String subscribeTemplateId,
            @Size(max = 128) String officialTemplateId,
            @Size(max = 255) String routeTemplate,
            @Pattern(regexp = "^\\{.*}$|^$", message = "channelFlagsJson 必须是 JSON 对象")
            String channelFlagsJson,
            @Pattern(regexp = "^\\{.*}$|^$", message = "fieldMappingJson 必须是 JSON 对象")
            String fieldMappingJson) {
    }
}
