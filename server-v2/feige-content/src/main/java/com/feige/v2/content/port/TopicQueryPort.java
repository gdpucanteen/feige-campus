package com.feige.v2.content.port;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 话题读端口（topic / content_topic 表，V1 遗留表结构沿用）。
 *
 * <p>只读：话题由管理侧维护，客户端与应用服务都没有创建入口。
 * {@code contentCount} 是该话题下已发布内容的引用数，仅作广场展示，
 * 不参与分页排序（排序键固定为 id 倒序 = UUIDv7 时间序倒序，游标即最后一个话题 ID）。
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

    /** 话题广场/详情的最小投影。 */
    record TopicSummary(PublicId id, String name, long contentCount, Instant createdAt) {
    }
}
