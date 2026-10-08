package com.feige.v2.web.rest;

import com.feige.v2.platform.operation.ForumSettingRegistry;
import com.feige.v2.platform.operation.ForumSettingsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 论坛设置的 client 键（论坛执行计划 B5）：无敏感值的展示参数（页大小等）下发小程序，
 * 供 B7 表态面板/B9 通知偏好等消费。完整键集与写入在管理端 /api/v2/admin/forum/settings。
 */
@RestController
public class V2ForumSettingsClientController {

    private final ForumSettingsService settings;

    public V2ForumSettingsClientController(ForumSettingsService settings) {
        this.settings = settings;
    }

    @GetMapping("/api/v2/forum-settings/client")
    public Map<String, Object> client() {
        return Map.of("values", ForumSettingRegistry.clientView(settings.current().values()));
    }
}
