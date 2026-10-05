package com.feige.v2.content.port;

import java.time.Instant;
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

    /** 话题广场/详情的最小投影。 */
    record TopicSummary(PublicId id, String name, long contentCount, Instant createdAt) {
    }
}
