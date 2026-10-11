package com.feige.v2.social.application;

import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.UserRestrict;
import com.feige.v2.social.port.UserRestrictRepository;

/**
 * 用户限制用例（DM 作用域 v1，V68；Threads restrict 同型的收件方向过滤）。
 *
 * <p>限制/解除幂等（唯一键 + 状态设置范式），执行点有三处、全部静默单向：
 * <ol>
 *   <li>{@code JooqConversationRepository} 列表过滤：被限制方的会话不进我的收件箱
 *       （落请求视角，EXISTS 子查询即时判定，不复制关系事实）；</li>
 *   <li>{@code DirectMessageApplicationService} 自动接受：被限制方发的消息不再触发
 *       "回复即接受"；</li>
 *   <li>同发送链的 DM 通知：被限制方的消息不再产生推送通知。</li>
 * </ol>
 * 对方全程无感知。站内全域效果（评论审批、提及拒绝）不在本批建模，契约与前端不得宣称。
 */
public final class UserRestrictApplicationService {

    private final UserRestrictRepository restricts;
    private final com.feige.v2.social.port.SocialActorQueryPort actors;
    private final com.feige.v2.kernel.time.TimeProvider time;

    public UserRestrictApplicationService(UserRestrictRepository restricts,
                                          com.feige.v2.social.port.SocialActorQueryPort actors,
                                          com.feige.v2.kernel.time.TimeProvider time) {
        this.restricts = Objects.requireNonNull(restricts, "restricts");
        this.actors = Objects.requireNonNull(actors, "actors");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** 限制（幂等）：重复限制返回既有关系；不能限制自己（聚合构造期校验）。 */
    public UserRestrict restrict(SocialCommandContext ctx, PublicId targetId) {
        Objects.requireNonNull(ctx, "ctx");
        Objects.requireNonNull(targetId, "targetId");
        if (ctx.actorId().equals(targetId)) {
            throw ErrorCode.VALIDATION_FAILED.of("不能限制自己");
        }
        // 目标必须真实存在（论坛审查 2026-10-12 P3-1）：此前零校验，任意 UUIDv7 都能建关系行并返回 201。
        if (actors.findActor(targetId).isEmpty()) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("用户不存在");
        }
        Optional<UserRestrict> existing = restricts.findDirection(ctx.tenantId(), ctx.actorId(), targetId);
        if (existing.isPresent()) {
            return existing.get();
        }
        UserRestrict restrict = UserRestrict.create(PublicId.random(), ctx.tenantId(), ctx.actorId(), targetId,
                time.now());
        restricts.insertIfNew(restrict);
        return restrict;
    }

    /** 解除限制（幂等）：关系不存在同样是成功语义。 */
    public boolean unrestrict(SocialCommandContext ctx, PublicId targetId) {
        Objects.requireNonNull(ctx, "ctx");
        Objects.requireNonNull(targetId, "targetId");
        return restricts.delete(ctx.tenantId(), ctx.actorId(), targetId);
    }

    /** 我限制的人（ID 倒序游标分页）。 */
    public CursorPage<UserRestrict> listMine(ViewerAccess viewer, long tenantId, String cursor, int limit) {
        Objects.requireNonNull(viewer, "viewer");
        return restricts.listByRestrictor(tenantId, viewer.actorId(), cursor, limit);
    }

    /** restrictor 是否限制了 restricted（发送链静默闸：通知与自动接受都查这个方向）。 */
    public boolean restrictedBy(long tenantId, PublicId restrictorId, PublicId restrictedId) {
        return restricts.existsDirection(tenantId, restrictorId, restrictedId);
    }

    /** 我限制的人的全量 ID 集（会话列表 scope 过滤参数，短清单口径）。 */
    public java.util.Set<PublicId> restrictedPeerIdsOf(ViewerAccess viewer, long tenantId) {
        return restricts.restrictedIdsOf(tenantId, viewer.actorId());
    }
}
