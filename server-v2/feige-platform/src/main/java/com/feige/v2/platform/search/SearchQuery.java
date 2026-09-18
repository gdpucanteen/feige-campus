package com.feige.v2.platform.search;

import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.PolicyFilter;

/**
 * 检索查询：策略条件与关键词**同生**，不存在"无策略条件的查询"构造入口。
 *
 * <p>这是 Task 10 "查询先构造 policy filter，不允许先全量召回再靠前端过滤" 的类型化表达：
 * adapter 只能拿到本对象，因此拿不到"未过滤的原始召回"，也就无法事后筛。
 *
 * @param cursor 游标（{@code content_id} 时间序），空表示首页
 */
public record SearchQuery(String keyword, PolicyFilter filter, int limit, PublicId cursor, Sort sort) {

    public enum Sort {
        /** 相关性优先 */
        RELEVANCE,
        /** 发布时间倒序 */
        NEWEST,
        /** 热度（engagement_score） */
        HOT
    }

    public SearchQuery {
        Objects.requireNonNull(filter, "filter");
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("检索分页大小必须在 1~100，实际 " + limit);
        }
        sort = sort == null ? Sort.RELEVANCE : sort;
    }

    public static SearchQuery of(String keyword, PolicyFilter filter, int limit) {
        return new SearchQuery(keyword, filter, limit, null, Sort.RELEVANCE);
    }

    public SearchQuery after(PublicId cursor) {
        return new SearchQuery(keyword, filter, limit, cursor, sort);
    }
}
