package com.feige.v2.platform.event;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.DeadLetterRedrive;
import com.feige.v2.platform.port.DeadLetterRepository;
import com.feige.v2.platform.port.EventTransport;
import com.feige.v2.platform.port.InboxRepository;

/**
 * 死信重放应用服务（HANDOFF §24 W5-4）：DLQ 死信 → 人工授权 → 重驱 → 确认收敛的全流程编排。
 *
 * <p>状态机（{@link DeadLetterEntry}）：{@code OPEN --授权重放--> REPLAYING --消费成功确认--> RESOLVED}；
 * 重驱未成行（DLQ 找不到原消息 / 传输异常）时回退 OPEN，授权记录随之清除、可再次授权。
 *
 * <p><b>职责边界</b>：
 * <ul>
 *   <li>授权判定在领域聚合（{@code requestReplay}）：资金/交易类事件 {@code approverId} 必填，
 *       授权人记入 {@code replayed_by} 审计列；</li>
 *   <li>重驱走 broker DLQ（{@link DeadLetterRedrive}）——死信表里只有载荷哈希，重放的事实源
 *       只能是 broker 保留的原件；不可重试失败（VALIDATION_FAILED 类）被 ACK 时 broker 里
 *       没有原件，本服务找不到时会如实回退 OPEN，这类死信的正确出路是上游修复后重新生产；</li>
 *   <li>重驱成功后把 Inbox 行重置回 RECEIVED（{@link InboxRepository#resetForReplay}）——
 *       否则重投的消息一进来就再次命中 attempts≥max 判死信，重放永远空转；</li>
 *   <li>行保持 REPLAYING 直到 {@link #confirmResolved}——重放是否真正收敛由重投后的
 *       消费结果决定，不在授权时刻假装成功。</li>
 * </ul>
 *
 * <p>队列定位：由 {@code eventType} 反查 {@link EventKind}（必须唯一命中——同型多版本时
 * 拒绝猜测目标队列，宁可不重放）。
 */
public final class DeadLetterReplayService {

    /** 单次重驱在 DLQ 里最多扫描的深度。 */
    private static final int DEFAULT_SCAN_LIMIT = 200;

    private final DeadLetterRepository deadLetters;
    private final InboxRepository inbox;
    private final DeadLetterRedrive redrive;
    private final TimeProvider time;

    public DeadLetterReplayService(DeadLetterRepository deadLetters, InboxRepository inbox,
                                   DeadLetterRedrive redrive, TimeProvider time) {
        this.deadLetters = Objects.requireNonNull(deadLetters, "deadLetters");
        this.inbox = Objects.requireNonNull(inbox, "inbox");
        this.redrive = Objects.requireNonNull(redrive, "redrive");
        this.time = Objects.requireNonNull(time, "time");
    }

    public enum Status { REQUEUED, NOT_IN_DLQ }

    public record ReplayReceipt(String deadLetterId, Status status, String detail) {
    }

    /** 授权重放：领域授权 → CAS 进 REPLAYING → DLQ 重驱 → Inbox 重置。 */
    public ReplayReceipt replay(String deadLetterId, String approverId) throws EventTransport.TransportException {
        return replay(deadLetterId, approverId, DEFAULT_SCAN_LIMIT);
    }

    public ReplayReceipt replay(String deadLetterId, String approverId, int scanLimit)
            throws EventTransport.TransportException {
        DeadLetterEntry entry = canon(deadLetters.find(deadLetterId)
                .orElseThrow(() -> new V2Exception(ErrorCode.RESOURCE_NOT_FOUND, "死信不存在: " + deadLetterId)),
                deadLetterId);
        EventKind kind = kindOf(entry.eventType());
        String queueName = kind.queueName();
        String deadLetterQueue = kind.category().deadLetterQueueName();

        // 领域授权（资金/交易类必须 approverId）→ CAS 抢占 REPLAYING，防双授权并发重驱
        entry.requestReplay(time.now(), approverId);
        if (!deadLetters.update(entry, entry.version() - 1)) {
            throw new V2Exception(ErrorCode.CONFLICT, "死信状态已被其他人推进: " + deadLetterId);
        }

        // 先重置 Inbox、后重驱（fullaudit-20261006 D-FA-078）：重驱消息毫秒级就会被消费，
        // 若此刻 Inbox 还是 FAILED(attempts>=max)，消费侧直接再落死信（第二行 + 原件回 DLQ），
        // 操作者要再授权一轮。重置先行天然幂等：重驱失败/未命中时 Inbox 只是停在 RECEIVED
        // 且无消息在途的惰性行，后续成功的重驱（或上游修复后重新生产）照样按全新预算重跑业务。
        if (entry.consumerGroup() != null) {
            inbox.resetForReplay(entry.eventId(), entry.consumerGroup());
        }
        boolean redriveOk;
        try {
            redriveOk = redrive.requeue(deadLetterQueue, queueName, entry.eventId(), scanLimit) > 0;
        } catch (EventTransport.TransportException ex) {
            revert(entry);
            throw ex;
        }
        if (!redriveOk) {
            revert(entry);
            return new ReplayReceipt(deadLetterId, Status.NOT_IN_DLQ,
                    "DLQ " + deadLetterQueue + " 扫描 " + scanLimit + " 条未发现 " + entry.eventId()
                            + "；不可重试类死信 broker 无原件，请上游修复后重新生产");
        }
        return new ReplayReceipt(deadLetterId, Status.REQUEUED, "已重投 " + queueName
                + "；消费成功后调用 confirmResolved 收敛");
    }

    /** 重驱后的消费已验证收敛（Inbox PROCESSED），把死信行推进终态。 */
    public DeadLetterEntry confirmResolved(String deadLetterId) {
        DeadLetterEntry entry = canon(deadLetters.find(deadLetterId)
                .orElseThrow(() -> new V2Exception(ErrorCode.RESOURCE_NOT_FOUND, "死信不存在: " + deadLetterId)),
                deadLetterId);
        entry.resolve(time.now());
        if (!deadLetters.update(entry, entry.version() - 1)) {
            throw new V2Exception(ErrorCode.CONFLICT, "死信状态已被其他人推进: " + deadLetterId);
        }
        return entry;
    }

    private void revert(DeadLetterEntry entry) {
        entry.revertReplay();
        if (!deadLetters.update(entry, entry.version() - 1)) {
            throw new V2Exception(ErrorCode.CONFLICT, "死信回退失败（状态被并发推进）: " + entry.id());
        }
    }

    /**
     * 仓储的行主键是 BINARY(16)，由 append 时的 id 字符串经 nameUUIDFromBytes 确定性映射；
     * find 返回的 entry.id() 是"映射后的格式化 UUID"，再喂给 update 会算出不同字节而 CAS 永败。
     * 这里把聚合的 id 归一回调用方使用的原始串，保证 find→update 同一行。
     */
    private static DeadLetterEntry canon(DeadLetterEntry loaded, String deadLetterId) {
        if (loaded.id().equals(deadLetterId)) {
            return loaded;
        }
        return new DeadLetterEntry(deadLetterId, loaded.sourceTable(), loaded.eventId(), loaded.eventType(),
                loaded.consumerGroup(), loaded.payload(), loaded.errorClass(), loaded.errorMessage(),
                loaded.attempts(), loaded.firstFailedAt(), loaded.durableEvent(), loaded.state(), loaded.version(),
                loaded.replayedBy(), loaded.replayedAt());
    }

    private EventKind kindOf(String eventType) {
        List<EventKind> matches = Arrays.stream(EventKind.values())
                .filter(kind -> kind.eventType().equals(eventType))
                .toList();
        if (matches.size() != 1) {
            throw ErrorCode.VALIDATION_FAILED.of(
                    "eventType 无法唯一定位队列（命中 " + matches.size() + " 个登记）: " + eventType);
        }
        return matches.get(0);
    }
}
