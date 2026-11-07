package com.feige.v2.social.application;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.UserBlock;
import com.feige.v2.social.port.UserBlockRepository;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.social.application.SocialCommandContext;

/**
 * 用户拉黑用例（V55 私信面 + 论坛审查 P2-10 扩展的评论面）。
 *
 * <p>双向静默：任一方向的拉黑都让双方禁发 DM（守卫见
 * {@code DirectMessageApplicationService} 发送链开头，任何写之前拒绝）；评论面同样双向
 * 静默——被拉黑方不得在对方内容下评论、不得回复对方的评论（守卫见
 * {@code CommentApplicationService} 写链，内容作者面 + 父评论作者面双重判定）。
 * 拉黑幂等（唯一键 + 重复拉黑返回既有关系），解除幂等（关系不存在也是成功语义）。
 * 内容 feed 的互相不可见仍不在建模范围，契约与前端都不得宣称"看不到对方帖子"。
 */
public final class UserBlockApplicationService {

    private final UserBlockRepository blocks;
    private final com.feige.v2.social.port.SocialActorQueryPort actors;
    private final com.feige.v2.kernel.time.TimeProvider time;

    public UserBlockApplicationService(UserBlockRepository blocks,
                                       com.feige.v2.social.port.SocialActorQueryPort actors,
                                       com.feige.v2.kernel.time.TimeProvider time) {
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.actors = Objects.requireNonNull(actors, "actors");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** 拉黑（幂等）：重复拉黑返回既有关系；不能拉黑自己（聚合构造期校验）。 */
    public UserBlock block(SocialCommandContext ctx, PublicId targetId) {
        Objects.requireNonNull(ctx, "ctx");
        Objects.requireNonNull(targetId, "targetId");
        if (ctx.actorId().equals(targetId)) {
            throw ErrorCode.VALIDATION_FAILED.of("不能拉黑自己");
        }
        // 目标必须真实存在（论坛审查 2026-10-12 P3-1）：此前零校验，任意 UUIDv7 都能建关系行并返回 201。
        if (actors.findActor(targetId).isEmpty()) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("用户不存在");
        }
        Optional<UserBlock> existing = blocks.findDirection(ctx.tenantId(), ctx.actorId(), targetId);
        if (existing.isPresent()) {
            return existing.get();
        }
        UserBlock block = UserBlock.create(PublicId.random(), ctx.tenantId(), ctx.actorId(), targetId,
                time.now());
        blocks.insertIfNew(block);
        return block;
    }

    /** 解除拉黑（幂等）：关系不存在同样是成功语义。 */
    public boolean unblock(SocialCommandContext ctx, PublicId targetId) {
        Objects.requireNonNull(ctx, "ctx");
        Objects.requireNonNull(targetId, "targetId");
        return blocks.delete(ctx.tenantId(), ctx.actorId(), targetId);
    }

    /** 我拉黑的人（ID 倒序游标分页）。 */
    public CursorPage<UserBlock> listMine(ViewerAccess viewer, long tenantId, String cursor, int limit) {
        Objects.requireNonNull(viewer, "viewer");
        return blocks.listByBlocker(tenantId, viewer.actorId(), cursor, limit);
    }

    /**
     * DM 发送守卫（双向静默）：任一方向存在拉黑即拒绝，文案区分是谁拉的。
     * 由 {@code DirectMessageApplicationService} 发送链开头调用——任何写之前拒绝。
     */
    public void requireNotBlocked(long tenantId, PublicId senderId, PublicId recipientId) {
        Objects.requireNonNull(senderId, "senderId");
        Objects.requireNonNull(recipientId, "recipientId");
        if (blocks.existsDirection(tenantId, senderId, recipientId)) {
            throw ErrorCode.USER_BLOCKED.of("你已拉黑对方，解除后才能发送私信");
        }
        if (blocks.existsDirection(tenantId, recipientId, senderId)) {
            throw ErrorCode.USER_BLOCKED.of("对方已将你拉黑");
        }
    }

    /** 查询视角：双方之间是否存在任一方向的拉黑（会话页渲染"已拉黑"态用）。 */
    public boolean blockedBetween(long tenantId, PublicId a, PublicId b) {
        return blocks.existsDirection(tenantId, a, b) || blocks.existsDirection(tenantId, b, a);
    }
}
