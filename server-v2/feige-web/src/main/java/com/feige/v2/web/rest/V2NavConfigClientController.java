package com.feige.v2.web.rest;

import com.feige.v2.platform.operation.NavConfigService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * 底部导航配置的 client 端（V107）：下发小程序两端（weapp 自定义底栏 / H5 外壳）
 * 的全局样式与槽位列表。未配置时回落服务端默认底栏（与两端本地默认逐项一致）。
 * 图标以 {@code media:<uuid>} 引用媒体对象，由端上启动时批量换短时效签名 URL。
 */
@RestController
public class V2NavConfigClientController {

    private final NavConfigService navConfig;

    public V2NavConfigClientController(NavConfigService navConfig) {
        this.navConfig = Objects.requireNonNull(navConfig, "navConfig");
    }

    @GetMapping("/api/v2/nav-config")
    public NavConfigClientView client() {
        var resolved = navConfig.current();
        return NavConfigClientView.from(resolved);
    }

    /** 契约 {@code NavConfigClient}。 */
    public record NavConfigClientView(List<NavItemView> items, String backgroundColor,
                                      String color, String selectedColor, int height,
                                      String borderStyle, int borderWidth, String borderColor,
                                      String borderLineStyle,
                                      NavConfigService.NavGlassStyle glass,
                                      NavConfigService.NavSkinPolicy skinPolicy,
                                      long version, Instant updatedAt) {

        static NavConfigClientView from(NavConfigService.Resolved resolved) {
            return new NavConfigClientView(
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
                    item.path(), item.raised(), item.badge(),
                    item.labelVisible(), item.labelFontSize(), item.slotWidth(),
                    item.activeStyle(), item.activeBgColor(),
                    item.activeBgOpacity(), item.activeBorderOpacity(), item.underlineWidth(),
                    item.glowOpacity(), item.glowRadius(),
                    item.idleOpacity(), item.idleStyle(), item.idleBgOpacity(),
                    item.selectedIconSize(), item.idleBgColor(),
                    item.badgeColor(), item.badgeSize(),
                    item.activeBorderColor(), item.activeBorderWidth(),
                    item.idleBorderColor(), item.idleBorderWidth(), item.idleBorderOpacity());
        }
    }
}
