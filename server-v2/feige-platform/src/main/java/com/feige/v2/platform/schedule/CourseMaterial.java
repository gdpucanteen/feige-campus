package com.feige.v2.platform.schedule;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code course_material} 行（V7）：课程资料**只是对媒体对象的引用**。
 *
 * <p>列对应：{@code id / tenant_id / course_id / media_id / uploader_id / title / created_at}。
 *
 * <p>资料不复制字节、也不自持可用性判定：能不能读由 {@code media_object} 的审核状态与
 * 挂载内容的访问策略决定（见媒体与搜索模块），因此本类型只保存 {@code mediaId}。
 */
public record CourseMaterial(
        PublicId id,
        long tenantId,
        PublicId courseId,
        PublicId mediaId,
        PublicId uploaderId,
        String title,
        Instant createdAt) {

    public CourseMaterial {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(courseId, "courseId");
        Objects.requireNonNull(mediaId, "mediaId");
        Objects.requireNonNull(uploaderId, "uploaderId");
        if (title == null || title.isBlank() || title.length() > 200) {
            throw new IllegalArgumentException("资料标题缺失或超过 200 字符");
        }
    }
}
