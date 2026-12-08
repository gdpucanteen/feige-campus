package com.feige.v2.platform.lowcode;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.feige.v2.kernel.error.ErrorCode;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 发布前的 fail-closed Page Schema v3 预检。 */
public final class LowcodeSchemaPrecheck {

    public static final int MAX_SCHEMA_BYTES = 524_288;
    private static final int MAX_REGIONS = 30;
    private static final int MAX_NODES_PER_REGION = 100;
    private static final int MAX_NODES_TOTAL = 1_000;
    private static final int MAX_ACTIONS = 64;
    private static final int MAX_DATA_BINDINGS = 32;
    private static final int MAX_FIELD_MAPPINGS = 16;
    private static final int MAX_REPORTED_ISSUES = 12;
    /** 兼容解析器集合：3.1 = 容器节点（nodes 递归）；3.2 = 自由坐标定位。与 TS LOWCODE_SCHEMA_VERSIONS 同步（契约测试守卫）。 */
    private static final Set<String> SUPPORTED_VERSIONS = Set.of("3.0", "3.1", "3.2");
    /** 容器嵌套层数上限（region 直属节点为第 1 层）。与 TS LOWCODE_SCHEMA_LIMITS.MAX_NODE_DEPTH 同步。 */
    private static final int MAX_NODE_DEPTH = 4;
    /** 循环容器嵌套层数上限（顶层循环为第 1 层）；超过会让节点数指数膨胀。 */
    private static final int MAX_REPEAT_DEPTH = 2;
    private static final JsonMapper MAPPER = new JsonMapper();

    private static final Pattern PAGE_KEY = Pattern.compile("^[a-z0-9][a-z0-9-]{0,63}$");
    private static final Pattern ID = Pattern.compile("^[a-z0-9][a-z0-9-]{0,63}$");
    private static final Pattern SEMVER = Pattern.compile("^\\d+\\.\\d+\\.\\d+$");
    private static final Pattern ROUTE = Pattern.compile("^/[a-zA-Z0-9/_-]*(?:\\?[a-zA-Z0-9_-]+=[a-zA-Z0-9._~-]+(?:&[a-zA-Z0-9_-]+=[a-zA-Z0-9._~-]+)*)?$");
    private static final Pattern COLOR = Pattern.compile("^(#[0-9a-fA-F]{3}|#[0-9a-fA-F]{6}|#[0-9a-fA-F]{8}|token:[a-z0-9][a-z0-9-]{0,39})$");
    private static final Pattern FIELD = Pattern.compile("^[a-zA-Z0-9_][a-zA-Z0-9_.]{0,63}$");
    /** 循环条目字段路径：只允许 `$item.` + 受限字段路径（visibleWhen 用）。 */
    private static final Pattern ITEM_FIELD = Pattern.compile("^\\$item\\.[a-zA-Z0-9_][a-zA-Z0-9_.]{0,56}$");
    private static final Pattern THEME = Pattern.compile("^theme-[a-z0-9][a-z0-9-]{0,62}$");
    private static final Pattern SOURCE = Pattern.compile("^ds-[a-z0-9][a-z0-9-]{0,62}$");
    /**
     * 页面级外观只收 #RRGGBB。
     *
     * 不复用上面的 COLOR（那个允许 3/8 位与 token: 引用）：页面背景与导航栏配色是直接写进
     * 根容器和小程序 setNavigationBarColor 的值，没有 token 解析上下文；3/8 位会让平台 API
     * 与 H5 行为分叉。收窄到 6 位是与 openapi / page-schema-v3 一致的最小共同集。
     */
    private static final Pattern HEX_COLOR = Pattern.compile("^#[0-9a-fA-F]{6}$");
    private static final Pattern UUID_V7 = Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$");
    /** 文案语言键形态：与 packages/api-contract/src/lowcode/i18n-key-spec.ts 同源。 */
    private static final Pattern I18N_KEY = Pattern.compile("^(?=.{1,96}$)[a-zA-Z0-9_][a-zA-Z0-9_-]*(?:\\.[a-zA-Z0-9_-]+)*$");

    private static final Set<String> ROOT_FIELDS = Set.of(
            "schemaVersion", "pageKey", "releaseId", "target", "pageMeta", "themeRef", "regions",
            "actions", "dataBindings", "compatibility", "fallback", "releaseMeta");
    private static final Set<String> PAGE_META_FIELDS = Set.of("title", "titleI18nKey", "route", "templateKey", "pageBackground", "navigation", "share");
    private static final Set<String> NAVIGATION_FIELDS = Set.of("style", "title", "titleI18nKey", "backgroundColor", "textColor");
    private static final Set<String> SHARE_FIELDS = Set.of("title", "titleI18nKey", "description", "imageAssetId");
    private static final Set<String> ROUTE_FIELDS = Set.of("h5", "miniProgram");
    private static final Set<String> REGION_FIELDS = Set.of("id", "layout", "nodes");
    private static final Set<String> LAYOUT_FIELDS = Set.of("type", "gap", "columns");
    private static final Set<String> NODE_FIELDS = Set.of("id", "componentType", "componentVersion", "props", "style", "events", "visibleWhen", "nodes");
    private static final Set<String> STYLE_FIELDS = Set.of("width", "height", "left", "top",
            // 2026-11-12：与 style-spec 全量对齐。逐边间距、行高/字距/字体族、四角圆角此前只在 TS
            // 侧登记，编辑器能配、发布预检却报"未知字段"——模板自己就被挡在发布口外。
            "padding", "paddingTop", "paddingRight", "paddingBottom", "paddingLeft",
            "margin", "marginTop", "marginRight", "marginBottom", "marginLeft",
            "backgroundColor", "color", "borderColor",
            "fontSize", "fontWeight", "textAlign", "lineHeight", "letterSpacing", "fontFamily",
            "borderRadius", "borderTopLeftRadius", "borderTopRightRadius", "borderBottomLeftRadius", "borderBottomRightRadius",
            "borderWidth", "borderStyle",
            "borderTopWidth", "borderRightWidth", "borderBottomWidth", "borderLeftWidth",
            "borderTopColor", "borderRightColor", "borderBottomColor", "borderLeftColor",
            "boxShadow", "opacity", "overflow");
    /** styleValue 键的取值：数字，或 1..40 位受限串（与 style-spec 的 STYLE_STRING_RE 同形）。 */
    private static final Pattern STYLE_VALUE = Pattern.compile("^[a-zA-Z0-9 .%_-]{1,40}$");
    /**
     * boxShadow 专用：要放行 rgba(0,0,0,0.2)、#112233 与多层逗号分隔阴影，
     * 与 TS `BOX_SHADOW_RE` 逐字同形（排除 ; { } / < >，不留注入面）。
     */
    private static final Pattern BOX_SHADOW = Pattern.compile("^[a-zA-Z0-9 ,.#%()_-]{1,120}$");
    private static final Set<String> LENGTH_FIELDS = Set.of("value", "unit");
    private static final Set<String> EVENT_FIELDS = Set.of("event", "actionId");
    private static final Set<String> ACTION_FIELDS = Set.of("id", "actionType", "config");
    private static final Set<String> ACTION_CONFIG_FIELDS = Set.of("target", "pageKey", "route", "externalUrl", "params", "continueActionId", "title", "content", "text", "phoneNumber", "eventKey", "nativeActionKey", "fieldMapping", "operationKey");
    private static final Set<String> PARAM_FIELDS = Set.of("type", "value");
    private static final Set<String> PARAM_TYPES = Set.of("literal", "item", "route");
    private static final Set<String> BINDING_FIELDS = Set.of("sourceId", "targetNodeId", "fieldMapping");
    private static final Set<String> MAPPING_FIELDS = Set.of("from", "to");
    private static final Set<String> COMPATIBILITY_FIELDS = Set.of("minSupportedVersion", "supportedTargets", "maxNodes", "maxSchemaBytes");
    private static final Set<String> FALLBACK_FIELDS = Set.of("mode", "message");
    private static final Set<String> RELEASE_META_FIELDS = Set.of("createdBy", "createdAt");
    private static final Set<String> ACTION_TYPES = Set.of("navigate", "back", "login-gate", "open-modal", "copy-text", "call-phone", "share", "track-event", "native-business-action", "form-submit", "settings-save");

    /**
     * 每种动作允许的 config 键（与 TS ACTION_RULES 同口径）。
     * 不按类型收窄就会让 navigate 携带 fieldMapping 之类的错配穿过发布预检、到运行时才被拒。
     */
    private static final Map<String, Set<String>> ACTION_CONFIG_KEYS = Map.ofEntries(
            Map.entry("navigate", Set.of("target", "pageKey", "route", "externalUrl", "params")),
            Map.entry("back", Set.of()),
            Map.entry("login-gate", Set.of("continueActionId")),
            Map.entry("open-modal", Set.of("title", "content")),
            Map.entry("copy-text", Set.of("text")),
            Map.entry("call-phone", Set.of("phoneNumber")),
            Map.entry("share", Set.of("title")),
            Map.entry("track-event", Set.of("eventKey", "params")),
            Map.entry("native-business-action", Set.of("nativeActionKey", "params")),
            Map.entry("form-submit", Set.of("nativeActionKey", "fieldMapping")),
            // 2026-11-10：设置写回（开关/单选/输入 → 登记操作）。第 11 类动作超出 Map.of 的 10 对上限。
            Map.entry("settings-save", Set.of("operationKey")));

    /** 设置写回操作白名单：与 packages/api-contract/src/lowcode/settings-operations.ts 同步。 */
    private static final Set<String> SETTINGS_OPERATIONS = Set.of("profile-privacy");

    /**
     * 原生业务动作注册表（与 packages/api-contract/src/lowcode/native-actions.ts 逐条同步）。
     * key 必须已登记；params/fieldMapping 的键必须在目标原生页参数白名单内。
     */
    private static final Map<String, Set<String>> NATIVE_ACTIONS = Map.of(
            "auth:login:start", Set.of(),
            "content:post:create", Set.of(),
            "trade:secondhand:order-create", Set.of("listingId"),
            "trade:secondhand:contact-dm", Set.of("targetUserId"),
            "social:dm:new", Set.of(),
            "social:dm:open", Set.of("targetUserId"),
            "trade:errand:order-create", Set.of("sourceOrderId", "pickupPoint", "deliverToPoint", "itemType", "itemDescription", "itemValueYuanText", "tipYuanText"),
            "activity:signup:open", Set.of("activityId"));

        /** 可携带子节点的组件（与 packages/api-contract lowcode component-registry supportsChildren 逐字同步）。 */
    private static final java.util.Set<String> CHILD_BEARING_TYPES =
            java.util.Set.of("container", "repeat-container", "stack", "row", "grid", "card");

    /**
     * 交易关键组件：报名 / 购买 / 登录 / 订单状态这些原生业务入口。
     * <p>一旦被 {@code visibleWhen} 条件隐藏，页面会「发布预检通过、线上入口却消失」——
     * 用户看得见页面却报不了名、下不了单，属于 fail-open 的静默业务损失（对标闲鱼/美团：
     * 购买与登录入口的可见性是平台红线，不允许页面作者按条件裁剪）。
     * 故这些组件禁止携带 {@code visibleWhen}，必须始终可见；普通展示组件不受此限。
     */
    private static final Set<String> TRANSACTION_CRITICAL_TYPES = Set.of(
            "signup-entry", "product-purchase-entry", "login-gate", "native-order-status");

    /**
     * 交易入口 → 页面身份来源（与契约 {@code TRANSACTION_ENTRY_IDENTITY_SOURCES} 逐字同步）。
     * <p>入口「报的是哪个活动 / 哪件商品」由该来源决定；取数失败时入口若仍武装，用户点下去
     * 看似发起报名/购买，身份却根本没取到，同页主体展示位还在放模板占位——fail-open 的静默
     * 业务损失（对标美团/闲鱼：详情接口失败时 CTA 必须是不可用态，不是还能点的假按钮）。
     * <p>静态同构形态在此拦掉：身份来源的绑定目标不得条件显隐，否则页面只剩一个武装入口。
     */
    private static final Map<String, String> TRANSACTION_ENTRY_IDENTITY_SOURCES = Map.of(
            "signup-entry", "ds-activity-detail",
            "product-purchase-entry", "ds-product-summary");

    /** 页面身份来源集合（上表取值去重）。 */
    private static final Set<String> PAGE_IDENTITY_SOURCES =
            Set.copyOf(new java.util.HashSet<>(TRANSACTION_ENTRY_IDENTITY_SOURCES.values()));

private static final Set<String> COMPONENT_TYPES = Set.of(
            "container", "text", "rich-text", "image", "icon", "divider", "spacer", "badge", "button", "stack", "row", "grid", "card", "tabs", "collapse", "swiper-banner", "data-list", "data-card", "empty-state", "loading-state", "error-state", "load-more", "activity-entry", "activity-countdown", "signup-entry", "product-info", "product-gallery", "product-purchase-entry", "login-gate", "native-order-status",
            // 2026-10-31：与 packages/api-contract component-registry 对齐（此前 30 类 vs 注册表 46 类，
            // 编辑器能配、发布必被拒）。新增组件均为注册表已实现项，不是放宽到任意类型。
            // 2026-11-10：补 switch-row / radio-group（设置页开关与单选），注册表 48 类。
            "form-input", "form-button", "address-picker", "page-header", "page-footer", "quick-entry-grid",
            "operation-slot", "notice-bar", "banner-carousel", "post-card", "order-card", "user-card",
            "topic-chip", "stats-row", "price-tag", "status-pill", "switch-row", "radio-group",
            // 2026-11-10：设置页语义区块（外观/通知/协议/账号），注册表 52 类。
            "settings-appearance", "settings-notification", "settings-consent", "settings-account",
            // 2026-11-11：钱包账本行（direction + balanceAfterMinor 语义）、反馈会话列表、邀请阶梯，注册表 55 类。
            "wallet-ledger-list", "feedback-thread-list", "invite-tier-list", "help-faq-list", "errand-order-card",
            // 2026-11-11：骑手入驻卡片（资格/档案/收益只读），注册表 59 类。
            // 2026-11-28：循环容器（只吃已登记数据源的 props.items，子模板用 $item. 点号路径），注册表 60 类。
            "secondhand-order-card", "rider-onboarding-card", "repeat-container");
    private static final Set<String> FORBIDDEN_PARAM_KEYS = Set.of("tenantId", "schoolId", "school_id", "targetSchoolId");

    private record PageRoute(String h5, String miniProgram, Set<String> allowedParams) { }

    /**
     * 页面路由与参数白名单（与 packages/api-contract/src/lowcode/route-registry.ts 逐条一致）。
     * 本表是发布前最后一次硬校验，改这里或改 TS 注册表都必须在同一轮同步另一边；
     * 双向对账由 packages/api-contract/tests/route-registry-java-parity.spec.ts 钉死。
     */
    private static final Map<String, PageRoute> PAGE_ROUTES = Map.ofEntries(
            Map.entry("home", new PageRoute("/home", "/v2/pages/lowcode/index", Set.of())),
            Map.entry("activity-detail", new PageRoute("/activity", "/v2/pages/lowcode/index", Set.of("activityId", "from"))),
            Map.entry("product-detail", new PageRoute("/product", "/v2/pages/lowcode/index", Set.of("listingId", "from"))),
            Map.entry("auth", new PageRoute("/auth", "/v2/pages/auth/index", Set.of("invite"))),
            Map.entry("agreement", new PageRoute("/v2/pages/agreement/index", "/v2/pages/agreement/index", Set.of("docKey", "category"))),
            Map.entry("campus", new PageRoute("/campus", "/v2/pages-trade/campus/index", Set.of("activityId"))),
            Map.entry("secondhand-campaign", new PageRoute("/v2/pages-trade/secondhand-campaign/index", "/v2/pages-trade/secondhand-campaign/index", Set.of("campaignKey"))),
            Map.entry("publish", new PageRoute("/publish", "/v2/pages/publish/index", Set.of("threadRootId", "replyTo", "replyToHandle", "replyToExcerpt", "kind"))),
            Map.entry("chat", new PageRoute(null, "/v2/pages/chat/index", Set.of("id", "targetUserId", "listingId", "listingTitle", "orderId"))),
            Map.entry("secondhand-order", new PageRoute("/trade/secondhand", "/v2/pages-trade/secondhand-order/index", Set.of("listingId", "id", "tab"))),
            Map.entry("secondhand-list", new PageRoute("/secondhand", "/v2/pages/lowcode/index", Set.of("keyword", "category", "page"))),
            Map.entry("forum-home", new PageRoute("/forum", "/v2/pages/lowcode/index", Set.of())),
            Map.entry("errand-publish", new PageRoute("/errand", "/v2/pages/lowcode/index", Set.of())),
            Map.entry("feed", new PageRoute("/feed", "/v2/pages/feed/index", Set.of())),
            Map.entry("feed-lowcode", new PageRoute("/feed-lowcode", "/v2/pages/lowcode/index", Set.of())),
            Map.entry("publish-lowcode", new PageRoute("/publish-lowcode", "/v2/pages/lowcode/index", Set.of())),
            Map.entry("content-detail-lowcode", new PageRoute("/content-detail-lowcode", "/v2/pages/lowcode/index", Set.of("id"))),
            Map.entry("dm-list-lowcode", new PageRoute("/dm-list-lowcode", "/v2/pages/lowcode/index", Set.of())),
            Map.entry("chat-lowcode", new PageRoute("/chat-lowcode", "/v2/pages/lowcode/index", Set.of("conversationId", "targetUserId"))),
            Map.entry("search-lowcode", new PageRoute("/search-lowcode", "/v2/pages/lowcode/index", Set.of())),
            Map.entry("search-all-lowcode", new PageRoute("/search-all-lowcode", "/v2/pages/lowcode/index", Set.of())),
            Map.entry("notifications-lowcode", new PageRoute("/notifications-lowcode", "/v2/pages/lowcode/index", Set.of())),
            Map.entry("settings-lowcode", new PageRoute("/settings-lowcode", "/v2/pages/lowcode/index", Set.of())),
            Map.entry("favorites-lowcode", new PageRoute("/favorites-lowcode", "/v2/pages/lowcode/index", Set.of())),
            Map.entry("address-book-lowcode", new PageRoute("/address-book-lowcode", "/v2/pages/lowcode/index", Set.of())),
            Map.entry("topics-lowcode", new PageRoute("/topics-lowcode", "/v2/pages/lowcode/index", Set.of())),
            Map.entry("topic-feed-lowcode", new PageRoute("/topic-feed-lowcode", "/v2/pages/lowcode/index", Set.of("topicId"))),
            Map.entry("profile", new PageRoute("/profile", "/v2/pages/lowcode/index", Set.of())),
            Map.entry("activity-list", new PageRoute("/list", "/v2/pages/lowcode/index", Set.of("page"))),
            Map.entry("article", new PageRoute("/article", "/v2/pages/lowcode/index", Set.of("articleId"))),
            Map.entry("listing-publish", new PageRoute("/trade/publish", "/v2/pages-trade/listing-publish/index", Set.of("listingId", "mode"))),
            Map.entry("wallet", new PageRoute("/wallet", "/v2/pages-trade/wallet/index", Set.of())),
            Map.entry("wallet-withdraw", new PageRoute("/wallet/withdraw", "/v2/pages-trade/wallet-withdraw/index", Set.of())),
            Map.entry("wallet-withdrawals", new PageRoute("/wallet/withdrawals", "/v2/pages-trade/withdrawals/index", Set.of())),
            Map.entry("wallet-payments", new PageRoute("/wallet/payments", "/v2/pages-trade/payments/index", Set.of())),
            Map.entry("address-book", new PageRoute("/address-book", "/v2/pages-trade/address-book/index", Set.of())),
            Map.entry("favorites", new PageRoute("/favorites", "/v2/pages-trade/favorites/index", Set.of())),
            Map.entry("membership", new PageRoute("/membership", "/v2/pages-trade/membership/index", Set.of())),
            // notifyLayout=grid|bento|dock|chips 是独立页版式预览参数，页面真读（parseNotifyLayout），
            // 必须与 route-registry.ts 的 notifications.allowedParams 逐字一致。
            Map.entry("notifications", new PageRoute("/notifications", "/v2/pages-trade/notifications/index", Set.of("notifyLayout"))),
            Map.entry("search", new PageRoute("/search", "/v2/pages-trade/search/index", Set.of("scope"))),
            Map.entry("security", new PageRoute("/security", "/v2/pages-trade/security/index", Set.of())),
            Map.entry("settings", new PageRoute("/settings", "/v2/pages/settings/index", Set.of())),
            Map.entry("topics", new PageRoute("/topics", "/v2/pages/topics/index", Set.of())),
            Map.entry("topic-feed", new PageRoute("/topic", "/v2/pages/topic-feed/index", Set.of("id", "name"))),
            // 原生详情页读 ?id=、评论锚点 ?commentId=（通知直达具体楼层）、?focus=actors（赞/表态通知拉名单）
            Map.entry("content-detail", new PageRoute("/content", "/v2/pages/content-detail/index", Set.of("id", "commentId", "focus", "rootCommentId"))),
            Map.entry("user-profile", new PageRoute("/user", "/v2/pages/user-profile/index", Set.of("userId", "source"))),
            Map.entry("user-profile-lowcode", new PageRoute("/user-profile-lowcode", "/v2/pages/lowcode/index", Set.of("userId"))),
            Map.entry("errand-order", new PageRoute("/errand/orders", "/v2/pages-trade/errand-order/index", Set.of("id", "tab"))),
            Map.entry("errand-publish-native", new PageRoute("/errand-publish-native", "/v2/pages-trade/errand-publish/index", Set.of("sourceOrderId", "pickupPoint", "deliverToPoint", "itemType", "itemDescription", "itemValueYuanText", "tipYuanText"))),
            Map.entry("feedback", new PageRoute("/feedback", "/v2/pages/feedback/index", Set.of("category", "body", "sourceType", "sourceId"))),
            Map.entry("wallet-lowcode", new PageRoute("/wallet-lowcode", "/v2/pages/lowcode/index", Set.of())),
            Map.entry("invite-lowcode", new PageRoute("/invite-lowcode", "/v2/pages/lowcode/index", Set.of())),
            Map.entry("feedback-lowcode", new PageRoute("/feedback-lowcode", "/v2/pages/lowcode/index", Set.of())),
            Map.entry("help-lowcode", new PageRoute("/help-lowcode", "/v2/pages/lowcode/index", Set.of())),
            Map.entry("errand-order-lowcode", new PageRoute("/errand-order-lowcode", "/v2/pages/lowcode/index", Set.of("pageKey", "role"))),
            Map.entry("secondhand-order-lowcode", new PageRoute("/secondhand-order-lowcode", "/v2/pages/lowcode/index", Set.of("pageKey", "role", "state"))),
            Map.entry("rider-onboarding-lowcode", new PageRoute("/rider-onboarding-lowcode", "/v2/pages/lowcode/index", Set.of("pageKey"))),
            Map.entry("publish-shell", new PageRoute(null, "/v2/pages/publish/index", Set.of("threadRootId", "replyTo", "replyToHandle", "replyToExcerpt", "kind"))),
            Map.entry("chat-shell", new PageRoute(null, "/v2/pages/chat/index", Set.of("id", "targetUserId", "listingId", "listingTitle", "orderId"))),
            Map.entry("content-detail-shell", new PageRoute(null, "/v2/pages/content-detail/index", Set.of("id", "commentId", "focus", "rootCommentId"))),
            Map.entry("dm-list-shell", new PageRoute(null, "/v2/pages/dm-list/index", Set.of())),
            Map.entry("user-profile-shell", new PageRoute(null, "/v2/pages/user-profile/index", Set.of("userId", "source"))),
            Map.entry("search-shell", new PageRoute(null, "/v2/pages-trade/search/index", Set.of("scope"))),
            Map.entry("wallet-shell", new PageRoute(null, "/v2/pages-trade/wallet/index", Set.of())),
            Map.entry("invite-shell", new PageRoute(null, "/v2/pages-trade/invite/index", Set.of())),
            Map.entry("feedback-shell", new PageRoute(null, "/v2/pages/feedback/index", Set.of("category", "body", "sourceType", "sourceId"))),
            Map.entry("help-shell", new PageRoute(null, "/v2/pages/help/index", Set.of())),
            Map.entry("errand-order-shell", new PageRoute(null, "/v2/pages-trade/errand-order/index", Set.of("id", "tab"))),
            Map.entry("secondhand-order-shell", new PageRoute(null, "/v2/pages-trade/secondhand-order/index", Set.of("listingId", "id", "tab"))),
            Map.entry("rider-invites-shell", new PageRoute(null, "/v2/pages-trade/rider-invites/index", Set.of())),
            Map.entry("rider-onboarding-shell", new PageRoute(null, "/v2/pages-trade/rider-onboarding/index", Set.of())),
            // 2026-11-28 第二批：原生页顶部运营位（与 route-registry.ts 逐条一致）
            Map.entry("favorites-slot", new PageRoute(null, "/v2/pages-trade/favorites/index", Set.of())),
            Map.entry("notifications-slot", new PageRoute(null, "/v2/pages-trade/notifications/index", Set.of())),
            Map.entry("membership-slot", new PageRoute(null, "/v2/pages-trade/membership/index", Set.of())),
            Map.entry("topics-slot", new PageRoute(null, "/v2/pages/topics/index", Set.of())),
            Map.entry("topic-feed-slot", new PageRoute(null, "/v2/pages/topic-feed/index", Set.of())),
            Map.entry("listing-publish-slot", new PageRoute(null, "/v2/pages-trade/listing-publish/index", Set.of())),
            Map.entry("errand-publish-slot", new PageRoute(null, "/v2/pages-trade/errand-publish/index", Set.of())),
            // 信息流顶部运营位：feed 原生页只接管顶部壳，分页/缓存/审核仍走原生。
            Map.entry("feed-slot", new PageRoute(null, "/v2/pages/feed/index", Set.of())),
            // 2026-11-29 底部第二运营位：只覆盖内容型页面的页尾可配区，不触碰交易/资金/账户/安全页。
            Map.entry("feed-bottom-slot", new PageRoute(null, "/v2/pages/feed/index", Set.of())),
            Map.entry("topics-bottom-slot", new PageRoute(null, "/v2/pages/topics/index", Set.of())),
            Map.entry("topic-feed-bottom-slot", new PageRoute(null, "/v2/pages/topic-feed/index", Set.of())),
            Map.entry("favorites-bottom-slot", new PageRoute(null, "/v2/pages-trade/favorites/index", Set.of())),
            Map.entry("notifications-bottom-slot", new PageRoute(null, "/v2/pages-trade/notifications/index", Set.of())),
            Map.entry("membership-bottom-slot", new PageRoute(null, "/v2/pages-trade/membership/index", Set.of())),
            Map.entry("content-detail-bottom-slot", new PageRoute(null, "/v2/pages/content-detail/index", Set.of())),
            Map.entry("user-profile-bottom-slot", new PageRoute(null, "/v2/pages/user-profile/index", Set.of())),
            Map.entry("search-bottom-slot", new PageRoute(null, "/v2/pages-trade/search/index", Set.of())),
            Map.entry("chat-bottom-slot", new PageRoute(null, "/v2/pages/chat/index", Set.of())),
            Map.entry("feedback-bottom-slot", new PageRoute(null, "/v2/pages/feedback/index", Set.of())),
            Map.entry("errand-order-bottom-slot", new PageRoute(null, "/v2/pages-trade/errand-order/index", Set.of()))
    );

    private static final Map<String, Set<String>> DATA_FIELDS = Map.ofEntries(
            Map.entry("ds-activity-list", Set.of("items", "id", "tenantId", "title", "description", "state", "capacity", "ticketAmountMinor", "currency", "startsAt", "endsAt")),
            Map.entry("ds-activity-detail", Set.of("items", "id", "tenantId", "title", "description", "state", "capacity", "ticketAmountMinor", "currency", "startsAt", "endsAt")),
            Map.entry("ds-product-summary", Set.of("items", "id", "title", "description", "conditionLevel", "priceAmountMinor", "currency", "category", "mediaIds", "state", "viewCount", "wantCount", "createdAt", "anonymous")),
            Map.entry("ds-product-list", Set.of("items", "id", "title", "description", "conditionLevel", "priceAmountMinor", "currency", "category", "mediaIds", "state", "viewCount", "wantCount", "createdAt", "anonymous")),
            Map.entry("ds-content-feed", Set.of("items", "id", "kind", "state", "visibility", "boardId", "boardName", "author", "anonymous", "ownedByViewer", "title", "body", "excerpt", "mediaIds", "topics", "stats", "hotScore", "createdAt", "accessGranted")),
            Map.entry("ds-search-contents", Set.of("items", "id", "kind", "state", "visibility", "boardId", "boardName", "author", "anonymous", "ownedByViewer", "title", "body", "excerpt", "mediaIds", "topics", "stats", "hotScore", "createdAt", "accessGranted")),
            Map.entry("ds-search-users", Set.of("items", "userId", "handle", "nextCursor", "hasMore")),
            Map.entry("ds-search-goods", Set.of("items", "id", "title", "description", "conditionLevel", "priceAmountMinor", "currency", "category", "mediaIds", "state", "viewCount", "wantCount", "createdAt", "anonymous")),
            Map.entry("ds-content-detail", Set.of("items", "id", "kind", "state", "visibility", "boardId", "boardName", "author", "anonymous", "ownedByViewer", "title", "body", "excerpt", "mediaIds", "topics", "stats", "hotScore", "createdAt", "accessGranted")),
            Map.entry("ds-content-comments", Set.of("items", "id", "contentId", "parentId", "author", "body", "anonymous", "reactionCount", "replyCount", "createdAt")),
            Map.entry("ds-dm-conversations", Set.of("items", "id", "peerUserId", "peerHandle", "lastMessagePreview", "lastMessageAt", "unreadCount", "pendingRequest", "pinned", "muted", "blocked")),
            Map.entry("ds-dm-messages", Set.of("items", "id", "conversationId", "kind", "body", "senderUserId", "recalled", "sentAt", "readStatus")),
            Map.entry("ds-notifications", Set.of("items", "id", "category", "title", "read", "actors", "targetType", "targetId", "contentId", "snippet", "createdAt", "unreadCount")),
            Map.entry("ds-favorite-folders", Set.of("items", "id", "name", "isDefault", "visibility", "itemCount", "createdAt")),
            Map.entry("ds-address-book", Set.of("items", "id", "pointName", "doorDetail", "contactName", "phoneMasked", "isDefault", "lastUsedAt", "createdAt", "updatedAt")),
            Map.entry("ds-topics", Set.of("items", "id", "name", "contentCount")),
            Map.entry("ds-topic-feed", Set.of("items", "id", "kind", "state", "visibility", "boardId", "boardName", "author", "anonymous", "ownedByViewer", "title", "body", "excerpt", "mediaIds", "topics", "stats", "hotScore", "createdAt", "accessGranted")),
            Map.entry("ds-user-profile", Set.of("userId", "handle", "verification", "verified", "disabled")),
            Map.entry("ds-user-contents", Set.of("items", "id", "kind", "state", "visibility", "boardId", "boardName", "author", "anonymous", "ownedByViewer", "title", "body", "excerpt", "mediaIds", "topics", "stats", "hotScore", "createdAt", "accessGranted")),
            Map.entry("ds-user-listings", Set.of("items", "id", "title", "description", "conditionLevel", "priceAmountMinor", "currency", "category", "mediaIds", "state", "viewCount", "wantCount", "createdAt", "anonymous")),
            Map.entry("ds-wallet", Set.of("accountId", "currency", "availableAmountMinor", "frozenAmountMinor", "updatedAt")),
            Map.entry("ds-withdrawal-capability", Set.of("enabled", "disabled", "reason")),
            Map.entry("ds-wallet-ledger", Set.of("items", "entryId", "occurredAt", "businessEventId", "category", "direction", "amountMinor", "currency", "balanceAfterMinor", "relatedId", "nextCursor", "hasMore")),
            Map.entry("ds-invite-summary", Set.of("code", "invitedCount", "pointsEarned", "tiers", "tier", "threshold", "bonusPoints", "achieved", "achievedAt")),
            Map.entry("ds-feedback-list", Set.of("items", "id", "category", "content", "state", "outcome", "reply", "createdAt", "repliedAt", "nextCursor", "hasMore")),
            Map.entry("ds-errand-orders", Set.of("items", "id", "state", "serviceType", "pickupLocation", "dropoffLocation", "itemType", "itemDescription", "itemValueMinor", "rewardAmountMinor", "riderEarningAmountMinor", "riderEarningSettlementState", "currency", "expectedWindowEnd", "autoCompleteDeadlineAt", "autoCompletionBlockReason", "riskLevel", "closeKind", "disputeStatus", "createdAt", "acceptedAt", "pickedUpAt", "deliveredAt", "completedAt", "cancelledAt", "publisher", "handle", "rider", "source", "kind", "sourceOrderId", "nextCursor", "hasMore")),
            Map.entry("ds-secondhand-orders", Set.of("items", "id", "orderNo", "listingId", "listingTitle", "coverMediaId", "state", "amountMinor", "refundAmountMinor", "currency", "escrowReleased", "arbitrationState", "evidenceDeadline", "payoutHoldUntil", "paymentDeadlineAt", "shipmentDeadlineAt", "autoReleaseDeadlineAt", "arbitrationCaseId", "deliveryMode", "trackingNo", "remark", "shipNote", "pickupAddress", "createdAt", "paidAt", "shippedAt", "confirmedAt", "completedAt", "autoConfirmDeadlineAt", "feeBreakdown", "itemAmountMinor", "buyerTotalMinor", "sellerNetMinor", "buyer", "seller", "handle", "errand", "nextCursor", "hasMore")),
            Map.entry("ds-rider-profile", Set.of("userId", "state", "online", "serviceAreas", "vehicleType", "completedCount", "positiveRateBps", "updatedAt")),
            Map.entry("ds-rider-eligibility", Set.of("eligible", "denialCodes", "reasons", "requiredDocuments", "submittedDocuments", "acceptedTermsVersion", "riderTermsVersion", "deniedReason", "evaluatedAt")),
            Map.entry("ds-rider-earnings", Set.of("today", "week", "month", "lifetime", "completedCount", "incomeMinor", "currency")),
            Map.entry("ds-profile-privacy", Set.of("directMessagePolicy", "showFollowingList", "showFavoritesList", "showWalletEntry", "allowSearchIndexing", "showCampusBadge")));

    private LowcodeSchemaPrecheck() { }

    /**
     * 识别是否应按页面 Schema v3 预检。存量 v2 block 页面没有 schemaVersion，
     * 继续交给原有发布管道处理；一旦声明了 schemaVersion，就必须完整通过 v3 预检。
     */
    public static boolean declaresSchemaVersion(String schema) {
        if (schema == null || schema.isBlank()) {
            return false;
        }
        try {
            JsonNode root = MAPPER.readTree(schema);
            return root != null && root.isObject() && root.has("schemaVersion");
        } catch (tools.jackson.core.JacksonException ignored) {
            // 非法 JSON 即"非 v3 页面"，交给原发布管道；不吞其它运行时异常
            return false;
        }
    }
    public static void requireV3Safe(String schema) {
        requireV3Safe(schema, null);
    }

    /** Gets stable article keys pinned by valid v3 navigation actions. Directory links need no article. */
    public static Set<String> linkedAgreementKeys(String validatedSchema) {
        return java.util.Collections.unmodifiableSet(linkedAgreementActions(validatedSchema).keySet());
    }

    /** Lists explicit article links by document key and action ID in the stored v3 schema. */
    public static Map<String, List<String>> linkedAgreementActions(String schema) {
        JsonNode root = MAPPER.readTree(schema);
        Map<String, List<String>> actions = new java.util.LinkedHashMap<>();
        String version = text(root, "schemaVersion");
        if (version == null || !SUPPORTED_VERSIONS.contains(version)) {
            return actions;
        }
        for (JsonNode action : root.path("actions")) {
            if (!"navigate".equals(text(action, "actionType"))) continue;
            JsonNode config = action.path("config");
            String target = text(config, "target");
            if (target == null) continue;
            boolean agreementRoute = switch (target) {
                case "internal-page" -> "agreement".equals(text(config, "pageKey"));
                case "h5-route", "mini-program-route" -> "/v2/pages/agreement/index".equals(text(config, "route"));
                default -> false;
            };
            JsonNode docKey = config.path("params").path("docKey");
            String key = text(docKey, "value");
            String actionId = text(action, "id");
            if (agreementRoute && "literal".equals(text(docKey, "type")) && key != null && actionId != null) {
                actions.computeIfAbsent(key, ignored -> new java.util.ArrayList<>()).add(actionId);
            }
        }
        return actions;
    }

    /**
     * 读取 v3 schema 声明的 {@code pageKey}；非 v3 或 JSON 非法返回 null。
     *
     * <p>控制器用它作为"逻辑页 key"传给预检：同页多方案时 slug 是方案标识，pageKey 才是页面身份，
     * schema 的 pageKey 必须与逻辑页一致，但不必等于方案 slug。
     */
    public static String declaredPageKey(String schema) {
        if (schema == null || schema.isBlank()) {
            return null;
        }
        try {
            JsonNode root = MAPPER.readTree(schema);
            if (root == null || !root.isObject()) {
                return null;
            }
            String version = text(root, "schemaVersion");
            return version != null && SUPPORTED_VERSIONS.contains(version) ? text(root, "pageKey") : null;
        } catch (tools.jackson.core.JacksonException ex) {
            return null;
        }
    }

    /**
     * 带 slug 一致性校验的 v3 预检。运行时端点按模板 slug 解析页面，客户端却按
     * schema.pageKey 拉取——两者错位会发布成功但运行时永远 404
     * （2026-10-02 staging 部署实测发现），所以声明 v3 的内容必须在落库前对齐。
     *
     * @param expectedPageKey 页面 slug；传 null 跳过一致性校验（历史调用方语义不变）
     */
    public static void requireV3Safe(String schema, String expectedPageKey) {
        if (schema == null || schema.isBlank()) {
            fail("Schema 不能为空");
        }
        if (schema.getBytes(StandardCharsets.UTF_8).length > MAX_SCHEMA_BYTES) {
            fail("Schema 序列化超过 " + MAX_SCHEMA_BYTES + " 字节上限");
        }

        final JsonNode root;
        try {
            root = MAPPER.readTree(schema);
        } catch (Exception ex) {
            fail("页面 Schema 不是合法 JSON");
            return;
        }
        if (root == null || !root.isObject()) {
            fail("页面 Schema 根节点必须是 JSON 对象");
        }

        List<String> issues = new ArrayList<>();
        rejectUnknown(root, ROOT_FIELDS, "", issues);
        requireText(root, "schemaVersion", "schemaVersion", issues);
        String schemaVersionText = text(root, "schemaVersion");
        if (schemaVersionText == null || !SUPPORTED_VERSIONS.contains(schemaVersionText)) {
            issues.add("schemaVersion 只支持 " + String.join("/", SUPPORTED_VERSIONS));
        }
        String pageKey = text(root, "pageKey");
        if (pageKey == null || !PAGE_KEY.matcher(pageKey).matches() || !PAGE_ROUTES.containsKey(pageKey)) {
            issues.add("pageKey 必须是已注册页面");
        }
        if (expectedPageKey != null && pageKey != null && !pageKey.equals(expectedPageKey)) {
            issues.add("pageKey 与页面 slug 不一致");
        }
        checkTargets(root.get("target"), issues);
        checkPageMeta(root.get("pageMeta"), pageKey, issues);
        String themeRef = text(root, "themeRef");
        if (themeRef == null || !THEME.matcher(themeRef).matches()) {
            issues.add("themeRef 格式非法");
        }

        Set<String> nodeIds = new HashSet<>();
        Map<String, JsonNode> nodeById = new HashMap<>();
        int totalNodes = checkRegions(root.get("regions"), nodeIds, nodeById, issues);
        Map<String, JsonNode> actions = checkActions(root.get("actions"), issues);
        checkLoginChains(actions, issues);
        checkDataBindings(root.get("dataBindings"), nodeIds, nodeById, issues);
        checkCompatibility(root.get("compatibility"), issues);
        // 声明的 maxNodes 必须真被 enforce：端上/契约校验按 min(声明值, 硬顶) 判，
        // 若这里只看硬顶 1000，一份 maxNodes=300 却塞了 400 节点的文档能发布成功，
        // 小程序运行时再按 300 拒渲染 → 线上整页退回上次旧版本（2026-11-27 切片 S09 发现的分叉）。
        int declaredMax = declaredMaxNodes(root.get("compatibility"));
        if (declaredMax > 0 && totalNodes > declaredMax) {
            issues.add("节点总数 " + totalNodes + " 超过页面声明的 compatibility.maxNodes " + declaredMax);
        }
        checkFallback(root.get("fallback"), issues);
        checkReleaseMeta(root.get("releaseMeta"), issues);
        scanDangerous(root, issues);

        if (!issues.isEmpty()) {
            int count = Math.min(MAX_REPORTED_ISSUES, issues.size());
            String suffix = issues.size() > count ? " 等 " + issues.size() + " 项" : "";
            fail("页面 v3 发布预检未通过：" + String.join("；", issues.subList(0, count)) + suffix);
        }
    }

    private static void checkTargets(JsonNode value, List<String> issues) {
        if (value == null || !value.isArray() || value.isEmpty()) {
            issues.add("target 必须是非空数组");
            return;
        }
        for (JsonNode target : value) {
            if (!target.isTextual() || (!"h5".equals(target.asText()) && !"mini-program".equals(target.asText()))) {
                issues.add("target 只允许 h5/mini-program");
            }
        }
    }

    private static void checkPageMeta(JsonNode value, String pageKey, List<String> issues) {
        if (value == null || !value.isObject()) {
            issues.add("pageMeta 必须是对象");
            return;
        }
        rejectUnknown(value, PAGE_META_FIELDS, "pageMeta", issues);
        if (!textPresent(value, "title")) issues.add("pageMeta.title 必填");
        checkI18nKey(value.get("titleI18nKey"), "pageMeta.titleI18nKey", issues);
        if (!textPresent(value, "templateKey")) issues.add("pageMeta.templateKey 必填");
        // 页面级外观（背景/导航栏/分享）：在 route 早退之前校验，避免 route 缺失时把这三项的
        // 非法值一起吞掉——运营会只看到 route 报错，改完 route 又冒出一批新错。
        checkPageBackground(value.get("pageBackground"), issues);
        checkPageNavigation(value.get("navigation"), issues);
        checkPageShare(value.get("share"), issues);
        JsonNode route = value.get("route");
        if (route == null || !route.isObject()) {
            issues.add("pageMeta.route 必须是对象");
            return;
        }
        rejectUnknown(route, ROUTE_FIELDS, "pageMeta.route", issues);
        PageRoute registered = PAGE_ROUTES.get(pageKey);
        if (!routeTextMatches(route, "h5", registered == null ? null : registered.h5())) issues.add("pageMeta.route.h5 未注册或与 pageKey 不匹配");
        if (!routeTextMatches(route, "miniProgram", registered == null ? null : registered.miniProgram())) issues.add("pageMeta.route.miniProgram 未注册或与 pageKey 不匹配");
    }

    private static boolean routeTextMatches(JsonNode node, String name, String expected) {
        JsonNode value = node.get(name);
        if (value == null) {
            // 注册表没有该端路由（如聊天页无 H5、壳只嵌在原生页）时，schema 也不得声明，
            // 否则就是"声明了一个导航不到的路由"；两边都缺席才算一致。
            return expected == null;
        }
        return value.isTextual() && ROUTE.matcher(value.asText()).matches() && expected != null && expected.equals(value.asText());
    }

    /** 页面背景色：可缺省（缺省跟随 themeRef），填了就必须是 #RRGGBB。 */
    private static void checkPageBackground(JsonNode value, List<String> issues) {
        if (value == null) return;
        if (!value.isTextual() || !HEX_COLOR.matcher(value.asText()).matches()) {
            issues.add("pageMeta.pageBackground 必须是 #RRGGBB");
        }
    }

    /**
     * 导航栏：style 必填，配色收窄到 #RRGGBB / 黑白文字色。
     *
     * 导航栏是页面外壳，这里刻意不开放图标、跳转目标等字段——一旦允许，就等于开了一条
     * 绕过 action 白名单（navigate 目标登记）的口子。
     */
    private static void checkPageNavigation(JsonNode value, List<String> issues) {
        if (value == null) return;
        if (!value.isObject()) {
            issues.add("pageMeta.navigation 必须是对象");
            return;
        }
        rejectUnknown(value, NAVIGATION_FIELDS, "pageMeta.navigation", issues);
        JsonNode style = value.get("style");
        if (style == null || !style.isTextual() || (!"default".equals(style.asText()) && !"custom".equals(style.asText()))) {
            issues.add("pageMeta.navigation.style 必须是 default/custom");
        }
        JsonNode title = value.get("title");
        if (title != null && (!title.isTextual() || title.asText().length() > 30)) {
            issues.add("pageMeta.navigation.title 不超过 30 字符");
        }
        checkI18nKey(value.get("titleI18nKey"), "pageMeta.navigation.titleI18nKey", issues);
        JsonNode background = value.get("backgroundColor");
        if (background != null && (!background.isTextual() || !HEX_COLOR.matcher(background.asText()).matches())) {
            issues.add("pageMeta.navigation.backgroundColor 必须是 #RRGGBB");
        }
        JsonNode textColor = value.get("textColor");
        if (textColor != null && (!textColor.isTextual()
                || (!"#000000".equals(textColor.asText()) && !"#ffffff".equals(textColor.asText())))) {
            issues.add("pageMeta.navigation.textColor 只能是 #000000/#ffffff");
        }
    }

    /** 分享卡片：title 必填；imageAssetId 是素材 UUIDv7。 */
    private static void checkPageShare(JsonNode value, List<String> issues) {
        if (value == null) return;
        if (!value.isObject()) {
            issues.add("pageMeta.share 必须是对象");
            return;
        }
        rejectUnknown(value, SHARE_FIELDS, "pageMeta.share", issues);
        if (!textPresent(value, "title")) issues.add("pageMeta.share.title 必填");
        JsonNode title = value.get("title");
        if (title != null && title.isTextual() && title.asText().length() > 60) {
            issues.add("pageMeta.share.title 不超过 60 字符");
        }
        checkI18nKey(value.get("titleI18nKey"), "pageMeta.share.titleI18nKey", issues);
        JsonNode description = value.get("description");
        if (description != null && (!description.isTextual() || description.asText().length() > 120)) {
            issues.add("pageMeta.share.description 不超过 120 字符");
        }
        JsonNode image = value.get("imageAssetId");
        if (image != null && (!image.isTextual() || !UUID_V7.matcher(image.asText()).matches())) {
            issues.add("pageMeta.share.imageAssetId 必须是合法的素材 ID");
        }
    }

    /** 语言键可缺省；空串等同于"未配置"（编辑器 clearable 清空后仍可保存）。 */
    private static void checkI18nKey(JsonNode value, String path, List<String> issues) {
        if (value == null) return;
        if (!value.isTextual() || (!value.asText().isEmpty() && !I18N_KEY.matcher(value.asText()).matches())) {
            issues.add(path + " 必须是合法语言键");
        }
    }

    private static int checkRegions(JsonNode value, Set<String> nodeIds, Map<String, JsonNode> nodeById, List<String> issues) {
        if (value == null || !value.isArray() || value.isEmpty() || value.size() > MAX_REGIONS) {
            issues.add("regions 必须是 1~" + MAX_REGIONS + " 项数组");
            return 0;
        }
        int[] total = {0};
        for (int ri = 0; ri < value.size(); ri++) {
            JsonNode region = value.get(ri);
            String path = "regions[" + ri + "]";
            if (region == null || !region.isObject()) {
                issues.add(path + " 必须是对象");
                continue;
            }
            rejectUnknown(region, REGION_FIELDS, path, issues);
            if (!validId(region.get("id"))) issues.add(path + ".id 非法");
            checkLayout(region.get("layout"), path + ".layout", issues);
            JsonNode nodes = region.get("nodes");
            if (nodes == null || !nodes.isArray() || nodes.size() > MAX_NODES_PER_REGION) {
                issues.add(path + ".nodes 必须是不超过 " + MAX_NODES_PER_REGION + " 项数组");
                continue;
            }
            for (int ni = 0; ni < nodes.size(); ni++) {
                checkNode(nodes.get(ni), path + ".nodes[" + ni + "]", 1, 0, nodeIds, nodeById, total, issues);
            }
        }
        if (total[0] > MAX_NODES_TOTAL) issues.add("节点总数超过 " + MAX_NODES_TOTAL);
        return total[0];
    }

    /** 页面自己声明的节点上限；缺省/非法由 checkCompatibility 单独报错，这里只取可用值。 */
    private static int declaredMaxNodes(JsonNode compatibility) {
        if (compatibility == null || !compatibility.isObject()) return 0;
        JsonNode maxNodes = compatibility.get("maxNodes");
        return maxNodes != null && maxNodes.isInt() ? maxNodes.asInt() : 0;
    }

    private static void checkLayout(JsonNode value, String path, List<String> issues) {
        if (value == null || !value.isObject()) {
            issues.add(path + " 必须是对象");
            return;
        }
        rejectUnknown(value, LAYOUT_FIELDS, path, issues);
        String type = text(value, "type");
        if (!Set.of("stack", "row", "grid").contains(type)) issues.add(path + ".type 非法");
        if (value.has("gap")) checkLength(value.get("gap"), path + ".gap", issues);
        if (value.has("columns") && (!value.get("columns").isInt() || value.get("columns").asInt() < 1 || value.get("columns").asInt() > 6)) {
            issues.add(path + ".columns 必须是 1~6");
        }
    }

    private static void checkItemScope(JsonNode node, String path, int repeatDepth, List<String> issues) {
        if (repeatDepth > 0) return;
        JsonNode props = node.get("props");
        if (props != null && props.isObject()) {
            for (var entry : props.properties()) {
                JsonNode value = entry.getValue();
                if (value != null && value.isTextual() && value.asText().startsWith("$item.")) {
                    issues.add(path + ".props." + entry.getKey() + " 的 $item. 只能出现在循环容器子树内");
                }
            }
        }
        JsonNode visibleWhen = node.get("visibleWhen");
        if (visibleWhen != null && visibleWhen.isObject()) {
            String fieldPath = text(visibleWhen, "fieldPath");
            if (fieldPath != null && fieldPath.startsWith("$item.")) {
                issues.add(path + ".visibleWhen.fieldPath 的 $item. 只能出现在循环容器子树内");
            }
        }
    }

    private static void checkNode(JsonNode node, String path, int depth, int repeatDepth, Set<String> nodeIds, Map<String, JsonNode> nodeById,
                                  int[] total, List<String> issues) {
        if (node == null || !node.isObject()) {
            issues.add(path + " 必须是对象");
            return;
        }
        total[0]++;
        rejectUnknown(node, NODE_FIELDS, path, issues);
        String id = text(node, "id");
        if (id == null || !ID.matcher(id).matches() || !nodeIds.add(id)) issues.add(path + ".id 非法或重复");
        else nodeById.put(id, node);
        String component = text(node, "componentType");
        if (!COMPONENT_TYPES.contains(component)) issues.add(path + ".componentType 未注册");
        if (repeatDepth >= MAX_REPEAT_DEPTH && "repeat-container".equals(component)) {
            issues.add(path + ".componentType 循环容器最多嵌套 " + MAX_REPEAT_DEPTH + " 层");
        }
        checkItemScope(node, path, repeatDepth, issues);
        if (!"1.0.0".equals(text(node, "componentVersion"))) issues.add(path + ".componentVersion 不受支持");
        if (node.get("props") != null && !node.get("props").isObject()) issues.add(path + ".props 必须是对象");
        if (node.get("style") != null) checkStyle(node.get("style"), path + ".style", issues);
        JsonNode events = node.get("events");
        if (events != null) {
            if (!events.isArray() || events.size() > 8) issues.add(path + ".events 非法");
            else for (int i = 0; i < events.size(); i++) {
                JsonNode event = events.get(i);
                if (event == null || !event.isObject()) { issues.add(path + ".events[" + i + "] 非法"); continue; }
                rejectUnknown(event, EVENT_FIELDS, path + ".events[" + i + "]", issues);
                if (!Set.of("tap", "long-press").contains(text(event, "event")) || !validId(event.get("actionId"))) issues.add(path + ".events[" + i + "] 非法");
            }
        }
        if (node.has("visibleWhen") && !node.get("visibleWhen").isNull()) {
            if (TRANSACTION_CRITICAL_TYPES.contains(component)) {
                issues.add(path + ".visibleWhen 交易关键组件 " + component + " 禁止条件隐藏（入口必须始终可见）");
            } else {
                checkCondition(node.get("visibleWhen"), path + ".visibleWhen", issues, repeatDepth > 0);
            }
        }
        // 3.1 children：布局族与 container 可携带（与 TS 注册表 supportsChildren 同步：V69 起
        // stack/row/grid/card 也是真容器——编辑器与运行时都已按 children 渲染）；递归校验子树
        JsonNode children = node.get("nodes");
        if (children != null) {
            if (!children.isArray() || children.size() > MAX_NODES_PER_REGION) {
                issues.add(path + ".nodes 必须是不超过 " + MAX_NODES_PER_REGION + " 项数组");
            } else if (!CHILD_BEARING_TYPES.contains(component)) {
                if (children.size() > 0) issues.add(path + ".nodes 仅容器类组件可携带子节点");
            } else if (depth >= MAX_NODE_DEPTH) {
                issues.add(path + ".nodes 容器嵌套最多 " + MAX_NODE_DEPTH + " 层");
            } else {
                int childRepeatDepth = repeatDepth + ("repeat-container".equals(component) ? 1 : 0);
                for (int ci = 0; ci < children.size(); ci++) {
                    checkNode(children.get(ci), path + ".nodes[" + ci + "]", depth + 1, Math.min(MAX_REPEAT_DEPTH, childRepeatDepth),
                            nodeIds, nodeById, total, issues);
                }
            }
        }
    }

    private static void checkCondition(JsonNode value, String path, List<String> issues, boolean allowItemPath) {
        if (value == null || !value.isObject()) {
            issues.add(path + " 条件非法");
            return;
        }
        String fieldPath = text(value, "fieldPath");
        boolean itemPath = fieldPath != null && fieldPath.startsWith("$item.");
        boolean outsideRepeat = itemPath && !allowItemPath;
        if (fieldPath == null || (!FIELD.matcher(fieldPath).matches() && !(allowItemPath && ITEM_FIELD.matcher(fieldPath).matches()))) {
            issues.add(path + (outsideRepeat ? ".fieldPath 的 $item. 只能出现在循环容器子树内" : " 条件非法"));
            return;
        }
        JsonNode onMissing = value.get("onMissing");
        if (onMissing != null && !onMissing.isNull() && !Set.of("show", "hide").contains(onMissing.asText())) {
            issues.add(path + ".onMissing 只允许 show/hide");
        }
    }

    private static void checkLength(JsonNode value, String path, List<String> issues) {
        if (value == null || !value.isObject() || !value.has("value") || !value.get("value").isNumber() || !Set.of("rpx", "px", "percent").contains(text(value, "unit"))) {
            issues.add(path + " 必须是 {value, unit}");
        } else rejectUnknown(value, LENGTH_FIELDS, path, issues);
    }

    private static void checkStyle(JsonNode value, String path, List<String> issues) {
        if (!value.isObject()) { issues.add(path + " 必须是对象"); return; }
        rejectUnknown(value, STYLE_FIELDS, path, issues);
        for (String key : List.of("padding", "paddingTop", "paddingRight", "paddingBottom", "paddingLeft",
                "margin", "marginTop", "marginRight", "marginBottom", "marginLeft")) {
            if (value.has(key)) checkLength(value.get(key), path + "." + key, issues);
        }
        for (String key : List.of("width", "height", "left", "top", "fontFamily")) {
            if (value.has(key)) checkStyleValue(value.get(key), path + "." + key, issues);
        }
        if (value.has("boxShadow") && (!value.get("boxShadow").isTextual()
                || !BOX_SHADOW.matcher(value.get("boxShadow").asText()).matches())) {
            issues.add(path + ".boxShadow 必须是受限阴影串");
        }
        for (String key : List.of("backgroundColor", "color", "borderColor", "borderTopColor", "borderRightColor", "borderBottomColor", "borderLeftColor")) if (value.has(key) && (!value.get(key).isTextual() || !COLOR.matcher(value.get(key).asText()).matches())) issues.add(path + "." + key + " 颜色非法");
        if (value.has("fontWeight") && !Set.of("normal", "bold").contains(text(value, "fontWeight"))) issues.add(path + ".fontWeight 非法");
        if (value.has("textAlign") && !Set.of("left", "center", "right").contains(text(value, "textAlign"))) issues.add(path + ".textAlign 非法");
        if (value.has("borderStyle") && !Set.of("solid", "dashed", "dotted").contains(text(value, "borderStyle"))) issues.add(path + ".borderStyle 非法");
        if (value.has("overflow") && !Set.of("visible", "hidden").contains(text(value, "overflow"))) issues.add(path + ".overflow 非法");
        for (String key : List.of("fontSize", "lineHeight", "letterSpacing",
                "borderRadius", "borderTopLeftRadius", "borderTopRightRadius", "borderBottomLeftRadius", "borderBottomRightRadius",
                "borderWidth", "borderTopWidth", "borderRightWidth", "borderBottomWidth", "borderLeftWidth",
                "opacity")) {
            if (value.has(key) && !value.get(key).isNumber()) issues.add(path + "." + key + " 必须是数字");
        }
    }

    private static void checkStyleValue(JsonNode value, String path, List<String> issues) {
        if (value.isNumber()) return;
        if (!value.isTextual() || !STYLE_VALUE.matcher(value.asText()).matches()) {
            issues.add(path + " 必须是数字或受限样式串");
        }
    }

    private static Map<String, JsonNode> checkActions(JsonNode value, List<String> issues) {
        Map<String, JsonNode> byId = new HashMap<>();
        if (value == null || !value.isArray() || value.size() > MAX_ACTIONS) { issues.add("actions 必须是不超过 " + MAX_ACTIONS + " 项数组"); return byId; }
        for (int i = 0; i < value.size(); i++) {
            JsonNode action = value.get(i);
            String path = "actions[" + i + "]";
            if (action == null || !action.isObject()) { issues.add(path + " 必须是对象"); continue; }
            rejectUnknown(action, ACTION_FIELDS, path, issues);
            String id = text(action, "id");
            String type = text(action, "actionType");
            if (id == null || !ID.matcher(id).matches() || byId.putIfAbsent(id, action) != null) issues.add(path + ".id 非法或重复");
            if (!ACTION_TYPES.contains(type)) { issues.add(path + ".actionType 未注册"); continue; }
            JsonNode config = action.get("config");
            if (config == null || !config.isObject()) { issues.add(path + ".config 必须是对象"); continue; }
            rejectUnknown(config, ACTION_CONFIG_FIELDS, path + ".config", issues);
            Set<String> allowedConfig = ACTION_CONFIG_KEYS.get(type);
            if (allowedConfig != null) {
                config.properties().forEach(entry -> {
                    if (!allowedConfig.contains(entry.getKey())) {
                        issues.add(path + ".config." + entry.getKey() + " 不被动作类型 " + type + " 允许");
                    }
                });
            }
            checkAction(type, config, path, issues);
        }
        return byId;
    }

    private static void checkAction(String type, JsonNode config, String path, List<String> issues) {
        switch (type) {
            case "navigate" -> {
                String target = text(config, "target");
                if ("internal-page".equals(target)) {
                    String pageKey = text(config, "pageKey");
                    PageRoute route = PAGE_ROUTES.get(pageKey);
                    if (route == null) issues.add(path + ".config.pageKey 未注册");
                    checkParams(config.get("params"), route == null ? Set.of() : route.allowedParams(), path, issues);
                } else if ("h5-route".equals(target) || "mini-program-route".equals(target)) {
                    String raw = text(config, "route");
                    // 同一目标路由可能同时登记为整页、壳页、底槽（例如 /v2/pages/feedback/index）。
                    // 每个登记项只声明自己那一格允许的入参；导航键必须取所有命中项的并集，
                    // 不能按 Map 迭代顺序抽到哪格算哪格——否则底槽的空白名单会把整页的
                    // category/body 拒掉（2026-11-29 staging append 400 实测）。
                    Set<String> allowed = new HashSet<>();
                    boolean registered = false;
                    for (PageRoute route : PAGE_ROUTES.values()) {
                        if (raw != null && (raw.equals(route.h5()) || raw.equals(route.miniProgram()))) {
                            allowed.addAll(route.allowedParams());
                            registered = true;
                        }
                    }
                    if (!registered) issues.add(path + ".config.route 未注册");
                    checkParams(config.get("params"), allowed, path, issues);
                } else if ("external-link".equals(target)) {
                    String url = text(config, "externalUrl");
                    if (!allowedExternalUrl(url)) issues.add(path + ".config.externalUrl 不在 HTTPS 白名单");
                    checkParams(config.get("params"), null, path, issues);
                } else issues.add(path + ".config.target 非法");
            }
            case "login-gate" -> { if (!validId(config.get("continueActionId"))) issues.add(path + ".config.continueActionId 非法"); }
            case "track-event" -> {
                if (!textPresent(config, "eventKey")) issues.add(path + ".config.eventKey 必填");
                checkParams(config.get("params"), null, path, issues);
            }
            case "native-business-action" -> {
                String key = text(config, "nativeActionKey");
                if (!textPresent(config, "nativeActionKey")) {
                    issues.add(path + ".config.nativeActionKey 必填");
                } else {
                    Set<String> allowed = NATIVE_ACTIONS.get(key);
                    if (allowed == null) issues.add(path + ".config.nativeActionKey 未在原生动作注册表登记");
                    else checkParams(config.get("params"), allowed, path, issues);
                }
            }
            case "form-submit" -> checkFormSubmit(config, path, issues);
            case "settings-save" -> checkSettingsSave(config, path, issues);
            case "call-phone" -> { if (!textPresent(config, "phoneNumber")) issues.add(path + ".config.phoneNumber 必填"); }
            case "copy-text" -> { if (!textPresent(config, "text")) issues.add(path + ".config.text 必填"); }
            case "open-modal" -> { if (!textPresent(config, "title") && !textPresent(config, "content")) issues.add(path + ".config.title/content 至少一个必填"); }
            default -> { }
        }
    }

    /** settings-save：operationKey 必须在登记白名单内；接口与字段表由登记操作固定，schema 不能自填 path。 */
    private static void checkSettingsSave(JsonNode config, String path, List<String> issues) {
        if (!textPresent(config, "operationKey")) {
            issues.add(path + ".config.operationKey 必填");
            return;
        }
        if (!SETTINGS_OPERATIONS.contains(text(config, "operationKey"))) {
            issues.add(path + ".config.operationKey 未在设置操作注册表登记");
        }
    }

    /**
     * form-submit：nativeActionKey 必须登记；fieldMapping 的键必须是目标原生页接受的参数，
     * 值是非空表单字段 key。租户上下文字段永不允许映射。
     */
    private static void checkFormSubmit(JsonNode config, String path, List<String> issues) {        String key = text(config, "nativeActionKey");
        if (!textPresent(config, "nativeActionKey")) {
            issues.add(path + ".config.nativeActionKey 必填");
            return;
        }
        Set<String> allowed = NATIVE_ACTIONS.get(key);
        if (allowed == null) {
            issues.add(path + ".config.nativeActionKey 未在原生动作注册表登记");
            return;
        }
        JsonNode mapping = config.get("fieldMapping");
        if (mapping == null || !mapping.isObject() || mapping.size() > MAX_FIELD_MAPPINGS) {
            issues.add(path + ".config.fieldMapping 必须是不超过 " + MAX_FIELD_MAPPINGS + " 项的 {参数名: 表单字段 key} 对象");
            return;
        }
        mapping.properties().forEach(entry -> {
            if (FORBIDDEN_PARAM_KEYS.contains(entry.getKey())) {
                issues.add(path + ".config.fieldMapping." + entry.getKey() + " 属于租户上下文，禁止映射");
            } else if (!allowed.contains(entry.getKey())) {
                issues.add(path + ".config.fieldMapping." + entry.getKey() + " 不在原生动作参数白名单");
            }
            JsonNode fieldKey = entry.getValue();
            if (fieldKey == null || !fieldKey.isTextual() || fieldKey.asText().isBlank() || fieldKey.asText().length() > 64) {
                issues.add(path + ".config.fieldMapping." + entry.getKey() + " 必须是非空且不超过 64 字符的表单字段 key");
            }
        });
    }

    /**
     * 参数校验：literal 原样；item 取列表行字段；route 取页面路由参数。
     * allowed 为 null 表示该动作类型没有目标页参数白名单（track-event），只做结构校验；
     * 非 null 时每个键都必须命中白名单。
     */
    private static void checkParams(JsonNode params, Set<String> allowed, String path, List<String> issues) {
        if (params == null) return;
        if (!params.isObject() || params.size() > 16) { issues.add(path + ".config.params 非法"); return; }
        for (Map.Entry<String, JsonNode> entry : params.properties()) {
            String paramPath = path + ".config.params." + entry.getKey();
            if (FORBIDDEN_PARAM_KEYS.contains(entry.getKey())) {
                issues.add(paramPath + " 属于租户上下文");
            } else if (allowed != null && !allowed.contains(entry.getKey())) {
                issues.add(paramPath + " 不在白名单");
            }
            JsonNode spec = entry.getValue();
            if (spec == null || !spec.isObject() || !spec.has("value")) {
                issues.add(paramPath + " 必须是 {type, value}");
                continue;
            }
            rejectUnknown(spec, PARAM_FIELDS, paramPath, issues);
            String type = text(spec, "type");
            if (type == null || !PARAM_TYPES.contains(type)) {
                issues.add(paramPath + ".type 只允许 literal/item/route");
            }
            JsonNode value = spec.get("value");
            if (!value.isTextual() || value.asText().length() > 256) {
                issues.add(paramPath + ".value 必须是不超过 256 字符的字符串");
            } else if (("item".equals(type) || "route".equals(type)) && !FIELD.matcher(value.asText()).matches()) {
                issues.add(paramPath + ".value 必须是受限字段路径/参数键");
            } else if ("item".equals(type) || "route".equals(type)) {
                if (FORBIDDEN_PARAM_KEYS.contains(value.asText())) {
                    issues.add(paramPath + ".value 不能取租户上下文字段");
                }
            }
        }
    }

    private static void checkLoginChains(Map<String, JsonNode> actions, List<String> issues) {
        for (JsonNode action : actions.values()) {
            if (!"login-gate".equals(text(action, "actionType"))) continue;
            Set<String> visited = new HashSet<>();
            String current = text(action.get("config"), "continueActionId");
            while (current != null) {
                if (!visited.add(current)) { issues.add("login-gate 继续链存在环"); break; }
                JsonNode next = actions.get(current);
                if (next == null) { issues.add("login-gate 继续动作不存在"); break; }
                JsonNode config = next.get("config");
                if ("navigate".equals(text(next, "actionType")) && "external-link".equals(text(config, "target"))) { issues.add("login-gate 继续链禁止跳转外链"); break; }
                if (!"login-gate".equals(text(next, "actionType"))) break;
                current = text(config, "continueActionId");
            }
        }
    }

    private static void checkDataBindings(JsonNode value, Set<String> nodeIds, Map<String, JsonNode> nodeById, List<String> issues) {
        if (value == null || !value.isArray() || value.size() > MAX_DATA_BINDINGS) { issues.add("dataBindings 必须是不超过 " + MAX_DATA_BINDINGS + " 项数组"); return; }
        for (int i = 0; i < value.size(); i++) {
            JsonNode binding = value.get(i);
            String path = "dataBindings[" + i + "]";
            if (binding == null || !binding.isObject()) { issues.add(path + " 必须是对象"); continue; }
            rejectUnknown(binding, BINDING_FIELDS, path, issues);
            String source = text(binding, "sourceId");
            if (source == null || !SOURCE.matcher(source).matches() || !DATA_FIELDS.containsKey(source)) issues.add(path + ".sourceId 未注册");
            if (!nodeIds.contains(text(binding, "targetNodeId"))) issues.add(path + ".targetNodeId 不存在");
            // 身份来源的绑定目标不得条件隐藏：目标被裁掉后页面只剩一个武装的报名/购买入口，
            // 与取数失败同构的 fail-open（只是发生时点在发布而非运行时）
            if (source != null && PAGE_IDENTITY_SOURCES.contains(source)) {
                JsonNode target = nodeById.get(text(binding, "targetNodeId"));
                if (target != null && target.has("visibleWhen") && !target.get("visibleWhen").isNull()) {
                    issues.add(path + ".targetNodeId 身份来源 " + source + " 的绑定目标禁止条件显隐（业务主体必须可见，否则报名/购买入口形同虚设）");
                }
            }
            JsonNode mappings = binding.get("fieldMapping");
            if (mappings == null || !mappings.isArray() || mappings.size() > MAX_FIELD_MAPPINGS) { issues.add(path + ".fieldMapping 非法"); continue; }
            for (int mi = 0; mi < mappings.size(); mi++) {
                JsonNode mapping = mappings.get(mi);
                String mp = path + ".fieldMapping[" + mi + "]";
                if (mapping == null || !mapping.isObject()) { issues.add(mp + " 必须是对象"); continue; }
                rejectUnknown(mapping, MAPPING_FIELDS, mp, issues);
                String from = text(mapping, "from");
                if (!FIELD.matcher(from == null ? "" : from).matches() || source == null || !DATA_FIELDS.getOrDefault(source, Set.of()).stream().anyMatch(f -> from.equals(f) || from.startsWith(f + "."))) issues.add(mp + ".from 不在数据源字段白名单");
                String to = text(mapping, "to");
                if (to == null || !to.startsWith("props.") || !FIELD.matcher(to.substring(6)).matches()) issues.add(mp + ".to 必须是 props.*");
            }
        }
    }

    private static void checkCompatibility(JsonNode value, List<String> issues) {
        if (value == null || !value.isObject()) { issues.add("compatibility 必须是对象"); return; }
        rejectUnknown(value, COMPATIBILITY_FIELDS, "compatibility", issues);
        if (!SEMVER.matcher(text(value, "minSupportedVersion") == null ? "" : text(value, "minSupportedVersion")).matches()) issues.add("compatibility.minSupportedVersion 非法");
        JsonNode targets = value.get("supportedTargets");
        if (targets == null || !targets.isArray() || targets.isEmpty()) issues.add("compatibility.supportedTargets 必须非空");
        else for (JsonNode t : targets) if (!t.isTextual() || (!"h5".equals(t.asText()) && !"mini-program".equals(t.asText()))) issues.add("compatibility.supportedTargets 非法");
        if (value.has("maxNodes") && (!value.get("maxNodes").canConvertToInt() || value.get("maxNodes").asInt() < 1 || value.get("maxNodes").asInt() > MAX_NODES_TOTAL)) issues.add("compatibility.maxNodes 超限");
        if (value.has("maxSchemaBytes") && (!value.get("maxSchemaBytes").canConvertToInt() || value.get("maxSchemaBytes").asInt() < 1024 || value.get("maxSchemaBytes").asInt() > MAX_SCHEMA_BYTES)) issues.add("compatibility.maxSchemaBytes 超限");
    }

    private static void checkFallback(JsonNode value, List<String> issues) {
        if (value == null || !value.isObject()) { issues.add("fallback 必须是对象"); return; }
        rejectUnknown(value, FALLBACK_FIELDS, "fallback", issues);
        if (!Set.of("page-safe-fallback", "region-safe-fallback", "node-safe-fallback").contains(text(value, "mode"))) issues.add("fallback.mode 非法");
        if (value.has("message") && (!value.get("message").isTextual() || value.get("message").asText().length() > 120)) issues.add("fallback.message 超限");
    }

    private static void checkReleaseMeta(JsonNode value, List<String> issues) {
        if (value == null) return;
        if (!value.isObject()) { issues.add("releaseMeta 必须是对象"); return; }
        rejectUnknown(value, RELEASE_META_FIELDS, "releaseMeta", issues);
        if (value.has("createdBy") && (!value.get("createdBy").isTextual() || value.get("createdBy").asText().length() > 64)) issues.add("releaseMeta.createdBy 非法");
        if (value.has("createdAt")) try { Instant.parse(text(value, "createdAt")); } catch (Exception ex) { issues.add("releaseMeta.createdAt 必须是 RFC3339"); }
    }

    private static boolean allowedExternalUrl(String raw) {
        if (raw == null || !raw.startsWith("https://")) return false;
        try {
            String host = URI.create(raw).getHost();
            return host != null && (host.equalsIgnoreCase("feige.com") || host.toLowerCase(Locale.ROOT).endsWith(".feige.com"));
        } catch (RuntimeException ex) { return false; }
    }

    private static void scanDangerous(JsonNode node, List<String> issues) {
        if (node == null) return;
        if (node.isTextual()) {
            String value = node.asText().toLowerCase(Locale.ROOT);
            if (value.contains("javascript:") || value.contains("vbscript:") || value.contains("data:text/html") || value.contains("<script")) issues.add("Schema 包含危险内容");
            return;
        }
        if (node.isContainer()) node.values().forEach(child -> scanDangerous(child, issues));
    }

    private static void rejectUnknown(JsonNode object, Set<String> allowed, String path, List<String> issues) {
        if (object == null || !object.isObject()) return;
        object.properties().forEach(entry -> { if (!allowed.contains(entry.getKey())) issues.add((path.isBlank() ? entry.getKey() : path + "." + entry.getKey()) + " 未知字段"); });
    }

    private static void requireText(JsonNode object, String field, String path, List<String> issues) { if (!textPresent(object, field)) issues.add(path + " 必须是非空字符串"); }
    private static boolean textPresent(JsonNode object, String field) { return object != null && object.get(field) != null && object.get(field).isTextual() && !object.get(field).asText().isBlank(); }
    private static String text(JsonNode object, String field) { return object != null && object.get(field) != null && object.get(field).isTextual() ? object.get(field).asText() : null; }
    private static boolean validId(JsonNode value) { return value != null && value.isTextual() && ID.matcher(value.asText()).matches(); }

    private static void fail(String message) { throw ErrorCode.VALIDATION_FAILED.of(message); }
}
