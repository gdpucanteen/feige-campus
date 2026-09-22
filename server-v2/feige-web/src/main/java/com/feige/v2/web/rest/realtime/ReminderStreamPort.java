package com.feige.v2.web.rest.realtime;

import java.time.Instant;

import com.feige.v2.contracts.tenant.ActiveTenant;

/**
 * 提醒流端口：SSE 交付面（{@link V2RemindStreamController}）与提醒事实之间的缝。
 *
 * <p>职责划分：交付层管连接生命周期、线格式、eventId 去重与心跳；本端口的实现管
 * <b>事件从哪来、按什么顺序回放</b>——{@code reminder.due} 的生产者与 durable 事件序
 * （outbox/事件存储）由事件传输轮装配；{@code lastEventId} 之后的续推回放、
 * 按 {@code recipient}（服务端验签的租户）过滤，都是实现方的硬义务。
 *
 * <p>回放 + 实时两段都必须经过同一个 {@link ReminderListener}：客户端不感知差异，
 * 只按 SSE {@code id:}（eventId）续推与去重。
 */
public interface ReminderStreamPort {

    /**
     * 订阅某收件人的提醒流。
     *
     * @param lastEventId 客户端已消费的最后事件 ID（断线续推锚）；首次连接为 {@code null}
     */
    ReminderSubscription subscribe(ActiveTenant recipient, String lastEventId, ReminderListener listener);

    interface ReminderListener {

        /** 投递一条提醒事件（回放段与实时段共用）。 */
        void onEvent(ReminderStreamEvent event);

        /** 端口侧结束本流（关停/订阅失效/重平衡）：交付层据此干净收流。 */
        void onStreamClosed();
    }

    /** 订阅句柄：交付层在连接关闭/超时/端口收流后关闭它。 */
    interface ReminderSubscription extends AutoCloseable {

        @Override
        void close();
    }

    /**
     * 一条提醒事件。type 限定契约 {@code ReminderStreamEvent.type} 的 reminder 两枚
     * （{@code heartbeat} 由交付层自行生成，不经过端口）。
     */
    record ReminderStreamEvent(String eventId, String type, Instant occurredAt) {

        public ReminderStreamEvent {
            if (eventId == null || eventId.isBlank()) {
                throw new IllegalArgumentException("提醒事件缺少 eventId");
            }
            if (!"reminder.due".equals(type) && !"reminder.cancelled".equals(type)) {
                throw new IllegalArgumentException("非法的提醒事件类型: " + type);
            }
            occurredAt = occurredAt == null ? Instant.now() : occurredAt;
        }
    }
}
