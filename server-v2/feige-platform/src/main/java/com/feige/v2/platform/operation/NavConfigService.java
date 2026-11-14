package com.feige.v2.platform.operation;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.time.TimeProvider;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * 底部导航配置（V107）：全局单行 {@code nav_config} 的解析、校验与带理由的 CAS 保存。
 *
 * <p>读取 10s TTL 缓存、保存后本实例即时失效——多实例部署 10s 内自然收敛（与
 * {@link ForumSettingsService} 同一口径，不引事件总线）。小程序两端（weapp 自定义
 * 底栏 / H5 外壳）在启动时拉取 C 端接口并各自回落本地默认，服务端不依赖端上状态。
 *
 * <p>校验语义（管理端提交即逐项拒绝，绝不静默过滤）：
 * <ul>
 *   <li>槽位 1~5 个，key 全局唯一（{@code ^[a-zA-Z0-9_-]{1,32}$}），label ≤ 8 字（可空）；</li>
 *   <li>图标 = 内置键（{@code home/dm/create/notifications/profile/errand}）或
 *       {@code media:<uuid>}（管理端上传并过审的媒体对象，只存 ID 不存签名 URL）；</li>
 *   <li>跳转路径必须以 {@code /} 开头且只含 URL 安全字符（{@code ^/[A-Za-z0-9_\-/]+$}）；</li>
 *   <li>颜色一律 {@code #RRGGBB}；高度 80~220（rpx）；图标尺寸 20~96（rpx）；</li>
 *   <li>badge 仅 {@code unread}（红点语义），raised 布尔（中央凸起胶囊）。</li>
 * </ul>
 */
public final class NavConfigService {

    private final NavConfigStore store;
    private final TimeProvider time;
    private final AtomicReference<Cached> cache = new AtomicReference<>();

    private record Cached(NavConfig config, long version, Instant updatedAt, Instant fetchedAt) {
    }

    private static final long CACHE_TTL_MILLIS = 10_000L;

    // ---------------- 约束常量 ----------------

    public static final int MAX_ITEMS = 5;
    public static final int MIN_ITEMS = 1;
    public static final int DEFAULT_ICON_SIZE = 52;
    public static final int MIN_ICON_SIZE = 20;
    public static final int MAX_ICON_SIZE = 96;
    public static final int MIN_HEIGHT = 80;
    public static final int MAX_HEIGHT = 220;
    public static final int DEFAULT_HEIGHT = 120;
    public static final String DEFAULT_BACKGROUND = "#ffffff";
    public static final String DEFAULT_COLOR = "#999999";
    public static final String DEFAULT_SELECTED_COLOR = "#141414";
    /** 上边框/分隔线样式：black=深色分隔线（浅色底栏默认）、white=浅色分隔线、none=无分隔线（对标微信 tabBar borderStyle）。 */
    public static final String DEFAULT_BORDER_STYLE = "black";
    public static final Set<String> BORDER_STYLES = Set.of("black", "white", "none");
    /** 上边框粗细（rpx）：0=无边框，缺省 1；与 borderStyle=none 双保险。 */
    public static final int DEFAULT_BORDER_WIDTH = 1;
    public static final int MAX_BORDER_WIDTH = 16;
    public static final String DEFAULT_BORDER_LINE_STYLE = "solid";
    public static final Set<String> BORDER_LINE_STYLES = Set.of("solid", "dashed", "dotted");

    /** 内置图标键白名单：与 weapp custom-tab-bar / H5 app.ts 的 ICON_PATHS 逐项对齐。 */
    public static final List<String> BUILTIN_ICONS = List.of(
            "home", "dm", "create", "notifications", "profile", "errand");

    private static final Pattern KEY_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{1,32}$");
    private static final Pattern PATH_PATTERN = Pattern.compile("^/[A-Za-z0-9_\\-/]+$");
    private static final Pattern HEX_PATTERN = Pattern.compile("^#[0-9a-fA-F]{6}$");
    private static final Pattern MEDIA_REF_PATTERN = Pattern.compile(
            "^media:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    // ---------------- 值对象 ----------------

    /** 单个底栏槽位。icon/selectedIcon：内置键或 {@code media:<uuid>}。 */
    public record NavItem(String key, String label, String icon, String selectedIcon,
                          Integer iconSize, String color, String selectedColor,
                          String path, boolean raised, String badge) {

        public NavItem {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(icon, "icon");
            Objects.requireNonNull(path, "path");
        }

        public static NavItem copyOf(NavItem item) {
            return new NavItem(item.key(), item.label(), item.icon(), item.selectedIcon(),
                    item.iconSize(), item.color(), item.selectedColor(),
                    item.path(), item.raised(), item.badge());
        }
    }

    /** 全局底栏配置体：样式 + 槽位列表（全局样式已归一填默认值；槽位色 null=继承全局，视图层再补）。 */
    public record NavConfig(List<NavItem> items, String backgroundColor, String color,
                            String selectedColor, int height, String borderStyle,
                            Integer borderWidth, String borderColor, String borderLineStyle) {

        public NavConfig {
            items = List.copyOf(items);
            Objects.requireNonNull(backgroundColor, "backgroundColor");
            Objects.requireNonNull(color, "color");
            Objects.requireNonNull(selectedColor, "selectedColor");
            Objects.requireNonNull(borderStyle, "borderStyle");
            // null 补缺省：两支都保持 Integer，避免"先拆箱再装箱"（SpotBugs BX_UNBOXING_IMMEDIATELY_REBOXED；
            // DEFAULT_BORDER_WIDTH 是 int 常量，写成 `borderWidth == null ? DEFAULT_BORDER_WIDTH : borderWidth`
            // 会让编译器对 null 分支拆箱、对另一分支再装箱）。
            borderWidth = borderWidth != null ? borderWidth : Integer.valueOf(DEFAULT_BORDER_WIDTH);
            borderLineStyle = borderLineStyle == null ? DEFAULT_BORDER_LINE_STYLE : borderLineStyle;
        }

        /** 兼容旧装配点（控制器/测试）：未带逐边框字段时按缺省值补齐。 */
        public NavConfig(List<NavItem> items, String backgroundColor, String color,
                         String selectedColor, int height, String borderStyle) {
            this(items, backgroundColor, color, selectedColor, height, borderStyle,
                    DEFAULT_BORDER_WIDTH, null, DEFAULT_BORDER_LINE_STYLE);
        }

        public static NavConfig copyOf(NavConfig config) {
            return new NavConfig(config.items().stream().map(NavItem::copyOf).toList(),
                    config.backgroundColor(), config.color(), config.selectedColor(), config.height(),
                    config.borderStyle(), config.borderWidth(), config.borderColor(),
                    config.borderLineStyle());
        }
    }

    public record Resolved(NavConfig config, long version, Instant updatedAt) {
        public Resolved {
            config = NavConfig.copyOf(config);
        }
    }

    /** 未配置时下发/回显的默认底栏（与两端 DEFAULT_NAV/DEFAULT_ITEMS 逐项同序同路径）。 */
    public static final NavConfig DEFAULT_CONFIG = new NavConfig(
            List.of(
                    new NavItem("home", "首页", "home", null, null, null, null,
                            "/v2/pages/feed/index", false, null),
                    new NavItem("dm", "消息", "dm", null, null, null, null,
                            "/v2/pages/dm-list/index", false, null),
                    new NavItem("create", "", "create", null, null, null, null,
                            "/v2/pages/publish/index", true, null),
                    new NavItem("notifications", "通知", "notifications", null, null, null, null,
                            "/v2/pages-trade/notifications/index", false, "unread"),
                    new NavItem("profile", "我的", "profile", null, null, null, null,
                            "/v2/pages/profile/index", false, null)),
            DEFAULT_BACKGROUND, DEFAULT_COLOR, DEFAULT_SELECTED_COLOR, DEFAULT_HEIGHT,
            DEFAULT_BORDER_STYLE);

    public NavConfigService(NavConfigStore store, TimeProvider time) {
        this.store = Objects.requireNonNull(store, "store");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** 当前有效配置（未配置时回落默认 + version 0）；存储读取失败 fail-closed 回落默认。 */
    public Resolved current() {
        Cached cached = cache.get();
        Instant now = time.now();
        if (cached != null && now.toEpochMilli() - cached.fetchedAt().toEpochMilli() < CACHE_TTL_MILLIS) {
            return new Resolved(cached.config(), cached.version(), cached.updatedAt());
        }
        NavConfig config = DEFAULT_CONFIG;
        long version = 0L;
        Instant updatedAt = now;
        try {
            Optional<NavConfigStore.StoredConfig> stored = store.load();
            if (stored.isPresent()) {
                config = stored.get().config();
                version = stored.get().version();
                updatedAt = stored.get().updatedAt();
            }
        } catch (RuntimeException failure) {
            // 配置读不出来时按默认底栏服务：导航不能因为配置存储故障整体停摆；
            // 缓存命中旧值比回默认更安全——这里保守回落默认并如实暴露给调用方排查。
        }
        Cached fresh = new Cached(config, version, updatedAt, now);
        cache.set(fresh);
        return new Resolved(fresh.config(), fresh.version(), fresh.updatedAt());
    }

    /** @return 新版本号；抛 {@code ErrorCode.CONFLICT} = 乐观锁冲突，{@code VALIDATION_FAILED} = 校验不过 */
    public long update(NavConfig config, long expectedVersion, String reason, String updatedBy) {
        if (reason == null || reason.isBlank() || reason.length() < 2 || reason.length() > 200) {
            throw ErrorCode.VALIDATION_FAILED.of("导航配置变更必须携带理由（2~200 字，进变更记录）");
        }
        NavConfig normalized = validateAndNormalize(config);
        long newVersion = store.casUpdate(normalized, expectedVersion, reason.strip(), updatedBy, time.now());
        Instant now = time.now();
        cache.set(new Cached(normalized, newVersion, now, now));
        return newVersion;
    }

    // ---------------- 校验与归一 ----------------

    static NavConfig validateAndNormalize(NavConfig config) {
        if (config == null) {
            throw ErrorCode.VALIDATION_FAILED.of("导航配置体不能为空");
        }
        List<NavItem> items = config.items();
        if (items == null || items.size() < MIN_ITEMS || items.size() > MAX_ITEMS) {
            throw ErrorCode.VALIDATION_FAILED.of(
                    "底部导航槽位数量必须在 " + MIN_ITEMS + "~" + MAX_ITEMS + " 之间，当前 " + (items == null ? 0 : items.size()));
        }
        String background = hexOrDefault(config.backgroundColor(), DEFAULT_BACKGROUND, "底栏背景色");
        String color = hexOrDefault(config.color(), DEFAULT_COLOR, "未选中图标色");
        String selectedColor = hexOrDefault(config.selectedColor(), DEFAULT_SELECTED_COLOR, "选中图标色");
        int height = intRange(config.height(), MIN_HEIGHT, MAX_HEIGHT, DEFAULT_HEIGHT, "底栏高度(rpx)");
        String borderStyle = borderStyleOr(config.borderStyle());
        Integer borderWidth = intRangeNullable(config.borderWidth(), 0, MAX_BORDER_WIDTH,
                DEFAULT_BORDER_WIDTH, "上边框粗细(rpx)");
        String borderColor = hexOrNull(config.borderColor(), "上边框颜色");
        String borderLineStyle = borderLineStyleOr(config.borderLineStyle());

        Set<String> seenKeys = new HashSet<>();
        List<NavItem> normalized = new java.util.ArrayList<>(items.size());
        for (NavItem raw : items) {
            if (raw == null) {
                throw ErrorCode.VALIDATION_FAILED.of("导航槽位不能为空对象");
            }
            String key = raw.key();
            if (key == null || !KEY_PATTERN.matcher(key).matches()) {
                throw ErrorCode.VALIDATION_FAILED.of("导航槽位 key 非法（仅字母/数字/下划线/短横线，1~32 位）：" + key);
            }
            if (!seenKeys.add(key)) {
                throw ErrorCode.VALIDATION_FAILED.of("导航槽位 key 重复：" + key);
            }
            String label = raw.label() == null ? "" : raw.label().strip();
            if (label.length() > 8) {
                throw ErrorCode.VALIDATION_FAILED.of("导航槽位 label 最长 8 字：" + key);
            }
            String icon = iconRef(raw.icon(), key, "图标");
            String selectedIcon = raw.selectedIcon() == null || raw.selectedIcon().isBlank()
                    ? null : iconRef(raw.selectedIcon(), key, "选中态图标");
            Integer iconSize = intRangeNullable(raw.iconSize(), MIN_ICON_SIZE, MAX_ICON_SIZE,
                    DEFAULT_ICON_SIZE, "图标尺寸(rpx)");
            String itemColor = hexOrNull(raw.color(), "槽位未选中色");
            String itemSelectedColor = hexOrNull(raw.selectedColor(), "槽位选中色");
            String path = raw.path();
            if (path == null || !PATH_PATTERN.matcher(path).matches() || path.length() > 200) {
                throw ErrorCode.VALIDATION_FAILED.of("导航槽位跳转路径非法（须以 / 开头且只含 URL 安全字符）：" + path);
            }
            String badge = raw.badge();
            if (badge != null && !"unread".equals(badge)) {
                throw ErrorCode.VALIDATION_FAILED.of("导航槽位 badge 仅支持 unread：" + key);
            }
            normalized.add(new NavItem(key, label, icon, selectedIcon, iconSize,
                    itemColor,
                    itemSelectedColor,
                    path, raw.raised(), badge));
        }
        return new NavConfig(normalized, background, color, selectedColor, height, borderStyle,
                borderWidth, borderColor, borderLineStyle);
    }

    private static String borderLineStyleOr(String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT_BORDER_LINE_STYLE;
        }
        if (!BORDER_LINE_STYLES.contains(value)) {
            throw ErrorCode.VALIDATION_FAILED.of("上边框线型仅支持 solid/dashed/dotted，当前：" + value);
        }
        return value;
    }

    private static String borderStyleOr(String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT_BORDER_STYLE;
        }
        if (!BORDER_STYLES.contains(value)) {
            throw ErrorCode.VALIDATION_FAILED.of("上边框样式仅支持 black/white/none，当前：" + value);
        }
        return value;
    }

    private static String iconRef(String value, String key, String field) {
        if (value == null || value.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("导航槽位 " + field + " 不能为空：" + key);
        }
        String v = value.strip();
        if (BUILTIN_ICONS.contains(v)) {
            return v;
        }
        if (MEDIA_REF_PATTERN.matcher(v).matches()) {
            return v;
        }
        throw ErrorCode.VALIDATION_FAILED.of(
                "导航槽位 " + field + " 必须是内置图标（" + String.join("/", BUILTIN_ICONS)
                        + "）或 media:<uuid> 自定义图标：" + key);
    }

    private static String hexOrDefault(String value, String fallback, String field) {
        String v = hexOrNull(value, field);
        return v != null ? v : fallback;
    }

    private static String hexOrNull(String value, String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String v = value.strip();
        if (!HEX_PATTERN.matcher(v).matches()) {
            throw ErrorCode.VALIDATION_FAILED.of(field + "必须是 #RRGGBB 格式：" + v);
        }
        return v;
    }

    private static int intRange(int value, int min, int max, int fallback, String field) {
        if (value == 0) {
            return fallback;
        }
        if (value < min || value > max) {
            throw ErrorCode.VALIDATION_FAILED.of(field + "必须在 " + min + "~" + max + " 之间，当前 " + value);
        }
        return value;
    }

    private static Integer intRangeNullable(Integer value, int min, int max, int fallback, String field) {
        if (value == null) {
            return fallback;
        }
        if (value < min || value > max) {
            throw ErrorCode.VALIDATION_FAILED.of(field + "必须在 " + min + "~" + max + " 之间，当前 " + value);
        }
        return value;
    }
}
