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

    List<Reaction> activeBy(PublicId actorId, long tenantId, ReactionKind kind, int limit);

    /** 由事实表推导，Redis 只做加速。 */
    long tally(PublicId targetId, ReactionTargetType targetType, ReactionKind kind);

    /** 撤销：把生效事实标记为失效并追加一条 revoked 事实；返回 false 表示本来就没有生效记录。 */
    boolean revoke(PublicId targetId, ReactionTargetType targetType, PublicId actorId, ReactionKind kind,
                   Reaction revoked);

    boolean existsInFolder(PublicId folderId, PublicId targetId, ReactionTargetType targetType, PublicId actorId);

    CursorPage<Reaction> pageOfFolder(PublicId folderId, PublicId actorId, String cursor, int limit);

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
