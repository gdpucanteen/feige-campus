package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.platform.operation.NavConfigService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 底部导航配置的管理端（V107）：全局样式（背景/默认色/选中色/高度）+ 槽位列表
 * （≤5）的读写。
 *
 * <p>保存走乐观锁（expectedVersion）+ 变更理由必填，行内自留审计（version/reason/
 * updated_by/updated_at 四列就是变更记录）。权限键 {@code miniapp.nav} 由
 * {@code AdminPermissionInterceptor} 裁决（本控制器只做角色闸与请求校验）。
 * 服务端逐项校验（内置图标白名单 / media:<uuid> / 路径 / 颜色 / 高度），绝不静默过滤。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminNavConfigController {

    private final NavConfigService navConfig;

    public V2AdminNavConfigController(NavConfigService navConfig) {
        this.navConfig = Objects.requireNonNull(navConfig, "navConfig");
    }

    @GetMapping("/nav-config")
    public AdminNavConfigView get(HttpServletRequest request) {
        V2AdminRequests.administrator(request);
        var resolved = navConfig.current();
        return AdminNavConfigView.from(resolved, null, null);
    }

    @PutMapping("/nav-config")
    public AdminNavConfigView update(@RequestBody @Valid AdminNavConfigUpdateRequest body,
                                     HttpServletRequest request) {
        var admin = V2AdminRequests.administrator(request);
        // 旧管理端（尚未带 skinPolicy 的构建）保存底栏时不得把皮肤策略重置成默认：
        // 缺省即沿用当前值，只有显式提交才改写。
        var skinPolicy = body.skinPolicy() != null
                ? body.skinPolicy()
                : navConfig.current().config().skinPolicy();
        NavConfigService.NavConfig config = new NavConfigService.NavConfig(
                body.items().stream()
                        .map(item -> new NavConfigService.NavItem(
                                item.key(), item.label(), item.icon(), item.selectedIcon(),
                                item.iconSize(), item.color(), item.selectedColor(),
                                item.path(), Boolean.TRUE.equals(item.raised()), item.badge(),
                                item.labelVisible(), item.labelFontSize(), item.slotWidth(),
                                item.activeStyle(), item.activeBgColor(),
                                item.activeBgOpacity(), item.activeBorderOpacity(), item.underlineWidth(),
                                item.glowOpacity(), item.glowRadius(),
                                item.idleOpacity(), item.idleStyle(), item.idleBgOpacity(),
                                item.selectedIconSize(), item.idleBgColor(),
                                item.badgeColor(), item.badgeSize(),
                                item.activeBorderColor(), item.activeBorderWidth(),
                                item.idleBorderColor(), item.idleBorderWidth(), item.idleBorderOpacity()))
                        .toList(),
                body.backgroundColor(), body.color(), body.selectedColor(), body.height(),
                body.borderStyle(), body.borderWidth(), body.borderColor(), body.borderLineStyle(),
                body.glass(), skinPolicy);
        // 更新返回的新版本号已含在 current() 的响应里，这里不需要单独持有。
        navConfig.update(config, body.expectedVersion(), body.reason(),
                admin.actorId().value());
        var resolved = navConfig.current();
        return AdminNavConfigView.from(resolved, body.reason(), admin.actorId().value());
    }

    /** 契约 {@code AdminNavConfig}（GET/PUT 返回值；version 乐观锁依据）。 */
    public record AdminNavConfigView(List<NavItemView> items, String backgroundColor,
                                     String color, String selectedColor, int height,
                                     String borderStyle, int borderWidth, String borderColor,
                                     String borderLineStyle,
                                     NavConfigService.NavGlassStyle glass,
                                     NavConfigService.NavSkinPolicy skinPolicy,
                                     long version, String reason, String updatedBy, Instant updatedAt) {

        static AdminNavConfigView from(NavConfigService.Resolved resolved, String reason, String updatedBy) {
            return new AdminNavConfigView(
                    resolved.config().items().stream().map(NavItemView::from).toList(),
                    resolved.config().backgroundColor(),
                    resolved.config().color(),
                    resolved.config().selectedColor(),
                    resolved.config().height(),
                    resolved.config().borderStyle(),
                    resolved.config().borderWidth(),
                    resolved.config().borderColor(),
                    resolved.config().borderLineStyle(),
                    resolved.config().glass(),
                    resolved.config().skinPolicy(),
                    resolved.version(),
                    reason,
                    updatedBy,
                    resolved.updatedAt());
        }
    }

    /** 契约 {@code NavItemConfig}。 */
    public record NavItemView(String key, String label, String icon, String selectedIcon,
                              Integer iconSize, String color, String selectedColor,
                              String path, boolean raised, String badge,
                              Boolean labelVisible, Integer labelFontSize, Integer slotWidth,
                              String activeStyle, String activeBgColor,
                              Integer activeBgOpacity, Integer activeBorderOpacity, Integer underlineWidth,
                              Integer glowOpacity, Integer glowRadius,
                              Integer idleOpacity, String idleStyle, Integer idleBgOpacity,
                           Integer selectedIconSize, String idleBgColor,
                String badgeColor, Integer badgeSize,
                String activeBorderColor, Integer activeBorderWidth,
                String idleBorderColor, Integer idleBorderWidth, Integer idleBorderOpacity) {

        static NavItemView from(NavConfigService.NavItem item) {
            return new NavItemView(item.key(), item.label(), item.icon(), item.selectedIcon(),
                    item.iconSize(), item.color(), item.selectedColor(),
                    item.path(), item.raised(),
                    AdminStateVocabulary.emitOrOmit("NavItemConfig.badge", item.badge()),
                    item.labelVisible(), item.labelFontSize(), item.slotWidth(),
                    AdminStateVocabulary.emitOrOmit("NavItemConfig.activeStyle", item.activeStyle()),
                    item.activeBgColor(), item.activeBgOpacity(), item.activeBorderOpacity(),
                    item.underlineWidth(), item.glowOpacity(), item.glowRadius(), item.idleOpacity(),
                    AdminStateVocabulary.emitOrOmit("NavItemConfig.idleStyle", item.idleStyle()), item.idleBgOpacity(),
                    item.selectedIconSize(), item.idleBgColor(),
                    item.badgeColor(), item.badgeSize(), item.activeBorderColor(), item.activeBorderWidth(),
                    item.idleBorderColor(), item.idleBorderWidth(), item.idleBorderOpacity());
        }
    }

    /** 契约 {@code AdminNavConfigUpdateRequest}（全量替换 + 乐观锁 + 理由；全局样式字段契约必填）。 */
    public record AdminNavConfigUpdateRequest(
            @NotNull Long expectedVersion,
            @NotBlank @Size(min = 2, max = 200) String reason,
            @NotNull @Size(min = 1, max = NavConfigService.MAX_ITEMS) List<ItemUpdate> items,
            @NotNull String backgroundColor, @NotNull String color, @NotNull String selectedColor,
            @NotNull Integer height, @NotNull String borderStyle,
            Integer borderWidth, String borderColor, String borderLineStyle,
            NavConfigService.NavGlassStyle glass,
            NavConfigService.NavSkinPolicy skinPolicy) {

        /** 契约 {@code NavItemConfig} 的写入形态。 */
        public record ItemUpdate(@NotNull String key, String label, @NotNull String icon,
                                 String selectedIcon, Integer iconSize, String color,
                                 String selectedColor, @NotNull String path,
                                 Boolean raised, String badge,
                                 Boolean labelVisible, Integer labelFontSize, Integer slotWidth,
                                 String activeStyle, String activeBgColor,
                                 Integer activeBgOpacity, Integer activeBorderOpacity, Integer underlineWidth,
                                 Integer glowOpacity, Integer glowRadius,
                                 Integer idleOpacity, String idleStyle, Integer idleBgOpacity,
                           Integer selectedIconSize, String idleBgColor,
                String badgeColor, Integer badgeSize,
                String activeBorderColor, Integer activeBorderWidth,
                String idleBorderColor, Integer idleBorderWidth, Integer idleBorderOpacity) {
        }
    }
}
