package com.feige.v2.infrastructure.db.social;

import java.util.List;
import java.util.Objects;

import com.feige.v2.content.port.MediaAccessPort;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.CommentMediaPort;

/**
 * 评论配图闸的 jOOQ 适配器：委托内容上下文的 {@link MediaAccessPort#requireAttachableImages}
 * ——评论配图与内容配图是同一套媒体事实（同一 media_object 表、同一归属/AVAILABLE/仅图片判定），
 * 这里只做端口转译，不复制第二份校验。
 *
 * <p>装配跟随内容侧 {@code feige.v2.storage.enabled} 开关：关闭时注入的是拒绝式
 * {@code UnconfiguredMediaAccessAdapter}，携带配图的评论在此如实失败，无配图的评论路径
 * 完全不触碰媒体能力（与内容发布的"没有材料就不要惊动媒体子系统"同规）。
 */
public final class JooqCommentMediaAdapter implements CommentMediaPort {

    private final MediaAccessPort media;

    public JooqCommentMediaAdapter(MediaAccessPort media) {
        this.media = Objects.requireNonNull(media, "media");
    }

    @Override
    public void requireAttachableImages(long tenantId, PublicId actorId, List<PublicId> mediaIds) {
        if (mediaIds == null || mediaIds.isEmpty()) {
            return;
        }
        media.requireAttachableImages(tenantId, actorId, mediaIds);
    }
}
