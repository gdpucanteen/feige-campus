package com.feige.v2.platform.notification;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.NotificationFactGateway;

/**
 * 平台通知收件箱（交易/跑腿/审核/运营）。
 *
 * <p>与社交通知读取路径分开：社交行动有独立的渲染与策略脱敏链路，本服务只读
 * {@link NotificationFactGateway#pageInbox} 返回的平台事实。分类是读取时派生，不新增存储列：
 * <ul>
 *   <li>TRADE：{@code TRADE_ORDER}、{@code ERRAND_*}、Commerce 模板键 {@code errand.*}</li>
 *   <li>VERIFICATION：{@code RIDER_CERT}、包含 {@code VERIFICATION} 的 kind</li>
 *   <li>REMINDER：{@code REMINDER*}、商品在售提醒 {@code secondhand.sale.*}</li>
 *   <li>SYSTEM：其余平台事实（公告、安全告警等）</li>
 * </ul>
 *
 * <p>分类过滤在应用层完成：一次多取一些候选再筛，避免为每个新 kind 改 SQL 白名单；
 * 页大小按「本页实际匹配数」收敛，游标取最后一条已返回事实的 id，不会漏页。
 */
public final class PlatformNotificationInboxService {

    public static final String CATEGORY_TRADE = "TRADE";
    public static final String CATEGORY_SYSTEM = "SYSTEM";
    public static final String CATEGORY_VERIFICATION = "VERIFICATION";
    public static final String CATEGORY_REMINDER = "REMINDER";

    private static final int MAX_PAGE_SIZE = 50;

    private final NotificationFactGateway facts;
    private final TimeProvider time;

    public PlatformNotificationInboxService(NotificationFactGateway facts, TimeProvider time) {
        this.facts = Objects.requireNonNull(facts, "facts");
        this.time = Objects.requireNonNull(time, "time");
    }

    public CursorPage<NotificationFact> page(PublicId recipientId, long tenantId, String category,
                                             boolean unreadOnly, String cursor, int limit) {
        Objects.requireNonNull(recipientId, "recipientId");
        int bounded = Math.min(Math.max(1, limit), MAX_PAGE_SIZE);
        boolean filter = category != null && !category.isBlank();
        int fetchSize = filter ? Math.min(100, Math.max(bounded * 3, bounded)) : bounded;
        CursorPage<NotificationFact> raw = facts.pageInbox(recipientId, tenantId, unreadOnly, cursor, fetchSize);
        if (!filter) {
            return raw;
        }
        List<NotificationFact> matched = raw.items().stream()
                .filter(fact -> category.equals(categoryOf(fact.kind())))
                .toList();
        List<NotificationFact> items = matched.stream().limit(bounded).toList();
        boolean hasMore = raw.hasMore() || matched.size() > bounded;
        String next = !items.isEmpty() && hasMore
                ? items.get(items.size() - 1).id().value()
                : (items.isEmpty() && raw.hasMore() ? raw.nextCursor() : null);
        return new CursorPage<>(items, next, hasMore);
    }

    public long unreadCount(PublicId recipientId, long tenantId) {
        return facts.unreadInboxCount(recipientId, tenantId);
    }

    /**
     * 按类目聚合未读（P2-10）：kind → 类目在应用层派生（与列表同一 {@link #categoryOf} 口径），
     * SQL 只做一次 GROUP BY kind；四个类目恒在，未命中的补 0。
     */
    public java.util.Map<String, Long> unreadCounts(PublicId recipientId, long tenantId) {
        Objects.requireNonNull(recipientId, "recipientId");
        java.util.Map<String, Long> counts = new java.util.LinkedHashMap<>();
        for (String category : List.of(CATEGORY_TRADE, CATEGORY_SYSTEM, CATEGORY_VERIFICATION,
                CATEGORY_REMINDER)) {
            counts.put(category, 0L);
        }
        facts.unreadInboxCountsByKind(recipientId, tenantId)
                .forEach((kind, count) -> counts.merge(categoryOf(kind), count, Long::sum));
        return counts;
    }

    public Optional<NotificationFact> markRead(PublicId notificationId, PublicId recipientId, long tenantId) {
        return facts.markInboxRead(notificationId, recipientId, tenantId, time.now());
    }

    public int markAllRead(PublicId recipientId, long tenantId) {
        return facts.markAllInboxRead(recipientId, tenantId, time.now());
    }

    public int markAllRead(PublicId recipientId, long tenantId, String category) {
        if (!isPlatformCategory(category)) return 0;
        return facts.markAllInboxRead(recipientId, tenantId, time.now(), category);
    }

    public static String categoryOf(String kind) {
        if (kind == null || kind.isBlank()) {
            return CATEGORY_SYSTEM;
        }
        if ("TRADE_ORDER".equals(kind) || kind.startsWith("ERRAND_") || kind.startsWith("errand.")) {
            return CATEGORY_TRADE;
        }
        if ("RIDER_CERT".equals(kind) || kind.contains("VERIFICATION")) {
            return CATEGORY_VERIFICATION;
        }
        if (kind.startsWith("REMINDER") || kind.startsWith("secondhand.sale.")) {
            return CATEGORY_REMINDER;
        }
        return CATEGORY_SYSTEM;
    }

    public static boolean isPlatformCategory(String category) {
        return CATEGORY_TRADE.equals(category) || CATEGORY_SYSTEM.equals(category)
                || CATEGORY_VERIFICATION.equals(category) || CATEGORY_REMINDER.equals(category);
    }

    /** 供测试与调用方判断一条平台事实是否属于某分类。 */
    public static boolean matches(String category, String kind) {
        return category == null || category.isBlank() || category.equals(categoryOf(kind));
    }
}
