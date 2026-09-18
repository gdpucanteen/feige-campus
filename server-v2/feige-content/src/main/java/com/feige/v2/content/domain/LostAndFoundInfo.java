package com.feige.v2.content.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 失物招领专属事实。放在值对象里而不是散落在正文文本中，是因为"是否已归还"
 * 是可被双方确认的状态事实，需要独立于正文编辑历史演进。
 */
public record LostAndFoundInfo(Orientation orientation, String itemCategory, String description,
                               PublicId locationBoardId, Instant occurredAt,
                               boolean resolved, PublicId resolvedBy, Instant resolvedAt) {

    public enum Orientation {
        LOST, FOUND
    }

    public LostAndFoundInfo {
        Objects.requireNonNull(orientation, "orientation");
        if (itemCategory == null || itemCategory.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("失物招领必须声明物品类别");
        }
        if (description == null || description.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("失物招领必须声明物品描述");
        }
        Objects.requireNonNull(occurredAt, "occurredAt");
        if (resolved && (resolvedBy == null || resolvedAt == null)) {
            throw ErrorCode.VALIDATION_FAILED.of("标记归还必须同时记录处理人与时间");
        }
    }

    /** 只有内容作者或版主可以把条目改为已归还；时间由 TimeProvider 提供。 */
    public LostAndFoundInfo markResolved(PublicId resolverId, Instant at) {
        if (resolved) {
            throw ErrorCode.CONFLICT.of("该失物招领已标记归还");
        }
        return new LostAndFoundInfo(orientation, itemCategory, description, locationBoardId, occurredAt,
                true, resolverId, at);
    }
}
