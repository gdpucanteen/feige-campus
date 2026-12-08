package com.feige.v2.social.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.Reaction;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.domain.ReactionTargetType;

/**
 * 反应仓储端口。
 *
 * <p>{@link #insertIfNew} 依赖 (actor_id, target_type, target_id, kind, active) 部分唯一索引：
 * 并发重复点赞只会有一条生效，第二次返回已存在的事实，应用层据此不再累加计数。
 * 这是"计数不重复"的唯一真源，不能靠先查后插。
 */
public interface ReactionRepository {

    /** @return empty 表示该 (actor,target,kind) 已有生效事实（幂等重放） */
    Optional<Reaction> insertIfNew(Reaction reaction);

    Optional<Reaction> findByTargetAndActor(PublicId targetId, ReactionTargetType targetType, PublicId actorId,
                                           ReactionKind kind);

    /**
     * 收藏事实回读（调用方已知收藏夹）：与 {@link #findByTargetAndActor} 同一行事实，
     * 但 FAVORITE 的收藏夹归属由调用方给定，不靠 favorite_item 子查询反推。
     *
     * <p>为什么必须有这个方法：content_reaction 不持久化收藏夹，通用回读只能用
     * "条目表反查"恢复归属，而条目表只登记 CONTENT 目标——收藏评论的通用回读恒拿
     * null，撞上"FAVORITE 必须带收藏夹"聚合不变量，整笔收藏事务回滚。收藏动作的
     * 发起方必然知道夹，回读时把已知事实传进来即可，不必为评论扩张条目表。
     */
    Optional<Reaction> findByTargetAndActorInFolder(PublicId targetId, ReactionTargetType targetType,
                                                    PublicId actorId, ReactionKind kind, PublicId folderId);

    List<Reaction> activeBy(PublicId actorId, long tenantId, ReactionKind kind, int limit);

    /** 由事实表推导，Redis 只做加速。 */
    long tally(PublicId targetId, ReactionTargetType targetType, ReactionKind kind);

    /** 所有公开档位一次租户限定聚合；不得靠多个 tally 读请求循环构造计数。 */
    default long publicCount(long tenantId, PublicId targetId, ReactionTargetType targetType) {
        long total = 0;
        for (ReactionKind kind : ReactionKind.values()) if (kind.publicCountable()) total += tally(targetId, targetType, kind);
        return total;
    }

    /** 撤销：把生效事实标记为失效并追加一条 revoked 事实；返回 false 表示本来就没有生效记录。 */
    boolean revoke(PublicId targetId, ReactionTargetType targetType, PublicId actorId, ReactionKind kind,
                   Reaction revoked);

    boolean existsInFolder(PublicId folderId, PublicId targetId, ReactionTargetType targetType, PublicId actorId);

    CursorPage<Reaction> pageOfFolder(PublicId folderId, PublicId actorId, String cursor, int limit);

    /**
     * 目标的生效表态事实流（互动明细读端，论坛批次）：按 {@code (created_at, account_id, kind)}
     * 倒序复合 keyset，游标格式 {@code epochMicros:actorId:kind}，对客户端不透明。
     * {@code kind == null} 表示不分档全量；只有 {@code revoked_at IS NULL} 的生效事实入流。
     */
    CursorPage<Reaction> pageOfTarget(PublicId targetId, ReactionTargetType targetType, ReactionKind kind,
                                      String cursor, int limit);

    /**
     * 按事实 ID 定位<b>本人当前生效</b>的反应（契约 {@code DELETE /api/v2/reactions/{id}} 的入口）。
     *
     * <p>默认实现按 kind 逐档扫描 {@link #activeBy}：语义正确但每次撤回都全档扫一遍，
     * 生产 Jooq 适配器应当用 {@code id = ? AND actor_id = ? AND active} 主键直查覆盖本实现。
     * 撤回是低频动作，扫描闭包先让 REST 交付面成立，性能优化留给仓储层。
     */
    default Optional<Reaction> findActiveById(PublicId actorId, long tenantId, PublicId reactionId) {
        for (ReactionKind kind : ReactionKind.values()) {
            List<Reaction> actives = activeBy(actorId, tenantId, kind, 1_000);
            for (Reaction reaction : actives) {
                if (reaction.active() && reaction.reactionId().equals(reactionId)) {
                    return Optional.of(reaction);
                }
            }
        }
        return Optional.empty();
    }
}
