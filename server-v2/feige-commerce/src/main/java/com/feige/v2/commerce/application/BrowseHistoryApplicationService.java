package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.port.BrowseHistoryRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 浏览足迹用例（V117，P2-2）。
 *
 * <p>足迹在商品详情读取后由控制器触发（read-side side effect）：
 * 失败静默吞掉——足迹是展示口径，绝不能因为写失败让详情读 500。
 */
public final class BrowseHistoryApplicationService {

    private final BrowseHistoryRepository history;
    private final TimeProvider time;

    public BrowseHistoryApplicationService(BrowseHistoryRepository history, TimeProvider time) {
        this.history = Objects.requireNonNull(history, "history");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** 记录一次浏览（详情读取后调用）。失败静默。 */
    public void record(ActiveTenant actor, PublicId listingId) {
        try {
            history.record(actor.tenantId(), actor.actorId(), listingId, time.now());
        } catch (RuntimeException ignored) {
            // 足迹写失败不影响详情读取
        }
    }

    /** 我的足迹分页（按 last_at 倒序）。 */
    public CursorPage<HistoryItem> myHistory(ActiveTenant actor, String cursor, int limit) {
        CursorPage<BrowseHistoryRepository.Record> page =
                history.pageByUser(actor.actorId(), actor.tenantId(), cursor, limit);
        List<HistoryItem> items = page.items().stream()
                .map(row -> new HistoryItem(row.listingId().value(), row.firstAt(), row.lastAt()))
                .toList();
        return new CursorPage<>(items, page.nextCursor(), page.hasMore());
    }

    /** 清空我的足迹。 */
    public int clearAll(ActiveTenant actor) {
        return history.clearAll(actor.actorId(), actor.tenantId());
    }

    /** 删除单条足迹（按 listingId）。幂等：行不存在同样成功，返回是否确有行被删。 */
    public boolean remove(ActiveTenant actor, PublicId listingId) {
        Objects.requireNonNull(listingId, "listingId");
        return history.remove(actor.tenantId(), actor.actorId(), listingId);
    }

    public record HistoryItem(String listingId, Instant firstAt, Instant lastAt) {
    }
}
