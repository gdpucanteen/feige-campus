package com.feige.v2.social.port;

import java.util.List;

import com.feige.v2.kernel.id.PublicId;

/**
 * 评论配图闸（防腐端口）：评论聚合持久化媒体引用，但"这个媒体能不能挂"的裁决权
 * 留在媒体子系统——存在、归属当前作者、状态 AVAILABLE（审核通过、未隔离、未删除）、
 * 仅图片、去重、≤9，与内容媒体完全同一套口径（委托内容上下文的 {@code MediaAccessPort}）。
 *
 * <p>对象存储未装配时实现方必须拒绝式抛错（不得静默丢弃引用：用户以为图发上去了，
 * 审核看到的是无图评论，这类错只在纠纷里暴露）。
 */
public interface CommentMediaPort {

    /** 校验并放行一批评论配图；任一不成立抛 400（引用他人/不存在媒体/超限/重复）。 */
    void requireAttachableImages(long tenantId, PublicId actorId, List<PublicId> mediaIds);
}
