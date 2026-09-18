package com.feige.v2.social.port;

import java.util.Optional;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.ContentInteractionVerb;

/**
 * 内容访问判定端口（社交侧唯一入口）。
 *
 * <p>feige-social 不得依赖 feige-content 的实现（架构门禁 contextsStayIsolated），
 * 因此这里只声明接口，由 feige-infrastructure 把调用适配到 content 的 {@code ContentAccessPolicy}。
 * 这样"谁能读认证用户内容"这条规则在全系统仍然只有一份实现。
 *
 * <p>实现方约定：拒绝时必须返回 {@link AccessDecision#deny}，其 {@code excerpt} 是占位文案；
 * 任何"返回 null 表示无权"的写法都不被允许（会让调用方自己发明默认放行）。
 */
public interface ContentAccessQueryPort {

    /** 读正文/摘要的判定：详情、评论列表、通知正文、WS 正文共用同一结论。 */
    AccessDecision decideRead(ViewerAccess viewer, PublicId contentId);

    /** 交互动词判定：读不到就不能评论/回复/点赞/收藏/转发/举报。 */
    AccessDecision decideInteract(ViewerAccess viewer, PublicId contentId, ContentInteractionVerb verb);

    /** 内容归属学校：写路径必须落在同一租户，避免跨校刷评论。 */
    Optional<Long> tenantOf(PublicId contentId);

    /** 内容是否已删除：删除后的评论线程不再接受新回复。 */
    boolean deleted(PublicId contentId);

    /** 该学校当前策略版本：由服务端解析，调用方不得从请求参数取。 */
    long policyVersionOf(long tenantId);

    /**
     * 内容作者的真实 ID，仅用于服务端通知路由。
     *
     * <p>它<b>绝不</b>出现在任何视图、事件负载或缓存 key 中：匿名内容的对外标识只能走
     * {@code ContentSummaryQueryPort} 给出的公开别名。
     */
    Optional<PublicId> ownerForNotification(PublicId contentId);

    /** 端口不可用（内容服务降级）时的兜底判定：一律按无权处理，绝不默认放行。 */
    default AccessDecision decideReadSafely(ViewerAccess viewer, PublicId contentId) {
        try {
            return decideRead(viewer, contentId);
        } catch (RuntimeException ex) {
            return AccessDecision.deny(ErrorCode.CONTENT_VISIBILITY_DENIED);
        }
    }
}
