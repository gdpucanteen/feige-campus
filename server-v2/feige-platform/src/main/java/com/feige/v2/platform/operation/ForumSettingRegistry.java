package com.feige.v2.platform.operation;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 论坛设置注册表（论坛执行计划 B5 / B7-2）：每个可变点一条声明——键、类型、默认值、
 * 取值域、是否下发客户端、用途说明。单一事实源：装配层从 {@link #DEFAULTS} 构造参数对象，
 * 设置中心 UI 从 {@link #ENTRIES} 渲染表单，client 端点按 {@code client()} 下发小程序。
 *
 * <p>设计取舍（v1）：registry 做成常量类而不是 YAML——content/social 的 pom 只有
 * kernel+contracts（"领域/应用层零框架"门禁），YAML 解析器要么进 platform 依赖要么
 * 跨模块复制；键集合的编译期安全（改名即编译错）比运维可读性更值钱，YAML 化留给
 * 需要热加载的那一天。支持 int 与 string 两种类型：string 用于 CSV 档位/模板等，
 * validated 按声明类型校验，解析统一归一为 String（下游按用途自行转换）。
 */
public final class ForumSettingRegistry {

    /** @param client true = 随 GET /api/v2/forum-settings/client 下发小程序（无敏感值） */
    public record Entry(String key, String type, Object defaultValue, Number min, Number max,
                        boolean client, String description) {
    }

    public static final String SOCIAL_COMMENT_PAGE_SIZE = "social.commentPageSize";
    public static final String SOCIAL_REPLY_PAGE_SIZE = "social.replyPageSize";
    public static final String SOCIAL_REPORT_FOLD_THRESHOLD = "social.reportFoldThreshold";
    public static final String SOCIAL_REVOKE_WINDOW_MINUTES = "social.revokeWindowMinutes";
    public static final String SOCIAL_UNDELIVERED_FLUSH_BATCH = "social.undeliveredFlushBatch";
    public static final String SOCIAL_MAX_FOLDERS_PER_USER = "social.maxFoldersPerUser";
    /**
     * 评论/楼中楼发表冷却（秒，2026-10-24 防注水）：同一用户两次发表的最小间隔。
     * 0 = 不限制。计算含已删行——删评不能洗掉冷却计时。
     */
    public static final String SOCIAL_COMMENT_INTERVAL_SECONDS = "social.commentIntervalSeconds";
    /** 每人每日（UTC 日）评论+回复总量上限（含已删/被折叠行）；0 = 不限制。 */
    public static final String SOCIAL_COMMENT_DAILY_LIMIT = "social.commentDailyLimit";
    /**
     * 评论机审开关（0/1）：发表评论/回复前先过本地敏感词（词表恒可执行）；
     * 命中即拒（COMMENT_REJECTED），不落库。0 = 关闭（治理走举报/人工）。
     */
    public static final String SOCIAL_COMMENT_MACHINE_REVIEW_ENABLED = "social.commentMachineReviewEnabled";
    /**
     * 发帖微信机审开关（0/1）：关 = 跳过微信 msg_sec_check（本地敏感词仍生效、命中照转人工）；
     * 开 = 微信未配置时显式降级进人工队列（V69 语义不变）。
     */
    public static final String CONTENT_MACHINE_REVIEW_ENABLED = "content.machineReviewEnabled";
    public static final String REACTION_PUBLIC_KINDS = "reaction.publicKinds";
    public static final String REACTION_PRIMARY_KIND = "reaction.primaryKind";

    /**
     * 表态档位值域（B7-2）：与 social 侧 {@code ReactionKind} 的公开计数档位同域。
     * platform 不反向依赖 social，这里登记镜像真源——两边增删档位必须同步改，否则
     * 管理端保存会在这里被 400 拦下（宁拦勿错）。
     */
    public static final List<String> REACTION_KIND_DOMAIN = List.of("LIKE", "AGREE", "INSIGHTFUL", "FUNNY", "SAD");
    public static final String CONTENT_DEFAULT_PAGE_SIZE = "content.defaultPageSize";
    public static final String CONTENT_MAX_PAGE_SIZE = "content.maxPageSize";
    public static final String CONTENT_CACHE_TTL_MINUTES = "content.cacheTtlMinutes";
    public static final String CONTENT_LIST_CACHE_TTL_MINUTES = "content.listCacheTtlMinutes";
    public static final String CONTENT_SEARCH_EXCERPT_CODE_POINTS = "content.searchExcerptCodePoints";
    public static final String CONTENT_DEFAULT_SHARE_TTL_DAYS = "content.defaultShareTtlDays";
    public static final String CONTENT_COMMENT_PAGE_SIZE = "content.commentPageSize";

    public static final List<Entry> ENTRIES = List.of(
            new Entry(SOCIAL_COMMENT_PAGE_SIZE, "int", 20, 1, 100, false, "顶层评论列表默认页大小"),
            new Entry(SOCIAL_REPLY_PAGE_SIZE, "int", 10, 1, 100, false, "楼中楼回复列表默认页大小"),
            new Entry(SOCIAL_REPORT_FOLD_THRESHOLD, "int", 5, 3, 50, false,
                    "触发自动折叠的去重举报人数（下限 3：防小团伙刷票）"),
            new Entry(SOCIAL_REVOKE_WINDOW_MINUTES, "int", 2, 1, 60, false, "私信可撤回窗口（分钟）"),
            new Entry(SOCIAL_UNDELIVERED_FLUSH_BATCH, "int", 50, 1, 500, false, "离线补发单批条数"),
            new Entry(SOCIAL_MAX_FOLDERS_PER_USER, "int", 20, 1, 100, false, "每人收藏夹数量上限"),
            new Entry(SOCIAL_COMMENT_INTERVAL_SECONDS, "int", 10, 0, 600, false,
                    "同一用户两次发表评论/回复的最小间隔（秒，0=不限制；含已删行，删评不重置冷却）"),
            new Entry(SOCIAL_COMMENT_DAILY_LIMIT, "int", 200, 0, 2000, false,
                    "同一用户每日（UTC 日）评论+回复总量上限（0=不限制；含已删/被折叠行）"),
            new Entry(SOCIAL_COMMENT_MACHINE_REVIEW_ENABLED, "int", 1, 0, 1, false,
                    "评论/回复发表前是否先过本地敏感词机审（1=开，命中即拒；0=关，治理走举报/人工）"),
            new Entry(CONTENT_MACHINE_REVIEW_ENABLED, "int", 1, 0, 1, false,
                    "发帖微信机审开关（1=开，未配置时显式降级进人工队列；0=关，本地敏感词仍生效）"),
            new Entry(REACTION_PUBLIC_KINDS, "string", "LIKE,AGREE,INSIGHTFUL,FUNNY,SAD", null, null, true,
                    "表态面板可见的档位（CSV，逗号分隔 ReactionKind 名）"),
            new Entry(REACTION_PRIMARY_KIND, "string", "LIKE", null, null, true,
                    "表态主按钮档位（tap = 此档，长按弹面板选其余档）"),
            new Entry(CONTENT_DEFAULT_PAGE_SIZE, "int", 20, 1, 100, false, "feed/主页默认页大小"),
            new Entry(CONTENT_MAX_PAGE_SIZE, "int", 50, 10, 100, false, "单页硬上限（防绕过限流）"),
            new Entry(CONTENT_CACHE_TTL_MINUTES, "int", 5, 1, 60, false, "详情缓存 TTL（分钟）"),
            new Entry(CONTENT_LIST_CACHE_TTL_MINUTES, "int", 2, 1, 60, false, "列表缓存 TTL（分钟）"),
            new Entry(CONTENT_SEARCH_EXCERPT_CODE_POINTS, "int", 120, 16, 500, false, "搜索/通知摘要长度（码点）"),
            new Entry(CONTENT_DEFAULT_SHARE_TTL_DAYS, "int", 7, 1, 90, false, "分享令牌默认有效期（天）"),
            new Entry(CONTENT_COMMENT_PAGE_SIZE, "int", 20, 1, 100, false, "详情内嵌评论页大小"));

    public static final Map<String, Object> DEFAULTS = ENTRIES.stream()
            .collect(java.util.stream.Collectors.toUnmodifiableMap(Entry::key, Entry::defaultValue));

    /** 每键一条校验（形状层）：按声明类型检查、未知键一律拒绝（防拼错静默失效）。 */
    public static Map<String, Object> validated(Map<String, ?> overrides) {
        Map<String, Object> merged = new HashMap<>(DEFAULTS);
        for (Map.Entry<String, ?> entry : overrides.entrySet()) {
            Entry meta = ENTRIES.stream().filter(e -> e.key().equals(entry.getKey())).findFirst()
                    .orElseThrow(() -> com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                            .of("未知论坛设置键: " + entry.getKey()));
            Object value = entry.getValue();
            if ("int".equals(meta.type())) {
                int intValue = ((Number) value).intValue();
                if (meta.min() != null && intValue < meta.min().intValue()) {
                    throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                            .of("论坛设置 " + entry.getKey() + " 须 ≥ " + meta.min() + "，收到 " + intValue);
                }
                if (meta.max() != null && intValue > meta.max().intValue()) {
                    throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                            .of("论坛设置 " + entry.getKey() + " 须 ≤ " + meta.max() + "，收到 " + intValue);
                }
            }
            if (REACTION_PUBLIC_KINDS.equals(meta.key())) {
                merged.put(meta.key(), normalizedPublicKinds(String.valueOf(value)));
                continue;
            }
            if (REACTION_PRIMARY_KIND.equals(meta.key())) {
                String kind = String.valueOf(value).trim();
                if (!REACTION_KIND_DOMAIN.contains(kind)) {
                    throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                            .of("论坛设置 " + REACTION_PRIMARY_KIND + " 不是合法表态档位: " + kind);
                }
                merged.put(meta.key(), kind);
                continue;
            }
            merged.put(entry.getKey(), value);
        }
        // 跨键一致性：主按钮档必须仍在可见集合内，否则 tap 主按钮点了没反应（静默失效）
        String primary = String.valueOf(merged.get(REACTION_PRIMARY_KIND));
        java.util.List<String> visible = java.util.Arrays.asList(
                String.valueOf(merged.get(REACTION_PUBLIC_KINDS)).split(","));
        if (!visible.contains(primary)) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                    .of("论坛设置 " + REACTION_PRIMARY_KIND + "（" + primary + "）不在可见档位集合内");
        }
        return Map.copyOf(merged);
    }

    /** CSV 归一化：去空白、按值域逐档校验、去重保序；空集合拒绝（表态面板至少一档）。 */
    private static String normalizedPublicKinds(String raw) {
        java.util.LinkedHashSet<String> kinds = new java.util.LinkedHashSet<>();
        for (String token : raw.split(",")) {
            String kind = token.trim();
            if (kind.isEmpty()) {
                continue;
            }
            if (!REACTION_KIND_DOMAIN.contains(kind)) {
                throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                        .of("论坛设置 " + REACTION_PUBLIC_KINDS + " 含未知档位: " + kind);
            }
            kinds.add(kind);
        }
        if (kinds.isEmpty()) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                    .of("论坛设置 " + REACTION_PUBLIC_KINDS + " 不能为空（至少保留一档）");
        }
        return String.join(",", kinds);
    }

    /** client 键子集（下发小程序的只有无敏感值的展示参数）。 */
    public static Map<String, Object> clientView(Map<String, Object> resolved) {
        // 2026-10-12 修复：此前是 toUnmodifiableMap(Entry::key, resolved::get)——valueMapper 收到的
        // 是 Entry 元素本身，resolved.get(Entry) 恒为 null，toUnmodifiableMap 拒绝 null 值直接抛 NPE，
        // 使 GET /api/v2/forum-settings/client 对任何请求都 500（小程序 content.ts:59 正在消费）。
        // valueMapper 必须显式取 Entry.key() 再回查 resolved。
        return ENTRIES.stream().filter(Entry::client)
                .collect(java.util.stream.Collectors.toUnmodifiableMap(Entry::key,
                        entry -> resolved.get(entry.key())));
    }

    public static int intValue(Map<String, Object> resolved, String key) {
        return ((Number) resolved.get(key)).intValue();
    }

    public static String stringValue(Map<String, Object> resolved, String key) {
        return (String) resolved.get(key);
    }

    public static Duration durationMinutes(Map<String, Object> resolved, String key) {
        return Duration.ofMinutes(intValue(resolved, key));
    }

    public static Duration durationDays(Map<String, Object> resolved, String key) {
        return Duration.ofDays(intValue(resolved, key));
    }

    private ForumSettingRegistry() {
    }
}
