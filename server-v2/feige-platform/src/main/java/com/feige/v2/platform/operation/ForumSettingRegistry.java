package com.feige.v2.platform.operation;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 论坛设置注册表（论坛执行计划 B5）：每个可变点一条声明——键、类型、默认值、取值域、
 * 是否下发客户端、用途说明。单一事实源：装配层从 {@link #DEFAULTS} 构造参数对象，
 * 设置中心 UI 从 {@link #ENTRIES} 渲染表单，client 端点按 {@code client()} 下发小程序。
 *
 * <p>设计取舍（v1）：registry 做成常量类而不是 YAML——content/social 的 pom 只有
 * kernel+contracts（"领域/应用层零框架"门禁），YAML 解析器要么进 platform 依赖要么
 * 跨模块复制；键集合的编译期安全（改名即编译错）比运维可读性更值钱，YAML 化留给
 * 需要热加载的那一天。全部键 int 语义：validated 统一归一为 Integer（JSON 读回的
 * Long 也在入口归一），下游取值不踩装箱差异。
 */
public final class ForumSettingRegistry {

    /** @param client true = 随 GET /api/v2/forum-settings/client 下发小程序（无敏感值） */
    public record Entry(String key, String type, Integer defaultValue, Integer min, Integer max,
                        boolean client, String description) {
    }

    public static final String SOCIAL_COMMENT_PAGE_SIZE = "social.commentPageSize";
    public static final String SOCIAL_REPLY_PAGE_SIZE = "social.replyPageSize";
    public static final String SOCIAL_REPORT_FOLD_THRESHOLD = "social.reportFoldThreshold";
    public static final String SOCIAL_REVOKE_WINDOW_MINUTES = "social.revokeWindowMinutes";
    public static final String SOCIAL_UNDELIVERED_FLUSH_BATCH = "social.undeliveredFlushBatch";
    public static final String SOCIAL_MAX_FOLDERS_PER_USER = "social.maxFoldersPerUser";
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
            new Entry(CONTENT_DEFAULT_PAGE_SIZE, "int", 20, 1, 100, false, "feed/主页默认页大小"),
            new Entry(CONTENT_MAX_PAGE_SIZE, "int", 50, 10, 100, false, "单页硬上限（防绕过限流）"),
            new Entry(CONTENT_CACHE_TTL_MINUTES, "int", 5, 1, 60, false, "详情缓存 TTL（分钟）"),
            new Entry(CONTENT_LIST_CACHE_TTL_MINUTES, "int", 2, 1, 60, false, "列表缓存 TTL（分钟）"),
            new Entry(CONTENT_SEARCH_EXCERPT_CODE_POINTS, "int", 120, 16, 500, false, "搜索/通知摘要长度（码点）"),
            new Entry(CONTENT_DEFAULT_SHARE_TTL_DAYS, "int", 7, 1, 90, false, "分享令牌默认有效期（天）"),
            new Entry(CONTENT_COMMENT_PAGE_SIZE, "int", 20, 1, 100, false, "详情内嵌评论页大小"));

    public static final Map<String, Integer> DEFAULTS = ENTRIES.stream()
            .collect(java.util.stream.Collectors.toUnmodifiableMap(Entry::key, Entry::defaultValue));

    /** 每键一条校验（形状层）：类型 int、落在 min~max；未知键一律拒绝（防拼错静默失效）。 */
    public static Map<String, Integer> validated(Map<String, ?> overrides) {
        Map<String, Integer> merged = new HashMap<>(DEFAULTS);
        for (Map.Entry<String, ?> entry : overrides.entrySet()) {
            Entry meta = ENTRIES.stream().filter(e -> e.key().equals(entry.getKey())).findFirst()
                    .orElseThrow(() -> com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                            .of("未知论坛设置键: " + entry.getKey()));
            if (!(entry.getValue() instanceof Number number)) {
                throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                        .of("论坛设置 " + entry.getKey() + " 的值类型非法（期望 int）");
            }
            int value = number.intValue();
            if (value < meta.min() || value > meta.max()) {
                throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("论坛设置 "
                        + entry.getKey() + " 须落在 " + meta.min() + "~" + meta.max() + "，收到 " + value);
            }
            merged.put(entry.getKey(), value);
        }
        return Map.copyOf(merged);
    }

    /** client 键子集（下发小程序的只有无敏感值的展示参数）。 */
    public static Map<String, Integer> clientView(Map<String, Integer> resolved) {
        return ENTRIES.stream().filter(Entry::client)
                .collect(java.util.stream.Collectors.toUnmodifiableMap(Entry::key, resolved::get));
    }

    public static int intValue(Map<String, Integer> resolved, String key) {
        return resolved.get(key);
    }

    public static Duration durationMinutes(Map<String, Integer> resolved, String key) {
        return Duration.ofMinutes(resolved.get(key));
    }

    public static Duration durationDays(Map<String, Integer> resolved, String key) {
        return Duration.ofDays(resolved.get(key));
    }

    private ForumSettingRegistry() {
    }
}
