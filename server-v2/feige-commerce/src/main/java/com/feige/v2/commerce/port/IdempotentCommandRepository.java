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
                 Instant claimedAt, Instant completedAt,
                 /** 请求指纹（规范化命令摘要）：重放时与本值比较，不同即为"同键不同体"；NULL = 该写入方尚未接入。 */
                 String requestFingerprint) {

        public Claim {
            scopedKey = Invariant.requireText(scopedKey, ErrorCode.VALIDATION_FAILED, "幂等键不能为空");
            actorId = Objects.requireNonNull(actorId, "actorId");
            action = Invariant.requireText(action, ErrorCode.VALIDATION_FAILED, "幂等记录缺少动作名");
            resultId = Objects.requireNonNull(resultId, "resultId");
            claimedAt = Objects.requireNonNull(claimedAt, "claimedAt");
            if (tenantId <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("幂等记录缺少租户归属");
            }
            requestFingerprint = requestFingerprint == null || requestFingerprint.isBlank()
                    ? null : requestFingerprint;
        }

        /**
         * 兼容构造器：仅供测试与迁移前历史的 NULL 指纹行使用。
         * 生产业务路径必须走带指纹的规范构造器（卡 #4 已收口：18 个调用点全部接入指纹，
         * 2026-11-14 现读数；旧值 15 已过期，度量口径见台账 §123.6）；
         * 新代码用这个构造器会让"同键不同体 409"对该路径失效。
         */
        public Claim(String scopedKey, PublicId actorId, long tenantId, String action, PublicId resultId,
                     Instant claimedAt, Instant completedAt) {
            this(scopedKey, actorId, tenantId, action, resultId, claimedAt, completedAt, null);
        }

        public boolean completed() {
            return completedAt != null;
        }

        public Claim completed(Instant when) {
            return new Claim(scopedKey, actorId, tenantId, action, resultId, claimedAt, when, requestFingerprint);
        }
    }
}
