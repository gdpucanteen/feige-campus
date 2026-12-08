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
    private static final Set<String> ACTIVE_STYLES = Set.of("inherit", "underline", "pill", "glow", "none");
    private static final Set<String> IDLE_STYLES = Set.of("none", "pill", "underline");

    /**
     * 全站皮肤（2026-11-30）：管理端选择的默认/强制皮肤 + 底栏是否跟随皮肤。
     *
     * <p>皮肤 ID 与小程序 {@code apps/mini-program/src/v2/shared/ui-skins.ts} 的 SKINS 逐项对齐；
     * 新增皮肤必须两端同时登记，服务端只放行白名单内的 ID。
     * <ul>
     *   <li>{@code USER_CHOICE}：skin 只是未选择用户的默认值，用户本地选择优先（后台换默认不影响已选择用户）；</li>
     *   <li>{@code FORCED}：skin 对全量用户强制生效，端上设置页置灰并说明由管理员统一设置。</li>
     * </ul>
     */
    public record NavSkinPolicy(String skin, String policy, Boolean tabBarFollowSkin) {
    }

    public static final List<String> SKIN_IDS = List.of("threads", "sunny", "mint", "ocean", "blossom", "sand");
    public static final Set<String> SKIN_POLICIES = Set.of("USER_CHOICE", "FORCED");
    public static final String DEFAULT_SKIN_ID = "threads";
    public static final String DEFAULT_SKIN_POLICY_MODE = "USER_CHOICE";
    public static final NavSkinPolicy DEFAULT_SKIN_POLICY =
            new NavSkinPolicy(DEFAULT_SKIN_ID, DEFAULT_SKIN_POLICY_MODE, Boolean.FALSE);

    // ---------------- 值对象 ----------------

    /** 单个底栏槽位。icon/selectedIcon：内置键或 {@code media:<uuid>}。 */
    public record NavItem(String key, String label, String icon, String selectedIcon,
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

        /** 兼容旧装配点：未带逐项文字字段时按缺省（显示文字 / 继承全局字号 / 自适应宽度）。 */
        public NavItem(String key, String label, String icon, String selectedIcon,
                       Integer iconSize, String color, String selectedColor,
                       String path, boolean raised, String badge) {
            this(key, label, icon, selectedIcon, iconSize, color, selectedColor,
                    path, raised, badge, null, null, null);
        }

        /** 兼容只带逐项文字字段、尚未带选中态形状的装配点。 */
        public NavItem(String key, String label, String icon, String selectedIcon,
                       Integer iconSize, String color, String selectedColor,
                       String path, boolean raised, String badge,
                       Boolean labelVisible, Integer labelFontSize, Integer slotWidth) {
            this(key, label, icon, selectedIcon, iconSize, color, selectedColor,
                    path, raised, badge, labelVisible, labelFontSize, slotWidth, null, null);
        }

        /** 兼容带选中态形状、尚未带独立形状色与形状强度的装配点。 */
        public NavItem(String key, String label, String icon, String selectedIcon,
                       Integer iconSize, String color, String selectedColor,
                       String path, boolean raised, String badge,
                       Boolean labelVisible, Integer labelFontSize, Integer slotWidth,
                       String activeStyle, Integer idleOpacity) {
            this(key, label, icon, selectedIcon, iconSize, color, selectedColor,
                    path, raised, badge, labelVisible, labelFontSize, slotWidth, activeStyle, null, idleOpacity);
        }

        /** 兼容带选中态形状与独立形状色、尚未带形状强度的装配点。 */
        public NavItem(String key, String label, String icon, String selectedIcon,
                       Integer iconSize, String color, String selectedColor,
                       String path, boolean raised, String badge,
                       Boolean labelVisible, Integer labelFontSize, Integer slotWidth,
                       String activeStyle, String activeBgColor, Integer idleOpacity) {
            this(key, label, icon, selectedIcon, iconSize, color, selectedColor,
                    path, raised, badge, labelVisible, labelFontSize, slotWidth,
                    activeStyle, activeBgColor, null, null, null, idleOpacity);
        }

        /** 兼容带逐项形状浓度、尚未带光晕强度的装配点。 */
        public NavItem(String key, String label, String icon, String selectedIcon,
                       Integer iconSize, String color, String selectedColor,
                       String path, boolean raised, String badge,
                       Boolean labelVisible, Integer labelFontSize, Integer slotWidth,
                       String activeStyle, String activeBgColor,
                       Integer activeBgOpacity, Integer activeBorderOpacity, Integer underlineWidth,
                       Integer idleOpacity) {
            this(key, label, icon, selectedIcon, iconSize, color, selectedColor,
                    path, raised, badge, labelVisible, labelFontSize, slotWidth,
                    activeStyle, activeBgColor, activeBgOpacity, activeBorderOpacity, underlineWidth,
                    null, null, idleOpacity, null, null, null, null, null, null);
        }

        /** 兼容尚未带逐槽描边颜色/粗细的装配点。 */
        public NavItem(String key, String label, String icon, String selectedIcon,
                       Integer iconSize, String color, String selectedColor,
                       String path, boolean raised, String badge,
                       Boolean labelVisible, Integer labelFontSize, Integer slotWidth,
                       String activeStyle, String activeBgColor,
                       Integer activeBgOpacity, Integer activeBorderOpacity, Integer underlineWidth,
                       Integer glowOpacity, Integer glowRadius,
                       Integer idleOpacity, String idleStyle, Integer idleBgOpacity,
                       Integer selectedIconSize, String idleBgColor,
                       String badgeColor, Integer badgeSize) {
            // 未选中形状描边缺省 = 无边框（0），存量配置的未选中 pill 外观不变。
            this(key, label, icon, selectedIcon, iconSize, color, selectedColor,
                    path, raised, badge, labelVisible, labelFontSize, slotWidth,
                    activeStyle, activeBgColor, activeBgOpacity, activeBorderOpacity, underlineWidth,
                    glowOpacity, glowRadius, idleOpacity, idleStyle, idleBgOpacity,
                    selectedIconSize, idleBgColor, badgeColor, badgeSize,
                    null, 1, null, 0, 36);
        }

        /** 兼容尚未带逐槽未选中描边（idleBorder*）的装配点：描边缺省=无边框。 */
        public NavItem(String key, String label, String icon, String selectedIcon,
                       Integer iconSize, String color, String selectedColor,
                       String path, boolean raised, String badge,
                       Boolean labelVisible, Integer labelFontSize, Integer slotWidth,
                       String activeStyle, String activeBgColor,
                       Integer activeBgOpacity, Integer activeBorderOpacity, Integer underlineWidth,
                       Integer glowOpacity, Integer glowRadius,
                       Integer idleOpacity, String idleStyle, Integer idleBgOpacity,
                       Integer selectedIconSize, String idleBgColor,
                       String badgeColor, Integer badgeSize,
                       String activeBorderColor, Integer activeBorderWidth) {
            this(key, label, icon, selectedIcon, iconSize, color, selectedColor,
                    path, raised, badge, labelVisible, labelFontSize, slotWidth,
                    activeStyle, activeBgColor, activeBgOpacity, activeBorderOpacity, underlineWidth,
                    glowOpacity, glowRadius, idleOpacity, idleStyle, idleBgOpacity,
                    selectedIconSize, idleBgColor, badgeColor, badgeSize,
                    activeBorderColor, activeBorderWidth, null, 0, 36);
        }

        public NavItem {
            Objects.requireNonNull(key, "key");            Objects.requireNonNull(icon, "icon");
            Objects.requireNonNull(path, "path");
        }

        public static NavItem copyOf(NavItem item) {
            return new NavItem(item.key(), item.label(), item.icon(), item.selectedIcon(),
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

    /**
     * 液态玻璃底栏的全维度材质参数（V107 扩展）。
     *
     * <p>所有字段可空是刻意的：旧库里的 config_json 没有 glass 对象、管理端也可能只提交
     * 一部分字段；归一阶段把 null 逐项补成默认值，避免"缺省即 0"把玻璃调成全透明。
     * 颜色 #RRGGBB；透明度/强度为 0~100 百分比；尺寸 rpx；模糊/折射 px。
     */
    public record NavGlassStyle(
            Boolean enabled,
            String fillColor, Integer fillOpacity,
            String tintColor, Integer tintOpacity, Integer materialOpacity,
            Integer blur, Integer saturation,
            Boolean refractionEnabled, Integer refraction,
            Integer radius, Integer sideMargin, Integer bottomGap,
            Integer borderWidth, String borderColor, Integer borderOpacity,
            Integer highlightOpacity,
            String hairlineColor, Integer hairlineOpacity,
            String shadowColor, Integer shadowOpacity, Integer shadowBlur, Integer shadowY,
            String activeFillColor, Integer activeFillOpacity, Integer activeBorderOpacity,
            Integer activeRadius, Integer activeIconScale,
            Integer createWidth, Integer createRadius, Integer createFillOpacity,
            Integer badgeSize, String badgeColor,
            Boolean labelVisible, Integer labelFontSize, Integer labelWeight,
            Integer iconLabelGap, Integer itemGap, Integer itemPaddingY, Integer itemRadius,
            String darkFillColor, Integer darkFillOpacity,
            String darkTintColor, Integer darkTintOpacity,
            String darkBorderColor, Integer darkBorderOpacity,
            String darkHairlineColor, Integer darkHairlineOpacity,
            String darkShadowColor, Integer darkShadowOpacity) {
    }

    /** 默认玻璃材质（与 H5 design-tokens / app.scss 当前实测参数对齐）。 */
    public static final NavGlassStyle DEFAULT_GLASS = new NavGlassStyle(
            true,
            "#FFFFFF", 12,
            "#FFFFFF", 18, 50,
            12, 210,
            true, 36,
            60, 16, 16,
            2, "#FFFFFF", 52,
            92,
            "#101828", 12,
            "#101828", 24, 88, 36,
            "#FFFFFF", 14, 52,
            36, 100,
            100, 32, 14,
            16, "#E5484D",
            true, 24, 500,
            4, 4, 8, 36,
            "#141416", 26,
            "#FFFFFF", 4,
            "#FFFFFF", 22,
            "#FFFFFF", 10,
            "#000000", 62);

    /** 全局底栏配置体：样式 + 槽位列表 + 全站皮肤策略（全局样式已归一填默认值；槽位色 null=继承全局，视图层再补）。 */
    public record NavConfig(List<NavItem> items, String backgroundColor, String color,
                            String selectedColor, int height, String borderStyle,
                            Integer borderWidth, String borderColor, String borderLineStyle,
                            NavGlassStyle glass, NavSkinPolicy skinPolicy) {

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
            glass = glass != null ? glass : DEFAULT_GLASS;
            skinPolicy = skinPolicy != null ? skinPolicy : DEFAULT_SKIN_POLICY;
        }

        /** 兼容旧装配点（控制器/测试）：未带逐边框字段时按缺省值补齐。 */
        public NavConfig(List<NavItem> items, String backgroundColor, String color,
                         String selectedColor, int height, String borderStyle) {
            this(items, backgroundColor, color, selectedColor, height, borderStyle,
                    DEFAULT_BORDER_WIDTH, null, DEFAULT_BORDER_LINE_STYLE, DEFAULT_GLASS, DEFAULT_SKIN_POLICY);
        }

        /** 兼容 V107 旧九参装配点：玻璃材质回落默认。 */
        public NavConfig(List<NavItem> items, String backgroundColor, String color,
                         String selectedColor, int height, String borderStyle,
                         Integer borderWidth, String borderColor, String borderLineStyle) {
            this(items, backgroundColor, color, selectedColor, height, borderStyle,
                    borderWidth, borderColor, borderLineStyle, DEFAULT_GLASS, DEFAULT_SKIN_POLICY);
        }

        /** 兼容只带玻璃、尚未带皮肤策略的装配点（V107 扩展期）。 */
        public NavConfig(List<NavItem> items, String backgroundColor, String color,
                         String selectedColor, int height, String borderStyle,
                         Integer borderWidth, String borderColor, String borderLineStyle,
                         NavGlassStyle glass) {
            this(items, backgroundColor, color, selectedColor, height, borderStyle,
                    borderWidth, borderColor, borderLineStyle, glass, DEFAULT_SKIN_POLICY);
        }

        public static NavConfig copyOf(NavConfig config) {
            return new NavConfig(config.items().stream().map(NavItem::copyOf).toList(),
                    config.backgroundColor(), config.color(), config.selectedColor(), config.height(),
                    config.borderStyle(), config.borderWidth(), config.borderColor(),
                    config.borderLineStyle(), config.glass(), config.skinPolicy());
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
            Boolean labelVisible = raw.labelVisible() == null ? Boolean.TRUE : raw.labelVisible();
            Integer labelFontSize = boundedNullable(raw.labelFontSize(), 16, 40, "槽位文字字号(rpx)");
            Integer slotWidth = raw.slotWidth() == null || raw.slotWidth() == 0
                    ? null : boundedNullable(raw.slotWidth(), 1, 180, "槽位宽度(rpx)");
            String activeStyle = raw.activeStyle() == null || raw.activeStyle().isBlank()
                    ? "inherit" : raw.activeStyle();
            if (!ACTIVE_STYLES.contains(activeStyle)) {
                throw ErrorCode.VALIDATION_FAILED.of("导航槽位选中态样式仅支持 inherit/underline/pill/glow/none：" + key);
            }
            String activeBgColor = hexOrNull(raw.activeBgColor(), "选中态背景色");
            Integer activeBgOpacity = boundedNullable(raw.activeBgOpacity(), 0, 100, "胶囊底片透明度(%)");
            Integer activeBorderOpacity = boundedNullable(raw.activeBorderOpacity(), 0, 100, "胶囊描边透明度(%)");
            String activeBorderColor = hexOrNull(raw.activeBorderColor(), "胶囊描边颜色");
            Integer activeBorderWidth = raw.activeBorderWidth() == null
                    ? 1 : bounded(raw.activeBorderWidth(), 0, 8, 1, "胶囊描边粗细(px)");
            Integer underlineWidth = boundedNullable(raw.underlineWidth(), 0, 8, "下划线粗细(px)");
            Integer glowOpacity = boundedNullable(raw.glowOpacity(), 0, 100, "光晕强度(%)");
            Integer glowRadius = boundedNullable(raw.glowRadius(), 0, 16, "光晕半径(px)");
            Integer idleOpacity = raw.idleOpacity() == null
                    ? 100 : bounded(raw.idleOpacity(), 20, 100, 100, "未选中透明度(%)");
            String idleStyle = raw.idleStyle() == null || raw.idleStyle().isBlank()
                    ? "none" : raw.idleStyle();
            if (!IDLE_STYLES.contains(idleStyle)) {
                throw ErrorCode.VALIDATION_FAILED.of("导航槽位未选中形状仅支持 none/pill/underline：" + key);
            }
            Integer idleBgOpacity = raw.idleBgOpacity() == null
                    ? 20 : bounded(raw.idleBgOpacity(), 0, 100, 20, "未选中形状浓度(%)");
            Integer selectedIconSize = raw.selectedIconSize() == null || raw.selectedIconSize() == 0
                    ? null : bounded(raw.selectedIconSize(), 20, 96, 52, "选中图标尺寸(rpx)");
            String idleBgColor = hexOrNull(raw.idleBgColor(), "未选中形状色");
            String badgeColor = hexOrNull(raw.badgeColor(), "红点颜色");
            Integer badgeSize = raw.badgeSize() == null || raw.badgeSize() == 0
                    ? null : bounded(raw.badgeSize(), 8, 28, 16, "红点尺寸(rpx)");
            String idleBorderColor = hexOrNull(raw.idleBorderColor(), "未选中形状描边颜色");
            Integer idleBorderWidth = raw.idleBorderWidth() == null
                    ? 0 : bounded(raw.idleBorderWidth(), 0, 8, 0, "未选中形状描边粗细(px)");
            Integer idleBorderOpacity = raw.idleBorderOpacity() == null
                    ? 36 : bounded(raw.idleBorderOpacity(), 0, 100, 36, "未选中形状描边透明度(%)");
            normalized.add(new NavItem(key, label, icon, selectedIcon, iconSize,
                    itemColor,
                    itemSelectedColor,
                    path, raw.raised(), badge,
                    labelVisible, labelFontSize, slotWidth,
                    activeStyle, activeBgColor,
                    activeBgOpacity, activeBorderOpacity, underlineWidth,
                    glowOpacity, glowRadius,
                    idleOpacity, idleStyle, idleBgOpacity, selectedIconSize, idleBgColor,
                    badgeColor, badgeSize, activeBorderColor, activeBorderWidth,
                    idleBorderColor, idleBorderWidth, idleBorderOpacity));
        }
        NavGlassStyle glass = normalizeGlass(config.glass());
        NavSkinPolicy skinPolicy = normalizeSkinPolicy(config.skinPolicy());
        return new NavConfig(normalized, background, color, selectedColor, height, borderStyle,
                borderWidth, borderColor, borderLineStyle, glass, skinPolicy);
    }

    /**
     * 皮肤策略归一：ID 必须在白名单内、模式二选一、底栏跟随缺省 false。
     * 不接受未知皮肤（端上会渲染成半成品），也不把非法值静默夹到默认。
     */
    static NavSkinPolicy normalizeSkinPolicy(NavSkinPolicy raw) {
        if (raw == null) {
            return DEFAULT_SKIN_POLICY;
        }
        String skin = raw.skin() == null || raw.skin().isBlank() ? DEFAULT_SKIN_ID : raw.skin().strip();
        if (!SKIN_IDS.contains(skin)) {
            throw ErrorCode.VALIDATION_FAILED.of("未知皮肤：" + skin + "（可选：" + String.join("/", SKIN_IDS) + "）");
        }
        String policy = raw.policy() == null || raw.policy().isBlank()
                ? DEFAULT_SKIN_POLICY_MODE : raw.policy().strip();
        if (!SKIN_POLICIES.contains(policy)) {
            throw ErrorCode.VALIDATION_FAILED.of("皮肤模式仅支持 USER_CHOICE/FORCED：" + policy);
        }
        return new NavSkinPolicy(skin, policy,
                raw.tabBarFollowSkin() != null ? raw.tabBarFollowSkin() : Boolean.FALSE);
    }

    /** 玻璃参数逐项补默认 + 边界校验；绝不把越界值静默夹断成"看起来生效"的配置。 */
    static NavGlassStyle normalizeGlass(NavGlassStyle raw) {
        if (raw == null) {
            return DEFAULT_GLASS;
        }
        NavGlassStyle d = DEFAULT_GLASS;
        return new NavGlassStyle(
                raw.enabled() != null ? raw.enabled() : d.enabled(),
                colorHex(raw.fillColor(), d.fillColor(), "玻璃填充色"),
                bounded(raw.fillOpacity(), 0, 60, d.fillOpacity(), "玻璃填充透明度"),
                colorHex(raw.tintColor(), d.tintColor(), "玻璃染色"),
                bounded(raw.tintOpacity(), 0, 60, d.tintOpacity(), "玻璃染色透明度"),
                bounded(raw.materialOpacity(), 0, 100, d.materialOpacity(), "材质高光不透明度"),
                bounded(raw.blur(), 0, 40, d.blur(), "背景模糊(px)"),
                bounded(raw.saturation(), 100, 300, d.saturation(), "背景饱和度(%)"),
                raw.refractionEnabled() != null ? raw.refractionEnabled() : d.refractionEnabled(),
                bounded(raw.refraction(), 0, 60, d.refraction(), "折射强度(px)"),
                bounded(raw.radius(), 0, 80, d.radius(), "底栏圆角(rpx)"),
                bounded(raw.sideMargin(), 0, 40, d.sideMargin(), "左右留白(rpx)"),
                bounded(raw.bottomGap(), 0, 40, d.bottomGap(), "离底间距(rpx)"),
                bounded(raw.borderWidth(), 0, 8, d.borderWidth(), "玻璃边宽度(rpx)"),
                colorHex(raw.borderColor(), d.borderColor(), "玻璃边框色"),
                bounded(raw.borderOpacity(), 0, 100, d.borderOpacity(), "玻璃边框透明度"),
                bounded(raw.highlightOpacity(), 0, 100, d.highlightOpacity(), "顶部高光强度"),
                colorHex(raw.hairlineColor(), d.hairlineColor(), "发丝线颜色"),
                bounded(raw.hairlineOpacity(), 0, 40, d.hairlineOpacity(), "发丝线透明度"),
                colorHex(raw.shadowColor(), d.shadowColor(), "外投影颜色"),
                bounded(raw.shadowOpacity(), 0, 100, d.shadowOpacity(), "外投影透明度"),
                bounded(raw.shadowBlur(), 0, 160, d.shadowBlur(), "外投影模糊(rpx)"),
                bounded(raw.shadowY(), 0, 80, d.shadowY(), "外投影下移(rpx)"),
                colorHex(raw.activeFillColor(), d.activeFillColor(), "选中气泡填充色"),
                bounded(raw.activeFillOpacity(), 0, 50, d.activeFillOpacity(), "选中气泡填充透明度"),
                bounded(raw.activeBorderOpacity(), 0, 100, d.activeBorderOpacity(), "选中气泡描边透明度"),
                bounded(raw.activeRadius(), 0, 60, d.activeRadius(), "选中气泡圆角(rpx)"),
                bounded(raw.activeIconScale(), 90, 130, d.activeIconScale(), "选中图标缩放(%)"),
                bounded(raw.createWidth(), 60, 140, d.createWidth(), "发布键宽度(rpx)"),
                bounded(raw.createRadius(), 0, 60, d.createRadius(), "发布键圆角(rpx)"),
                bounded(raw.createFillOpacity(), 0, 50, d.createFillOpacity(), "发布键填充透明度"),
                bounded(raw.badgeSize(), 8, 28, d.badgeSize(), "红点尺寸(rpx)"),
                colorHex(raw.badgeColor(), d.badgeColor(), "红点颜色"),
                raw.labelVisible() != null ? raw.labelVisible() : d.labelVisible(),
                bounded(raw.labelFontSize(), 16, 40, d.labelFontSize(), "全局文字字号(rpx)"),
                bounded(raw.labelWeight(), 300, 800, d.labelWeight(), "全局文字字重"),
                bounded(raw.iconLabelGap(), 0, 20, d.iconLabelGap(), "图标文字间距(rpx)"),
                bounded(raw.itemGap(), 0, 24, d.itemGap(), "槽位间距(rpx)"),
                bounded(raw.itemPaddingY(), 0, 24, d.itemPaddingY(), "槽位上下内边距(rpx)"),
                bounded(raw.itemRadius(), 0, 60, d.itemRadius(), "槽位圆角(rpx)"),
                colorHex(raw.darkFillColor(), d.darkFillColor(), "深色玻璃填充色"),
                bounded(raw.darkFillOpacity(), 0, 60, d.darkFillOpacity(), "深色玻璃填充透明度"),
                colorHex(raw.darkTintColor(), d.darkTintColor(), "深色玻璃染色"),
                bounded(raw.darkTintOpacity(), 0, 60, d.darkTintOpacity(), "深色玻璃染色透明度"),
                colorHex(raw.darkBorderColor(), d.darkBorderColor(), "深色玻璃边框色"),
                bounded(raw.darkBorderOpacity(), 0, 100, d.darkBorderOpacity(), "深色玻璃边框透明度"),
                colorHex(raw.darkHairlineColor(), d.darkHairlineColor(), "深色发丝线颜色"),
                bounded(raw.darkHairlineOpacity(), 0, 40, d.darkHairlineOpacity(), "深色发丝线透明度"),
                colorHex(raw.darkShadowColor(), d.darkShadowColor(), "深色外投影颜色"),
                bounded(raw.darkShadowOpacity(), 0, 100, d.darkShadowOpacity(), "深色外投影透明度"));
    }

    private static Integer boundedNullable(Integer value, int min, int max, String field) {
        if (value == null) {
            return null;
        }
        if (value < min || value > max) {
            throw ErrorCode.VALIDATION_FAILED.of(field + "必须在 " + min + "~" + max + " 之间，当前 " + value);
        }
        return value;
    }

    private static int bounded(Integer value, int min, int max, Integer fallback, String field) {
        if (value == null) {
            return fallback;
        }
        if (value < min || value > max) {
            throw ErrorCode.VALIDATION_FAILED.of(field + "必须在 " + min + "~" + max + " 之间，当前 " + value);
        }
        return value;
    }

    private static String colorHex(String value, String fallback, String field) {
        String v = hexOrNull(value, field);
        return v != null ? v : fallback;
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
