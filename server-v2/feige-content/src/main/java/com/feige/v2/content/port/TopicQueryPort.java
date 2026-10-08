package com.feige.v2.content.port;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 话题端口（topic / content_topic 表，V1 遗留表结构沿用）。
 *
 * <p>读侧：话题广场分页 + 详情 + 批量取活跃话题。{@code contentCount} 是该话题下
 * 已发布内容的引用数，仅作广场展示，不参与分页排序（排序键固定为 id 倒序 =
 * UUIDv7 时间序倒序，游标即最后一个话题 ID）。
 * <p>写侧（2026-10-06 管理端话题管理）：{@code createIfNew} 幂等建话题——同名 ACTIVE
 * 已存在返回既有行（false），否则落新行（true）。命名归一（trim/≤64）在调用方。
 */
public interface TopicQueryPort {

    CursorPage<TopicSummary> listActive(long tenantId, String cursor, int limit);

    /** @return 话题不存在或非 ACTIVE 时为 empty */
    Optional<TopicSummary> findActive(long tenantId, PublicId topicId);

    /**
     * 批量取活跃话题（读出口回带话题名用）。缺失/停用的话题不出现在结果里——
     * 调用方据此对写路径做存在性校验（差集非空即 400），对读路径静默丢弃死引用。
     */
    List<TopicSummary> findActiveByIds(long tenantId, Collection<PublicId> topicIds);

    /**
     * 幂等创建话题。
     *
     * @return true = 新建；false = 同名 ACTIVE 话题已存在（幂等空操作）
     */
    boolean createIfActiveAbsent(long tenantId, String name);

    /** 按名称取活跃话题（幂等创建后回读用）。 */
    Optional<TopicSummary> findActiveByName(long tenantId, String name);

    /** 话题广场/详情的最小投影。 */
    record TopicSummary(PublicId id, String name, long contentCount, Instant createdAt) {
    }
}
