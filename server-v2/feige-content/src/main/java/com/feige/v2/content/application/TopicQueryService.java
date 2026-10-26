package com.feige.v2.content.application;

import java.util.Objects;
import java.util.function.Supplier;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.content.config.ContentPolicyConfiguration;
import com.feige.v2.content.domain.ContentListQuery;
import com.feige.v2.content.port.TopicQueryPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 话题读用例（2026-10-06 话题系统 v1）：话题广场、话题详情、话题内容流。
 *
 * <p>话题流与 /feed 共用同一份 {@link ContentOutletService} 出口——访问策略、
 * 拉黑后置过滤、游标分页、缓存键全部同口径，这里只多一个"话题必须存在且 ACTIVE"的
 * 404 前置闸（话题维度是路由事实，不是权限判断，因此不进 AccessPolicy）。
 */
public final class TopicQueryService {

    private static final int MAX_PAGE_SIZE = 100;

    private final TopicQueryPort topics;
    private final ContentOutletService outlets;
    private final Supplier<ContentPolicyConfiguration> settings;

    public TopicQueryService(TopicQueryPort topics, ContentOutletService outlets,
                             Supplier<ContentPolicyConfiguration> settings) {
        this.topics = Objects.requireNonNull(topics, "topics");
        this.outlets = Objects.requireNonNull(outlets, "outlets");
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    /** 话题广场：ACTIVE 话题分页，新创建在前；未配置话题数据时自然返回空页。 */
    public CursorPage<TopicQueryPort.TopicSummary> listTopics(long tenantId, String cursor, int limit) {
        return topics.listActive(tenantId, cursor, Math.max(1, Math.min(limit, MAX_PAGE_SIZE)));
    }

    /**
     * 管理端话题创建（2026-10-06 话题管理）：幂等——同名 ACTIVE 话题已存在返回既有行。
     * 命名归一（trim/1~64 字）在此统一，端口实现不做二次校验。
     */
    public TopicCreateResult createTopic(long tenantId, String rawName) {
        String name = rawName == null ? "" : rawName.trim();
        if (name.isEmpty() || name.codePointCount(0, name.length()) > 64) {
            throw ErrorCode.VALIDATION_FAILED.of("话题名必须为 1~64 字");
        }
        boolean created = topics.createIfActiveAbsent(tenantId, name);
        TopicQueryPort.TopicSummary summary = topics.findActiveByName(tenantId, name)
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("话题创建后读回失败: " + name));
        return new TopicCreateResult(summary, created);
    }

    /** 创建回执：created=false = 同名话题已存在（幂等重放）。 */
    public record TopicCreateResult(TopicQueryPort.TopicSummary topic, boolean created) {
    }

    /**
     * 管理端话题改名（2026-10-24 话题治理）：命名归一与创建同源（trim/1~64 字）。
     * 话题不存在或已停用 404；同名 ACTIVE 已存在由端口实现转 409。
     */
    public TopicQueryPort.TopicSummary renameTopic(long tenantId, PublicId topicId, String rawName) {
        String name = rawName == null ? "" : rawName.trim();
        if (name.isEmpty() || name.codePointCount(0, name.length()) > 64) {
            throw ErrorCode.VALIDATION_FAILED.of("话题名必须为 1~64 字");
        }
        if (topics.findActiveByName(tenantId, name)
                .map(existing -> existing.id().equals(topicId))
                .orElse(false)) {
            // 改成自己的现名：幂等空操作，直接返回，不惊动唯一键。
            return topics.findActive(tenantId, topicId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("话题不存在: " + topicId.value()));
        }
        return topics.renameActive(tenantId, topicId, name)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("话题不存在: " + topicId.value()));
    }

    /**
     * 管理端话题停用（软删除）：置 ARCHIVED 后全部读路径立即不可见（广场/详情 404/发布可选集）。
     * 幂等：重复停用返回 false，调用方按"已是停用状态"回告。
     */
    public boolean archiveTopic(long tenantId, PublicId topicId) {
        return topics.archiveActive(tenantId, Objects.requireNonNull(topicId, "topicId"));
    }

    /** 话题详情：不存在或非 ACTIVE 统一 404，不区分两种缺失。 */
    public TopicQueryPort.TopicSummary topicDetail(long tenantId, PublicId topicId) {
        return topics.findActive(tenantId, Objects.requireNonNull(topicId, "topicId"))
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("话题不存在: " + topicId.value()));
    }

    /** 话题内容流：先过 404 闸，再走与 feed 完全相同的列表出口（含拉黑后置过滤）。 */
    public CursorPage<ContentListItem> topicFeed(ViewerAccess viewer, long tenantId, PublicId topicId,
                                                 String cursor, int limit) {
        topicDetail(tenantId, topicId);
        return outlets.list(viewer, ContentListQuery.topic(tenantId, topicId, cursor,
                settings.get().clampPageSize(limit)));
    }
}
