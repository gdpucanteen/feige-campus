package com.feige.v2.content.port;

import java.util.List;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.content.domain.MediaRef;
import com.feige.v2.kernel.id.PublicId;

/**
 * 媒体访问端口（媒体上下文由 Task 10 实现）。
 *
 * <p>签名 URL 只在决策放行后签发：把"能否看封面"交给前端判断，等于让被策略隐藏的正文
 * 通过图片重新泄漏。
 */
public interface MediaAccessPort {

    /**
     * 把契约提交的媒体 ID 解析为内容域媒体引用（发布/编辑携带媒体的入口）。
     *
     * <p>逐条校验，任一不过即 {@code VALIDATION_FAILED}（400）：
     * 媒体不存在、不属于 {@code actorId}、未处于可用态（未删除、未隔离、审核已通过）、
     * 不是图片（内容媒体按契约用途固定为 {@code purpose=CONTENT_IMAGE}）；同一批里
     * 重复引用同样拒绝。返回引用按入参顺序排列——顺序就是客户端声明的排版顺序。
     *
     * <p>失败码刻意用 400 而不是 404：媒体 ID 是调用方当次请求体的一部分，
     * "引用了不存在的资源"是请求自身的缺陷。
     */
    List<MediaRef> requireAttachableImages(long tenantId, PublicId actorId, List<PublicId> mediaIds);

    default List<MediaRef> requireForumImages(long tenantId, PublicId actorId, List<PublicId> mediaIds) {
        return requireAttachableImages(tenantId, actorId, mediaIds);
    }

    /**
     * 校验媒体可用并占用配额。
     *
     * @throws com.feige.v2.kernel.error.V2Exception {@code MEDIA_REJECTED} 类型/魔数/归属不符；
     *                                               {@code MEDIA_QUOTA_EXCEEDED} 配额不足
     */
    void requireUsable(long tenantId, PublicId actorId, List<MediaRef> refs);

    /**
     * 释放未发布内容的配额占用（草稿删除/编辑换图时调用）。
     *
     * <p><b>它不是删除级联</b>：配额从未在媒体侧二次记账（{@code media_object} 没有占用列，
     * 上传受理时已按字节判定过），本方法在所有实现里都是安全空操作。把"内容被删除"接到这里
     * 会让换图/草稿删除误杀用户马上要重挂的媒体；删除级联一律走
     * {@link #retireAfterContentDeletion}。
     */
    void release(long tenantId, PublicId actorId, List<MediaRef> refs);

    /**
     * 内容<b>被删除</b>后的媒体退休级联（D5：逻辑删除 + 保留期，不是销毁）。
     *
     * <p>调用时机硬约束：只有内容真的进入 DELETED 才准调，草稿删除与编辑换图都不算——
     * 那时用户还要用这张图。
     *
     * <p>逐条判定"该媒体是否还被任何引用面引用"（其他内容/评论/私信/二手图/履约证据/
     * 资质材料/课件/客服码）。仍有引用即原样保留，不抛错也不谎报；已退休同样静默返回，
     * 因此重复删除同一内容是幂等的。
     *
     * @param contentId 被删除的内容 ID——它自身的那条引用行必须从判据里排除，
     *                  否则"最后一张图"永远退不掉
     */
    void retireAfterContentDeletion(long tenantId, PublicId contentId, List<MediaRef> refs);

    /** 无权时返回空列表：连封面都不出现。 */
    List<SignedMedia> signFor(List<MediaRef> refs, AccessDecision decision);

    /** @param signedUrl 短时效签名地址，由实现方按当前租户与访问者签发 */
    record SignedMedia(MediaRef ref, String signedUrl, long expiresInSeconds) {
    }
}
