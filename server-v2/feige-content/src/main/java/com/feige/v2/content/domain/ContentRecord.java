package com.feige.v2.content.domain;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 内容的持久化形态（聚合与存储之间的唯一搬运结构）。
 *
 * <p>不变式在此集中校验：可见性快照必须指向同一条内容、同一所学校，
 * 否则历史数据错位会让策略用错学校的闸门。跨租户装配错误必须在构造期炸掉。
 */
public record ContentRecord(
        PublicId id,
        long tenantId,
        PublicId authorId,
        ContentType type,
        PublicId boardId,
        Set<PublicId> topicIds,
        List<MediaRef> media,
        String body,
        PublicId repostOf,
        String repostNote,
        LostAndFoundInfo lostAndFound,
        ContentVisibilitySnapshot visibility,
        ContentStatus status,
        ReviewRecord review,
        long revision,
        boolean pinned,
        boolean collapsed,
        Instant createdAt,
        Instant updatedAt,
        Instant publishedAt,
        Instant submittedAt,
        Instant deletedAt,
        PublicId deletedBy,
        long lockVersion) {

    public ContentRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(authorId, "authorId");
        Objects.requireNonNull(visibility, "visibility");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        topicIds = topicIds == null ? Set.of() : Set.copyOf(new LinkedHashSet<>(topicIds));
        media = media == null ? List.of() : List.copyOf(media);
        if (!id.equals(visibility.contentId())) {
            throw ErrorCode.VALIDATION_FAILED.of("可见性快照与内容 ID 不一致: " + id);
        }
        if (visibility.contentSchoolId() != tenantId) {
            throw ErrorCode.TENANT_MISMATCH.of("可见性快照学校 " + visibility.contentSchoolId()
                    + " 与内容学校 " + tenantId + " 不一致");
        }
        if (revision < 1 || lockVersion < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("版本号必须 >= 1");
        }
        if (status.deleted() && deletedAt == null) {
            throw ErrorCode.VALIDATION_FAILED.of("删除状态必须记录删除时间");
        }
        if (status.published() && publishedAt == null) {
            throw ErrorCode.VALIDATION_FAILED.of("已发布状态必须记录发布时间");
        }
        if (type.requiresSourceContent() != (repostOf != null)) {
            throw ErrorCode.VALIDATION_FAILED.of("转发引用与内容类型不匹配");
        }
        if (body == null) {
            throw ErrorCode.VALIDATION_FAILED.of("正文列不得为空（草稿写空串）");
        }
    }
}
