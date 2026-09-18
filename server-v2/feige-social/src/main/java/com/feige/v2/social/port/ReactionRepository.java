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
}
