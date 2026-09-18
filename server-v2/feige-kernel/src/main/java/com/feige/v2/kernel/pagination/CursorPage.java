package com.feige.v2.kernel.pagination;

import java.util.List;
import java.util.Objects;

/**
 * 游标分页结果。V2 全域禁用 offset 分页，避免深翻页与并发插入造成的重复/漏读。
 *
 * @param items      当前页数据
 * @param nextCursor 下一页游标；无下一页时为 {@code null}
 * @param hasMore    是否还有后续数据
 */
public record CursorPage<T>(List<T> items, String nextCursor, boolean hasMore) {

    public CursorPage {
        items = List.copyOf(Objects.requireNonNull(items, "items"));
    }

    public static <T> CursorPage<T> of(List<T> items, String nextCursor) {
        return new CursorPage<>(items, nextCursor, nextCursor != null);
    }

    public static <T> CursorPage<T> empty() {
        return new CursorPage<>(List.of(), null, false);
    }

    public int size() {
        return items.size();
    }
}
