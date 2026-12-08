package com.feige.v2.social.port;

import java.util.Objects;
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

    /** 只供授权比较；租户来自可信上下文，不得把结果作为公开视图字段。 */
    default Optional<PublicId> authorOf(long tenantId, PublicId contentId) {
        if (tenantOf(contentId).filter(id -> id == tenantId).isEmpty()) return Optional.empty();
        return ownerForNotification(contentId);
    }

    /**
     * 评论 persona 解析用的内容行事实（V138，执行文档 §4.3）：匿名评论写路径按它判定
     * "楼主评论自己的匿名帖 → 复用帖主 persona"并把帖主 alias 并入占用冲突集。
     *
     * <p>仅在匿名评论写路径调用（非匿名零开销）；行不存在时 absent（由调用方转 404）。
     *
     * @param authorId         内容作者真实 ID（仅服务端判定用，与 {@link #ownerForNotification} 同保密口径）
     * @param contentAnonymous 该内容是否匿名发布
     * @param contentPersona   帖主匿名 persona：匿名且可得时给出（存量行走 pseudonymId 派生兜底）
     */
    Optional<ContentPersonaFact> personaFactOf(PublicId contentId);

    /** 内容行的匿名事实快照（{@link #personaFactOf} 的返回形状）。 */
    record ContentPersonaFact(PublicId authorId, boolean contentAnonymous,
                              Optional<com.feige.v2.kernel.anon.AnonymousPersona> contentPersona) {

        public ContentPersonaFact {
            Objects.requireNonNull(authorId, "authorId");
            contentPersona = contentPersona == null ? Optional.empty() : contentPersona;
        }
    }

    /**
     * 内容行的治理事实（W2-I-P1-002 申诉受理用）：作者判定（仅本人可申诉）与
     * 可申诉状态判定（hidden = state 是 HIDDEN；collapsed = V12 折叠列）。
     * DELETED 是终态（状态机无出边，作者重发即可），不进申诉域——如实 absent 由调用方转 400。
     *
     * <p>仅在申诉提交路径调用；行不存在时 absent（调用方转 404，不给存在性预言机）。
     * default absent = 未实现该能力的替身（既有测试切片）按"目标不存在"收口，申诉在受理前即拒。
     */
    default Optional<ContentGovernanceFact> governanceFactOf(PublicId contentId) {
        return Optional.empty();
    }

    /** 内容行的治理事实快照（{@link #governanceFactOf} 的返回形状）。 */
    record ContentGovernanceFact(PublicId authorId, boolean hidden, boolean collapsed) {

        public ContentGovernanceFact {
            Objects.requireNonNull(authorId, "authorId");
        }
    }

    /** 端口不可用（内容服务降级）时的兜底判定：一律按无权处理，绝不默认放行。 */
    default AccessDecision decideReadSafely(ViewerAccess viewer, PublicId contentId) {
        try {
            return decideRead(viewer, contentId);
        } catch (RuntimeException ex) {
            return AccessDecision.deny(ErrorCode.CONTENT_VISIBILITY_DENIED);
        }
    }
}
