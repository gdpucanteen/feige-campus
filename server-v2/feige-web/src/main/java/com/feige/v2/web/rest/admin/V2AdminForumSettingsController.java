package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.platform.operation.ForumSettingsService;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 论坛设置中心（论坛执行计划 B5）：13 个运行键的管理端读写。
 *
 * <p>保存走乐观锁（expectedVersion）+ 变更理由必填，行内自留审计（version/reason/
 * updated_by/updated_at 四列就是变更记录——审计服务的 SensitiveAction 矩阵是给
 * "看别人的敏感数据"用的，改自己的运行参数不属于那一类）。语义：v1 组装时读取，
 * 保存后重启生效（SocialConfiguration compose-once，热更留二期 Supplier 化）。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminForumSettingsController {

    private final ForumSettingsService settings;

    public V2AdminForumSettingsController(ForumSettingsService settings) {
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    @GetMapping("/forum/settings")
    public ForumSettingsView get(HttpServletRequest request) {
        V2AdminRequests.administrator(request);
        var resolved = settings.current();
        return new ForumSettingsView(resolved.values(), resolved.version(), null, null,
                Instant.now());
    }

    @PutMapping("/forum/settings")
    public ForumSettingsView update(@RequestBody @Valid ForumSettingsUpdateRequest body,
                                    HttpServletRequest request) {
        var admin = V2AdminRequests.administrator(request);
        long version = settings.update(new java.util.HashMap<>(body.overrides()), body.expectedVersion(),
                body.reason(), admin.actorId().value());
        var resolved = settings.current();
        return new ForumSettingsView(resolved.values(), version, body.reason(), admin.actorId().value(),
                Instant.now());
    }

    /** 契约 {@code AdminForumSettings}（values 键集 = 注册表；值经注册表归一为 Object，运行时仍是 Integer 实例，JSON 线格式不变）。 */
    public record ForumSettingsView(Map<String, Object> values, long version, String reason,
                                    String updatedBy, Instant updatedAt) {
    }

    /** 契约 {@code AdminForumSettingsUpdateRequest}。 */
    public record ForumSettingsUpdateRequest(@NotNull Long expectedVersion,
                                             @NotBlank @jakarta.validation.constraints.Size(min = 2, max = 200)
                                             String reason,
                                             @NotNull Map<String, ? extends Number> overrides) {
    }
}
