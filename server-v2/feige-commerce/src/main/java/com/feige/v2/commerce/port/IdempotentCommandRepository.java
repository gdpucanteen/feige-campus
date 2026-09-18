package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 命令幂等与事件 Inbox 端口。
 *
 * <p>规则（附录 A）：幂等事实必须落 MySQL，Redis 只做热点加速；"已处理"记录必须携带首次结果，
 * 重放请求返回同一结果而不是重复执行。事件消费以 {@code eventId} 为唯一键，
 * 禁止从业务字段拼接消息 ID（那样两条不同事件可能撞键）。
 */
public interface IdempotentCommandRepository {

    Optional<Claim> lookup(String scopedKey);

    /** 抢占执行权：{@code false} 表示已有同名在执行或已完成，调用方必须走重放分支。 */
    boolean tryClaim(Claim claim);

    /** 标记完成并固化结果 ID，之后的重放直接返回该结果。 */
    void complete(String scopedKey, PublicId resultId, Instant completedAt);

    /** 执行失败时释放，允许同一幂等键重试（与 complete 互斥）。 */
    void abandon(String scopedKey);

    /**
     * @param resultId 预生成的聚合 ID：抢占成功即可对外返回，崩溃后重放仍指向同一条记录
     */
    record Claim(String scopedKey, PublicId actorId, long tenantId, String action, PublicId resultId,
                 Instant claimedAt, Instant completedAt) {

        public Claim {
            scopedKey = Invariant.requireText(scopedKey, ErrorCode.VALIDATION_FAILED, "幂等键不能为空");
            actorId = Objects.requireNonNull(actorId, "actorId");
            action = Invariant.requireText(action, ErrorCode.VALIDATION_FAILED, "幂等记录缺少动作名");
            resultId = Objects.requireNonNull(resultId, "resultId");
            claimedAt = Objects.requireNonNull(claimedAt, "claimedAt");
            if (tenantId <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("幂等记录缺少租户归属");
            }
        }

        public boolean completed() {
            return completedAt != null;
        }

        public Claim completed(Instant when) {
            return new Claim(scopedKey, actorId, tenantId, action, resultId, claimedAt, when);
        }
    }
}
