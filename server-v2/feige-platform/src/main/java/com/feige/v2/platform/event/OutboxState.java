package com.feige.v2.platform.event;

/** Outbox 投递状态机。非法迁移一律抛错，避免"状态被就地改写"导致重放语义丢失。 */
public enum OutboxState {

    /** 等待投递（含退避后重试）。 */
    PENDING,
    /** 已被某个 worker 用租约抢占，正在投递。 */
    PUBLISHING,
    PUBLISHED,
    FAILED,
    /** 超过最大重试次数，进入死信，必须人工按 eventId 重放。 */
    DEAD;

    public boolean terminal() {
        return this == PUBLISHED || this == DEAD;
    }

    public boolean claimable() {
        return this == PENDING || this == FAILED;
    }
}
