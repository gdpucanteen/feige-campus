package com.feige.v2.platform.port;

import com.feige.v2.platform.event.InboxConsumerTemplate;

/**
 * 死信重驱端口（infrastructure/rabbit 实现）：把 broker DLQ 里与 {@code eventId} 匹配的
 * 原始消息重新发布回工作队列。
 *
 * <p><b>只有重投进 DLQ 的消息可被重驱</b>——即 RETRY 耗尽经 broker x-death 进死信队列的那类
 * （delivery-limit 兜底）。不可重试失败（VALIDATION_FAILED 等）在消费侧被直接 ACK，
 * broker 里没有原件可取，死信表里也只有 payload 哈希——这类死信的重放只能走"上游修复后
 * 重新生产"，不归本端口。
 *
 * <p>重投时必须剥掉 {@code x-death} 头：带着它重发布会让 quorum 队列把这条消息当作
 * "又一次死信履历"，delivery-limit 的剩余次数被历史消耗污染。其余头（事件四元组、租户、
 * 载荷哈希、密文负载字节）原样保留——消费侧靠它们验签解码。
 */
public interface DeadLetterRedrive {

    /**
     * @param scanLimit 单次最多扫描的 DLQ 深度（头消息不匹配时逐条放回继续找，防止 DLQ 很深时无限扫）
     * @return 命中并重投的条数（0 或 1；同 eventId 理论上在 DLQ 至多一条）
     * @throws InboxConsumerTemplate 不涉及；传输失败抛 {@link EventTransport.TransportException}
     *    （retryable=true 表示 DLQ/队列连接抖动，可原样重试）
     */
    int requeue(String deadLetterQueue, String workQueue, String eventId, int scanLimit)
            throws EventTransport.TransportException;
}
