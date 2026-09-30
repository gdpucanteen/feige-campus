package com.feige.v2.content.port;

import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 命令幂等端口（DB 事实，非 Redis）。
 *
 * <p>作用域 = 操作者 + 业务动作 + 客户端幂等键，见 {@code IdempotencyKey#scopedTo}。
 * 流程：{@link #start} 占位（唯一索引兜底并发）→ 执行业务 → {@link #complete} 写入结果引用；
 * 重放时 {@link #existingResult} 返回首次结果，绝不重复创建内容。
 */
public interface IdempotentCommandRepository {

    enum State {
        /** 首次执行 */
        PROCEED,
        /** 同一键已在执行中：客户端应按可重试错误退避 */
        IN_FLIGHT,
        /** 同一键已完成 */
        REPLAY
    }

    /** 原子占位。实现方必须靠唯一索引而不是"先查后插"。 */
    State start(String scopedKey, PublicId actorId, String action);

    Optional<String> existingResult(String scopedKey);

    void complete(String scopedKey, String resultRef);

    /** 业务失败时释放占位，允许客户端用同一键安全重试。 */
    void abandon(String scopedKey);

    /**
     * 回收到点的占位行（{@code expires_at < now}），返回清理行数。
     * 由 bootstrap 的定时任务驱动（论坛 P1-14：此前保留期只写不回收，表按写操作量无界增长）。
     * 保留期内的行绝不动——重放窗口必须完整覆盖运维承诺。
     */
    int purgeExpired(java.time.Instant now);

    default void requireProceed(State state) {
        if (state == State.IN_FLIGHT) {
            throw ErrorCode.IDEMPOTENT_REPLAY.of("相同幂等键的请求正在处理中");
        }
    }
}
