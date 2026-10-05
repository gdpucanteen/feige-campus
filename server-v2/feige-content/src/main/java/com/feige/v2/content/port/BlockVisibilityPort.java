package com.feige.v2.content.port;

import java.util.Collection;
import java.util.Set;

import com.feige.v2.kernel.id.PublicId;

/**
 * 内容列表出口的拉黑可见性端口（V55 后置过滤，user_block 表）。
 *
 * <p>与 {@code AccessPolicy} 的关系：拉黑是<b>用户偏好</b>不是内容安全策略——
 * 被拉黑作者的帖子在列表出口不再展示，但直链详情仍按正常访问策略判定，
 * 因此过滤放在出口层（post-policy），不进 AccessPolicy 单一规则源。
 *
 * <p>双向语义与 DM 拉黑一致：blocker→blocked 或 blocked→blocker 任一方向成立，
 * 两人互相都看不到对方帖子（对标 Threads）。
 */
public interface BlockVisibilityPort {

    /**
     * @param authorIds 候选作者去重集合
     * @return 其中与 viewer 存在任一方向拉黑关系的作者 ID 子集
     */
    Set<PublicId> blockedAuthorIds(long tenantId, PublicId viewerId, Collection<PublicId> authorIds);
}
