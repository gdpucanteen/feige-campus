package com.feige.v2.social.port;

import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 命令幂等端口（社交侧，DB 事实）。
 *
 * <p>与内容侧同一协议：作用域 = 操作者 + 业务动作 + 客户端幂等键。
 * 评论/收藏/私信都靠它防"网络重试产生两条事实"。
 */
public interface IdempotentCommandRepository {

    enum State {
        PROCEED, IN_FLIGHT, REPLAY
    }

    /** 原子占位：实现方必须靠唯一索引而不是"先查后插"。 */
    State start(String scopedKey, PublicId actorId, String action);

    Optional<String> existingResult(String scopedKey);

    void complete(String scopedKey, String resultRef);

    /** 业务失败时释放占位，让客户端可以用同一键安全重试。 */
    void abandon(String scopedKey);

    default void requireProceed(State state) {
        if (state == State.IN_FLIGHT) {
            throw ErrorCode.IDEMPOTENT_REPLAY.of("相同幂等键的请求正在处理中");
        }
    }
}
