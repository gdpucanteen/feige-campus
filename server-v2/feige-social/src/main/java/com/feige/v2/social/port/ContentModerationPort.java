package com.feige.v2.social.port;

import com.feige.v2.kernel.id.PublicId;

/**
 * 内容治理动作端口（举报联动折叠内容等）。
 *
 * <p>社交侧不能直接改内容状态（跨上下文只经端口/事件），这里声明"请求内容侧执行治理动作"。
 * 实现方必须保证：<b>幂等</b>（同一 reportId 重复请求只生效一次）且<b>落审计</b>（记录触发举报与理由）。
 *
 * <p>待 Task 6 的 durable command 通道上线后，本端口应由
 * {@code CONTENT_MODERATION_REQUESTED} 事件替代（该事件类型尚未登记在 EventKind）。
 */
public interface ContentModerationPort {

    /** @return 是否真正改变了内容状态；false 表示已折叠或内容不存在 */
    boolean requestCollapse(PublicId contentId, PublicId reportId, PublicId actorId, String reason);

    boolean requestHide(PublicId contentId, PublicId reportId, PublicId actorId, String reason);

    /** 折叠撤销：只在同一举报链路内允许，避免"举报人自己解除折叠"。 */
    boolean requestExpand(PublicId contentId, PublicId reportId, PublicId actorId, String reason);
}
